package org.jackeyy.skylyrics.spotify;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Reads what the Spotify desktop app on this computer is playing, with no login and no Spotify
 * developer app: Windows System Media Transport Controls (one long-running PowerShell helper),
 * macOS AppleScript, Linux MPRIS via playerctl. Works with free and Premium accounts.
 * Also sends play / pause / next / previous / seek to the app the same way.
 */
public final class LocalMediaSession implements AutoCloseable {
    static final long TIMEOUT_MS = 6000;

    public enum Cmd { PLAY, PAUSE, TOGGLE, NEXT, PREVIOUS, SEEK }

    /**
     * Windows helper: prints one JSON line per second (and right after a command), reads commands
     * ("toggle", "play", "pause", "next", "prev", "seek &lt;ms&gt;") from stdin, and exits when
     * Minecraft closes its stdin (so it never outlives the game).
     */
    static final String WINDOWS_WATCH_SCRIPT = String.join("\n",
            "$ErrorActionPreference='Stop'",
            "[Console]::OutputEncoding = [Text.Encoding]::UTF8",
            "Add-Type -AssemblyName System.Runtime.WindowsRuntime",
            "$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]",
            "function Await($op, [Type]$t) { $task = $asTask.MakeGenericMethod($t).Invoke($null, @($op)); [void]$task.Wait(3000); $task.Result }",
            "[void][Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager,Windows.Media.Control,ContentType=WindowsRuntime]",
            "$stdin = New-Object System.IO.StreamReader([Console]::OpenStandardInput())",
            "$pending = $stdin.ReadLineAsync()",
            "$mgr = $null",
            "$last = [DateTime]::MinValue",
            "while ($true) {",
            "  $cmd = $null",
            "  if ($pending.IsCompleted) { $cmd = $pending.Result; if ($cmd -eq $null) { exit }; $pending = $stdin.ReadLineAsync() }",
            "  $force = $false",
            "  try {",
            "    if (-not $mgr) { $mgr = Await ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]) }",
            "    $s = $mgr.GetSessions() | Where-Object { $_.SourceAppUserModelId -like '*Spotify*' } | Select-Object -First 1",
            "    if ($cmd -and $s) {",
            "      $force = $true",
            "      if ($cmd -eq 'toggle') { [void](Await ($s.TryTogglePlayPauseAsync()) ([bool])) }",
            "      elseif ($cmd -eq 'play') { [void](Await ($s.TryPlayAsync()) ([bool])) }",
            "      elseif ($cmd -eq 'pause') { [void](Await ($s.TryPauseAsync()) ([bool])) }",
            "      elseif ($cmd -eq 'next') { [void](Await ($s.TrySkipNextAsync()) ([bool])) }",
            "      elseif ($cmd -eq 'prev') { [void](Await ($s.TrySkipPreviousAsync()) ([bool])) }",
            "      elseif ($cmd -match '^seek (\\d+)$') { [void](Await ($s.TryChangePlaybackPositionAsync([long]$matches[1] * 10000)) ([bool])) }",
            "      Start-Sleep -Milliseconds 200",
            "    }",
            "    if ($force -or ((Get-Date) - $last).TotalMilliseconds -ge 1000) {",
            "      $last = Get-Date",
            "      if (-not $s) { '{\"found\":false}' } else {",
            "        $p = Await ($s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])",
            "        $tl = $s.GetTimelineProperties(); $pb = $s.GetPlaybackInfo()",
            "        $o = [ordered]@{found=$true; title=[string]$p.Title; artist=[string]$p.Artist; album=[string]$p.AlbumTitle;"
                    + " positionMs=[long]$tl.Position.TotalMilliseconds; endMs=[long]$tl.EndTime.TotalMilliseconds;"
                    + " lastUpdated=[long]$tl.LastUpdatedTime.ToUnixTimeMilliseconds(); now=[long][DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();"
                    + " status=[string]$pb.PlaybackStatus; canSeek=[bool]$pb.Controls.IsPlaybackPositionEnabled}",
            "        $o | ConvertTo-Json -Compress",
            "      }",
            "    }",
            "  } catch { $mgr = $null; $last = Get-Date; '{\"found\":false,\"error\":' + (ConvertTo-Json ([string]$_.Exception.Message)) + '}' }",
            "  [Console]::Out.Flush()",
            "  Start-Sleep -Milliseconds 100",
            "}");

    static final String MAC_SCRIPT = String.join("\n",
            "if application \"Spotify\" is running then",
            "tell application \"Spotify\"",
            "set s to (player state as string)",
            "set t to current track",
            "return s & \"\\t\" & (name of t) & \"\\t\" & (artist of t) & \"\\t\" & (album of t) & \"\\t\" & (duration of t) & \"\\t\" & (player position as string) & \"\\t\" & (id of t)",
            "end tell",
            "else",
            "return \"notrunning\"",
            "end if");

    private final WindowsWatcher windows = new WindowsWatcher();

    public static String osName() { return System.getProperty("os.name", "").toLowerCase(Locale.ROOT); }
    static boolean isWindows() { return osName().contains("win"); }
    static boolean isMac() { return osName().contains("mac"); }

    /** Whether this system has a way to read the Spotify app (null = yes, otherwise the reason). */
    public static String unsupportedReason() {
        String os = osName();
        if (os.contains("win") || os.contains("mac")) return null;
        if (os.contains("linux") || os.contains("nix") || os.contains("bsd")) return null; // needs playerctl, checked on use
        return "Reading the Spotify app is not supported on this system";
    }

    public static String support() {
        String os = osName();
        if (os.contains("win")) return "Windows media controls";
        if (os.contains("mac")) return "macOS AppleScript";
        if (os.contains("linux") || os.contains("nix")) return "Linux MPRIS (playerctl)";
        return "not supported";
    }

    // ------------------------------------------------------------------ is Spotify open?
    private static volatile boolean runningCache;
    private static volatile long runningCheckedNanos;

    /** Scans the process list for the Spotify desktop app (no network, a few ms). */
    private static volatile ProcessHandle knownSpotify;

    public static boolean spotifyRunning() {
        boolean found;
        ProcessHandle known = knownSpotify;
        if (known != null && known.isAlive()) found = true; // cheap: no scan while the same Spotify keeps running
        else {
            knownSpotify = null;
            try {
                ProcessHandle ph = ProcessHandle.allProcesses()
                        .filter(h -> h.info().command().map(LocalMediaSession::isSpotifyCommand).orElse(false))
                        .findFirst().orElse(null);
                knownSpotify = ph;
                found = ph != null;
            } catch (Exception e) {
                found = false;
            }
        }
        runningCache = found;
        runningCheckedNanos = System.nanoTime();
        return found;
    }

    /** Last result of {@link #spotifyRunning()} (false if never checked). */
    public static boolean spotifyRunningCached() { return runningCache; }
    public static long spotifyRunningAgeMs() { return runningCheckedNanos == 0 ? Long.MAX_VALUE : (System.nanoTime() - runningCheckedNanos) / 1_000_000; }

    static boolean isSpotifyCommand(String cmd) {
        String c = cmd.replace('\\', '/').toLowerCase(Locale.ROOT);
        String name = c.substring(c.lastIndexOf('/') + 1);
        return name.equals("spotify.exe") || name.equals("spotify") || c.contains("/spotify.app/contents/macos/spotify");
    }

    // ------------------------------------------------------------------ reading
    public NowPlaying read() {
        try {
            if (isWindows()) return windows.read();
            if (isMac()) return readMac();
            return readLinux();
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (!isWindows() && !isMac() && msg.toLowerCase(Locale.ROOT).contains("cannot run program")) {
                return NowPlaying.status(NowPlaying.Kind.ERROR, "Install playerctl to read Spotify (e.g. sudo apt install playerctl)");
            }
            return NowPlaying.status(NowPlaying.Kind.ERROR, "Could not read the Spotify app: " + msg);
        }
    }

    /** Recommended time between reads. */
    public long pollMs() { return isWindows() ? 1000 : 2000; }

    /** Sends a command to the Spotify app (no login, works with free accounts). */
    public void control(Cmd cmd, long ms) throws Exception {
        if (isWindows()) {
            windows.send(switch (cmd) {
                case PLAY -> "play"; case PAUSE -> "pause"; case TOGGLE -> "toggle";
                case NEXT -> "next"; case PREVIOUS -> "prev"; case SEEK -> "seek " + Math.max(0, ms);
            });
        } else if (isMac()) {
            String a = switch (cmd) {
                case PLAY -> "play"; case PAUSE -> "pause"; case TOGGLE -> "playpause";
                case NEXT -> "next track"; case PREVIOUS -> "previous track";
                case SEEK -> "set player position to " + String.format(Locale.ROOT, "%.3f", Math.max(0, ms) / 1000.0);
            };
            run(List.of("osascript", "-e", "tell application \"Spotify\" to " + a));
        } else {
            List<String> c = new ArrayList<>(List.of("playerctl", "-p", "spotify"));
            switch (cmd) {
                case PLAY -> c.add("play"); case PAUSE -> c.add("pause"); case TOGGLE -> c.add("play-pause");
                case NEXT -> c.add("next"); case PREVIOUS -> c.add("previous");
                case SEEK -> { c.add("position"); c.add(String.format(Locale.ROOT, "%.3f", Math.max(0, ms) / 1000.0)); }
            }
            run(c);
        }
    }

    /** Stops the Windows helper process. */
    @Override public void close() { windows.close(); }

    /** For tests: whether the Windows helper is running. */
    boolean helperAlive() { return windows.alive(); }

    // ------------------------------------------------------------------ Windows helper process
    static final class WindowsWatcher {
        private Process proc;
        private Writer stdin;
        private volatile String lastLine;
        private volatile long lastNanos, lastWall;
        private long startedNanos, lastStartNanos;
        private int restarts;

        synchronized boolean alive() { return proc != null && proc.isAlive(); }

        private synchronized void ensure() throws Exception {
            if (proc != null && proc.isAlive()) return;
            long now = System.nanoTime();
            // don't hammer the system if PowerShell keeps failing: wait 10 s, then 30 s between restarts
            if (lastStartNanos != 0 && now - lastStartNanos < (restarts > 3 ? 30_000 : 10_000) * 1_000_000L) return;
            lastStartNanos = now;
            restarts++;
            String encoded = Base64.getEncoder().encodeToString(WINDOWS_WATCH_SCRIPT.getBytes(StandardCharsets.UTF_16LE));
            ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                    "-WindowStyle", "Hidden", "-EncodedCommand", encoded);
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process p = pb.start();
            proc = p;
            startedNanos = now;
            lastLine = null;
            stdin = new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8);
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        line = line.strip();
                        if (line.startsWith("{")) { lastNanos = System.nanoTime(); lastWall = System.currentTimeMillis(); lastLine = line; }
                    }
                } catch (Exception ignored) { }
            }, "SkyLyrics-SpotifyReader");
            reader.setDaemon(true);
            reader.start();
        }

        NowPlaying read() throws Exception {
            ensure();
            String line = lastLine;
            long age = line == null ? Long.MAX_VALUE : (System.nanoTime() - lastNanos) / 1_000_000;
            if (line == null) {
                long since = (System.nanoTime() - startedNanos) / 1_000_000;
                if (alive() && since < 20_000) return NowPlaying.status(NowPlaying.Kind.NOTHING, "Connecting to the Spotify app...");
                return NowPlaying.status(NowPlaying.Kind.ERROR, "Windows media controls did not answer (PowerShell blocked?)");
            }
            if (age > 8000) {
                close();
                return NowPlaying.status(NowPlaying.Kind.ERROR, "Spotify reader stopped answering, restarting it");
            }
            return parseWindows(line, lastNanos, lastWall);
        }

        void send(String cmd) throws Exception {
            ensure();
            Writer w;
            synchronized (this) { w = stdin; }
            if (w == null) throw new java.io.IOException("Spotify reader is not running");
            synchronized (w) { w.write(cmd + "\n"); w.flush(); }
        }

        synchronized void close() {
            if (proc != null) {
                try { stdin.close(); } catch (Exception ignored) { } // the helper exits when its stdin closes
                proc.destroy();
                proc = null;
            }
            stdin = null;
            lastStartNanos = 0;
        }
    }

    static NowPlaying parseWindows(String json, long arrivalNanos, long arrivalWall) {
        int brace = json.indexOf('{');
        if (brace < 0) return NowPlaying.status(NowPlaying.Kind.ERROR, "No answer from the Windows media session");
        JsonObject o;
        try { o = JsonParser.parseString(json.substring(brace)).getAsJsonObject(); }
        catch (Exception e) { return NowPlaying.status(NowPlaying.Kind.ERROR, "Unreadable answer from the Windows media session"); }
        if (!o.has("found") || !o.get("found").getAsBoolean()) {
            String err = o.has("error") ? " (" + o.get("error").getAsString() + ")" : "";
            return NowPlaying.status(NowPlaying.Kind.NO_DEVICE, "Spotify app not found: open the Spotify desktop app and play a song" + err);
        }
        String status = o.get("status").getAsString();
        boolean playing = "Playing".equalsIgnoreCase(status);
        long pos = o.get("positionMs").getAsLong();
        long last = o.get("lastUpdated").getAsLong();
        long now = o.get("now").getAsLong();
        if (playing && last > 0 && now >= last) pos += now - last;            // time since Spotify last updated the timeline
        if (playing) pos += Math.max(0, Math.min(2000, arrivalWall - now));   // helper printed it -> we read it
        String title = o.get("title").getAsString();
        String artist = o.get("artist").getAsString();
        if (title.isBlank()) return NowPlaying.status(NowPlaying.Kind.NOTHING, "Spotify is open but nothing is playing");
        if (artist.isBlank() && ("Advertisement".equalsIgnoreCase(title) || "Spotify".equalsIgnoreCase(title) || "Spotify Free".equalsIgnoreCase(title))) {
            return new NowPlaying(NowPlaying.Kind.AD, "", title, "", "", 0, 0, playing, arrivalNanos, 0, "this PC", "Ad playing: lyrics hidden");
        }
        long end = o.get("endMs").getAsLong();
        if (end > 0) pos = Math.min(pos, end);
        return new NowPlaying(NowPlaying.Kind.TRACK, "", title, artist, o.get("album").getAsString(), end,
                pos, playing, arrivalNanos, 0, "this PC", "");
    }

    private NowPlaying readMac() throws Exception {
        String out = run(List.of("osascript", "-e", MAC_SCRIPT)).strip();
        long arrival = System.nanoTime();
        if (out.equals("notrunning") || out.isEmpty()) return NowPlaying.status(NowPlaying.Kind.NO_DEVICE, "Spotify app not open: start it and play a song");
        String[] f = out.split("\t");
        if (f.length < 6) return NowPlaying.status(NowPlaying.Kind.ERROR, "Unexpected AppleScript answer");
        boolean playing = f[0].contains("playing");
        long dur = parseLong(f[4]);
        long pos = Math.round(parseDouble(f[5]) * 1000);
        String id = f.length > 6 && f[6].startsWith("spotify:track:") ? f[6].substring(14) : "";
        if (f.length > 6 && f[6].startsWith("spotify:ad")) return new NowPlaying(NowPlaying.Kind.AD, "", "Ad", "", "", 0, 0, playing, arrival, 0, "this Mac", "Ad playing: lyrics hidden");
        return new NowPlaying(NowPlaying.Kind.TRACK, id, f[1], f[2], f[3], dur, pos, playing, arrival, 0, "this Mac", "");
    }

    private NowPlaying readLinux() throws Exception {
        String out = run(List.of("playerctl", "-p", "spotify", "metadata", "--format",
                "{{status}}\t{{title}}\t{{artist}}\t{{album}}\t{{mpris:length}}\t{{position}}\t{{mpris:trackid}}")).strip();
        long arrival = System.nanoTime();
        if (out.isEmpty() || out.startsWith("No players")) return NowPlaying.status(NowPlaying.Kind.NO_DEVICE, "Spotify app not open: start it and play a song");
        String[] f = out.split("\t", -1);
        if (f.length < 6) return NowPlaying.status(NowPlaying.Kind.ERROR, "Unexpected playerctl answer");
        boolean playing = "Playing".equalsIgnoreCase(f[0]);
        String tid = f.length > 6 ? f[6] : "";
        if (tid.contains("/ad/") || tid.contains(":ad:")) return new NowPlaying(NowPlaying.Kind.AD, "", "Ad", "", "", 0, 0, playing, arrival, 0, "this PC", "Ad playing: lyrics hidden");
        String id = tid.contains("/track/") ? tid.substring(tid.lastIndexOf('/') + 1) : "";
        return new NowPlaying(NowPlaying.Kind.TRACK, id, f[1], f[2], f[3], parseLong(f[4]) / 1000, parseLong(f[5]) / 1000,
                playing, arrival, 0, "this PC", "");
    }

    static String run(List<String> cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(new ArrayList<>(cmd));
        pb.redirectErrorStream(true);
        Process p = pb.start();
        ByteArrayOutputStream bout = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) { in.transferTo(bout); } catch (Exception ignored) { }
        }, "SkyLyrics-MediaRead");
        reader.setDaemon(true);
        reader.start();
        if (!p.waitFor(TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            p.destroyForcibly();
            throw new java.io.IOException("timed out");
        }
        reader.join(500);
        return bout.toString(StandardCharsets.UTF_8);
    }

    private static long parseLong(String s) { try { return Long.parseLong(s.strip()); } catch (Exception e) { return Math.round(parseDouble(s)); } }
    private static double parseDouble(String s) { try { return Double.parseDouble(s.strip().replace(',', '.')); } catch (Exception e) { return 0; } }
}
