package org.jackeyy.skylyrics.player;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jackeyy.skylyrics.audio.AudioPlayer;
import org.jackeyy.skylyrics.audio.Decoders;
import org.jackeyy.skylyrics.audio.PcmSource;
import org.jackeyy.skylyrics.config.ConfigStore;
import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.config.SongPrefs;
import org.jackeyy.skylyrics.core.SafeMode;
import org.jackeyy.skylyrics.library.SongLibrary;
import org.jackeyy.skylyrics.lyrics.LrcParser;
import org.jackeyy.skylyrics.lyrics.Lyrics;
import org.jackeyy.skylyrics.lyrics.PlainSpreader;
import org.jackeyy.skylyrics.net.JamendoClient;
import org.jackeyy.skylyrics.net.LrclibClient;
import org.jackeyy.skylyrics.net.LyricsMatcher;
import org.jackeyy.skylyrics.spotify.LocalMediaSession;
import org.jackeyy.skylyrics.spotify.NowPlaying;
import org.jackeyy.skylyrics.spotify.SpotifyApi;
import org.jackeyy.skylyrics.spotify.SpotifyFollower;
import org.jackeyy.skylyrics.spotify.SpotifyTokenStore;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

/**
 * Owns playback: which song, which clock, which lyrics. Free of Minecraft classes so it can be tested.
 * Heavy work (decoding, network, file IO) runs on a worker thread; the game thread only reads volatile state.
 */
public final class PlayerController {
    /** What the controller needs from the game. */
    public interface Host {
        void message(String text);
        /** Minecraft's master x music volume (0..1), only used when "Follow Minecraft's volume" is on. */
        double gameVolume();
    }

    public record Debug(String source, long masterMs, long lyricMs, double driftMs, double rate, long snaps, String extra) {}

    private final SkyConfig cfg;
    private final ConfigStore store;
    private final SongLibrary library;
    private final Path cacheDir;
    private final Host host;
    private final LongSupplier nanos;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SkyLyrics-Worker");
        t.setDaemon(true);
        return t;
    });
    private final LrclibClient lrclib = new LrclibClient();
    private final SpotifyTokenStore spotifyTokens;
    private final SpotifyFollower spotify;

    private volatile Session session;
    private volatile String status = "Pick a song";
    private volatile String problem;
    private volatile NowPlaying lastSpotify;
    private volatile int generation; // bumps on every new song, so stale async results are ignored

    public PlayerController(SkyConfig cfg, ConfigStore store, SongLibrary library, Path configDir, Host host, LongSupplier nanos) {
        this.cfg = cfg;
        this.store = store;
        this.library = library;
        this.cacheDir = configDir.resolve("cache");
        this.host = host;
        this.nanos = nanos;
        this.spotifyTokens = new SpotifyTokenStore(configDir.resolve("spotify.json"));
        this.spotify = new SpotifyFollower(spotifyTokens, np -> onSpotify(np));
    }

    // ------------------------------------------------------------------ state
    public Session session() { return session; }
    public String status() { return status; }
    public String problem() { return problem; }
    public void clearProblem() { problem = null; }
    public SpotifyTokenStore spotifyTokens() { return spotifyTokens; }
    public SpotifyFollower spotify() { return spotify; }
    public NowPlaying lastSpotify() { return lastSpotify; }
    public SkyConfig config() { return cfg; }
    public ExecutorService worker() { return worker; }

    public boolean playing() {
        Session s = session;
        if (s == null || s.ended) return false;
        if (s.kind == Session.Kind.SPOTIFY) { NowPlaying n = lastSpotify; return n != null && n.playing(); }
        return !s.userPaused && !s.gamePaused;
    }

    /** Song position from the master clock (no user offset). */
    public long masterMs() {
        Session s = session;
        if (s == null) return 0;
        long now = nanos.getAsLong();
        if (s.kind == Session.Kind.SPOTIFY) return s.spotifyClock.positionMs(now);
        if (s.player != null) return s.audioClock.positionMs(now);
        return s.timer.positionMs(now);
    }

    /** Lyric clock: master position minus the per-song offset (+ offset = lyrics later). */
    public long lyricMs() { return masterMs() - offsetMs(); }

    public long offsetMs() {
        Session s = session;
        if (s == null) return 0;
        SongPrefs.Entry e = store.songPrefs().peek(s.key);
        return e == null ? 0 : e.offsetMs;
    }

    public void nudgeOffset(long deltaMs) {
        Session s = session;
        if (s == null) return;
        SongPrefs.Entry e = store.songPrefs().get(s.key);
        e.offsetMs = Math.max(-10_000, Math.min(10_000, e.offsetMs + deltaMs));
        store.songPrefs().save();
    }

    public void resetOffset() {
        Session s = session;
        if (s == null) return;
        store.songPrefs().get(s.key).offsetMs = 0;
        store.songPrefs().save();
    }

    public double audioLevel() { Session s = session; return s != null && s.player != null ? s.player.level() : 0; }

    public long durationMs() {
        Session s = session;
        if (s == null) return 0;
        if (s.durationMs > 0) return s.durationMs;
        return s.lyrics.isEmpty() ? 0 : s.lyrics.lastEndMs() + 2000;
    }

    /**
     * Called once per rendered frame (and per tick) from the game thread. Feeds the newest audio
     * clock reading into the smooth clock. Never blocks.
     */
    public void frame() {
        Session s = session;
        if (s == null) return;
        long now = nanos.getAsLong();
        AudioPlayer p = s.player;
        if (p != null) {
            AudioPlayer.ClockSample c = p.clock();
            boolean run = !s.userPaused && !s.gamePaused && !s.ended;
            s.audioClock.setPlaying(run, now);
            if (c.valid() && c.nanos() != s.lastAudioSampleNanos) {
                s.lastAudioSampleNanos = c.nanos();
                s.audioClock.sample(c.positionMs(), c.nanos());
            }
            p.setGain(currentGain());
            p.setManualLatency(cfg.player.extraLatencyMs);
        } else if (s.kind != Session.Kind.SPOTIFY && !s.ended) {
            // silent timer: stop a little after the last line
            if (s.timer.running() && !s.lyrics.isEmpty() && s.timer.positionMs(now) > Math.max(s.durationMs, s.lyrics.lastEndMs() + 3000)) {
                onSongEnd(s);
            }
        }
    }

    public float currentGain() {
        double extra = cfg.player.followGameVolume ? host.gameVolume() : 1.0;
        return AudioPlayer.gainFor(cfg.player.volume, extra);
    }

    public Debug debug() {
        Session s = session;
        if (s == null) return new Debug("none", 0, 0, 0, 1, 0, "");
        long lyric = lyricMs();
        if (s.kind == Session.Kind.SPOTIFY) {
            NowPlaying n = lastSpotify;
            return new Debug("Spotify " + spotify.mode().label, masterMs(), lyric, s.spotifyClock.lastErrorMs(), s.spotifyClock.rate(),
                    s.spotifyClock.snapCount(), n == null ? "" : "rtt " + n.rttMs() + " ms");
        }
        if (s.player != null) {
            AudioPlayer.ClockSample c = s.player.clock();
            return new Debug("audio device", Math.round(c.positionMs()), lyric, s.audioClock.lastErrorMs(), s.audioClock.rate(),
                    s.audioClock.snapCount(), "latency " + Math.round(s.player.latencyMs()) + " ms, " + s.player.deviceInfo());
        }
        return new Debug("silent timer", masterMs(), lyric, 0, 1, 0, "no audio");
    }

    // ------------------------------------------------------------------ commands
    public void playFile(SongLibrary.Entry e) {
        if (!e.playable()) { problem = e.note(); return; }
        stopInternal(false);
        Session s = new Session(Session.Kind.FILE, e.key(), e.title(), e.artist());
        s.audioFile = e.audio();
        s.lyricsFile = e.lyrics();
        begin(s, "Loading " + e.display() + "...");
        int gen = generation;
        worker.submit(() -> SafeMode.run(SafeMode.Part.AUDIO, () -> loadFile(s, e, gen)));
    }

    private void loadFile(Session s, SongLibrary.Entry e, int gen) {
        PcmSource src = null;
        if (e.audio() != null) {
            try {
                src = Decoders.open(e.audio());
                s.durationMs = Math.max(0, src.durationMs());
            } catch (Exception ex) {
                s.noAudioReason = "Could not decode " + e.audio().getFileName() + ": " + ex.getMessage();
                SafeMode.log(s.noAudioReason, ex);
            }
        } else {
            s.noAudioReason = "No audio file for this song, only lyrics. Lyrics run on a silent timer.";
        }
        // lyrics
        Lyrics lyr = null;
        if (e.lyrics() != null) {
            try {
                lyr = LrcParser.parse(Files.readString(e.lyrics(), StandardCharsets.UTF_8), s.durationMs);
                s.lyricsSource = e.lyrics().getFileName().toString() + (lyr.approximate() ? " (approximate timing)" : " (synced)");
            } catch (Exception ex) {
                s.lyricsSource = "could not read " + e.lyrics().getFileName();
            }
        }
        if (gen != generation) { if (src != null) src.close(); return; }
        if (lyr != null) s.lyrics = lyr;
        startPlayback(s, src, gen);
        if ((lyr == null || lyr.isEmpty()) && cfg.player.autoFindLyrics && e.audio() != null) {
            s.lyricsSource = "looking up LRCLIB...";
            findOnline(s, gen, true);
        } else if (lyr == null) {
            s.lyricsSource = cfg.player.autoFindLyrics ? "none" : "none (online lookup is off in the Player tab)";
        }
    }

    public void playJamendo(JamendoClient.Track t) {
        stopInternal(false);
        Session s = new Session(Session.Kind.JAMENDO, "jamendo:" + t.id(), t.name(), t.artist());
        s.license = t.licenseLabel();
        s.licenseUrl = t.licenseUrl();
        s.durationMs = t.durationSec() * 1000L;
        begin(s, "Downloading " + t.display() + " from Jamendo...");
        int gen = generation;
        worker.submit(() -> SafeMode.run(SafeMode.Part.NETWORK, () -> {
            PcmSource src = null;
            try {
                Path f = JamendoClient.cache(t, cacheDir.resolve("jamendo"));
                src = Decoders.open(f);
                if (src.durationMs() > 0) s.durationMs = src.durationMs();
            } catch (Exception ex) {
                s.noAudioReason = "Jamendo download failed: " + SafeMode.shortMessage(ex);
            }
            if (gen != generation) { if (src != null) src.close(); return; }
            startPlayback(s, src, gen);
            findOnline(s, gen, false);
        }));
    }

    /** Lyrics only: a silent timer runs the lyrics, there is no sound. */
    public void playLrclib(LrclibClient.Record r) {
        stopInternal(false);
        Session s = new Session(Session.Kind.LRCLIB, "lrclib:" + r.id(), r.trackName(), r.artistName());
        s.durationMs = Math.round(r.durationSec() * 1000);
        s.noAudioReason = "Lyrics only: LRCLIB has no sound, so the lyrics run on a silent timer.";
        s.lyrics = toLyrics(r, s.durationMs);
        s.lyricsSource = "LRCLIB #" + r.id() + (r.synced() ? " (synced)" : " (approximate timing)");
        begin(s, "Lyrics only");
        startPlayback(s, null, generation);
    }

    /** Silent demo used by "Try it in the sky". */
    public void playDemo() {
        stopInternal(false);
        Session s = new Session(Session.Kind.DEMO, "demo", "Sky Lyrics demo", "");
        s.noAudioReason = "Demo: silent preview of your look.";
        s.lyrics = LrcParser.parse(DEMO_LRC, 0);
        s.lyricsSource = "built-in demo";
        begin(s, "Demo");
        startPlayback(s, null, generation);
    }

    static final String DEMO_LRC = """
            [00:00.50]I see the lights above the town
            [00:03.50]Pink and purple in the night
            [00:06.50]Floating high where nobody goes
            [00:09.50]Sing it with me one more time
            [00:12.50]Every word up in the sky
            [00:15.50]Glowing bright until goodbye
            [00:19.00]
            """;

    private void begin(Session s, String msg) {
        if (s.kind != Session.Kind.SPOTIFY && cfg.sources.followSpotify) {
            // playing something else switches "Follow Spotify" off, otherwise the next poll would take over
            cfg.sources.followSpotify = false;
            spotify.stop();
            store.save(cfg);
        }
        generation++;
        session = s;
        status = msg;
        problem = null;
    }

    private void startPlayback(Session s, PcmSource src, int gen) {
        if (gen != generation) { if (src != null) src.close(); return; }
        long now = nanos.getAsLong();
        if (src != null) {
            AudioPlayer p = new AudioPlayer(src, currentGain(), new AudioPlayer.Listener() {
                @Override public void onEnd() { onSongEnd(s); }
                @Override public void onError(String message, Throwable t) {
                    SafeMode.log(message, t);
                    s.noAudioReason = message;
                    problem = message;
                    // fall back to a silent timer at the same position so lyrics keep going
                    long pos = s.audioClock.positionMs(nanos.getAsLong());
                    s.player = null;
                    s.timer.seek(pos, nanos.getAsLong());
                    if (!s.userPaused) s.timer.start(nanos.getAsLong());
                }
            });
            s.player = p;
            s.audioClock.seek(0, now);
            s.audioClock.setPlaying(true, now);
            p.start();
            if (currentGain() <= 0.0001f) {
                s.noAudioReason = cfg.player.followGameVolume
                        ? "Volume is 0: 'Follow Minecraft's volume' is on and Minecraft's Master or Music slider is at 0."
                        : "Volume is 0: raise the volume slider in the Player tab.";
            }
        } else {
            s.timer.seek(0, now);
            s.timer.start(now);
        }
        status = (src != null ? "Playing " : "Running lyrics for ") + s.display();
        if (cfg.player.nowPlayingMessage) host.message("♪ " + s.display() + (s.license.isEmpty() ? "" : "  (" + s.license + ")"));
    }

    private void onSongEnd(Session s) {
        if (session != s) return;
        switch (cfg.player.repeat) {
            case ONE -> seekTo(0);
            case ALL -> {
                if (s.kind == Session.Kind.FILE) {
                    List<SongLibrary.Entry> list = library.entries();
                    int idx = -1;
                    for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(s.key)) idx = i;
                    for (int k = 1; k <= list.size(); k++) {
                        SongLibrary.Entry next = list.get((idx + k + list.size()) % list.size());
                        if (next.playable()) { playFile(next); return; }
                    }
                }
                seekTo(0);
            }
            default -> {
                s.ended = true;
                status = "Finished: " + s.display();
                long now = nanos.getAsLong();
                s.timer.pause(now);
                s.audioClock.setPlaying(false, now);
            }
        }
    }

    public void togglePause() { if (playing()) pause(); else resume(); }

    public void pause() {
        Session s = session;
        if (s == null) return;
        if (s.kind == Session.Kind.SPOTIFY) { spotifyCommand(LocalMediaSession.Cmd.PAUSE, 0, "pause"); return; }
        s.userPaused = true;
        applyPause(s);
    }

    public void resume() {
        Session s = session;
        if (s == null) return;
        if (s.kind == Session.Kind.SPOTIFY) { spotifyCommand(LocalMediaSession.Cmd.PLAY, 0, "play"); return; }
        if (s.ended) { s.ended = false; s.userPaused = false; seekTo(0); applyPause(s); return; }
        s.userPaused = false;
        applyPause(s);
    }

    /** Pause with the game (Esc menu in singleplayer). */
    public void setGamePaused(boolean paused) {
        Session s = session;
        if (s == null || s.kind == Session.Kind.SPOTIFY) return;
        boolean want = paused && cfg.player.pauseWithGame;
        if (s.gamePaused == want) return;
        s.gamePaused = want;
        applyPause(s);
    }

    private void applyPause(Session s) {
        boolean pause = s.userPaused || s.gamePaused || s.ended;
        long now = nanos.getAsLong();
        if (s.player != null) {
            s.player.setPaused(pause);
            s.audioClock.setPlaying(!pause, now);
        } else {
            if (pause) s.timer.pause(now); else s.timer.start(now);
        }
        status = (pause ? "Paused: " : "Playing ") + s.display();
    }

    public void stop() { stopInternal(true); }

    private void stopInternal(boolean user) {
        Session s = session;
        if (s != null && s.player != null) s.player.stop();
        if (s != null && s.kind == Session.Kind.SPOTIFY && user) {
            cfg.sources.followSpotify = false;
            spotify.stop();
            store.save(cfg);
        }
        session = null;
        generation++;
        if (user) status = "Stopped";
    }

    public void seekTo(long ms) {
        Session s = session;
        if (s == null) return;
        long target = Math.max(0, ms);
        long dur = durationMs();
        if (dur > 0) target = Math.min(target, dur - 200);
        if (s.kind == Session.Kind.SPOTIFY) {
            final long t = target;
            if (spotifyControlReason() == null) {
                spotifyCommand(LocalMediaSession.Cmd.SEEK, t, "seek");
                s.spotifyClock.seek(t, nanos.getAsLong());
            } else {
                problem = spotifyControlReason();
            }
            return;
        }
        s.ended = false;
        long now = nanos.getAsLong();
        if (s.player != null) {
            s.player.seek(target);
            s.audioClock.seek(target, now);
        } else {
            s.timer.seek(target, now);
        }
    }

    public void seekBy(long deltaMs) { seekTo(masterMs() + deltaMs); }

    /** Jump to the next lyric line (seek to just before it is sung). */
    public void nextLine() {
        Session s = session;
        if (s == null || s.lyrics.isEmpty()) return;
        int i = s.lyrics.indexAt(lyricMs() + cfg.player.leadInMs);
        Lyrics.Line next = s.lyrics.line(i + 1);
        if (next != null) seekTo(next.startMs() + offsetMs() - 50);
    }

    public void prevLine() {
        Session s = session;
        if (s == null || s.lyrics.isEmpty()) return;
        long t = lyricMs();
        int i = s.lyrics.indexAt(t);
        if (i < 0) { seekTo(0); return; }
        Lyrics.Line cur = s.lyrics.line(i);
        // more than 1.5 s into the line: restart it, otherwise go to the previous one
        Lyrics.Line target = (t - cur.startMs() > 1500 || i == 0) ? cur : s.lyrics.line(i - 1);
        seekTo(target.startMs() + offsetMs() - 50);
    }

    // ------------------------------------------------------------------ lyrics lookup
    /** "Find lyrics online" button. */
    public void findLyricsOnline() {
        Session s = session;
        if (s == null) return;
        s.lyricsSource = "looking up LRCLIB...";
        int gen = generation;
        worker.submit(() -> SafeMode.run(SafeMode.Part.NETWORK, () -> findOnline(s, gen, s.kind == Session.Kind.FILE)));
    }

    private void findOnline(Session s, int gen, boolean cacheNextToSong) {
        try {
            double dur = s.durationMs / 1000.0;
            List<LrclibClient.Record> pool = new ArrayList<>();
            LrclibClient.Record exact = null;
            String title = LyricsMatcher.cleanTitle(s.title);
            String artist = SpotifyApi.primaryArtist(s.artist);
            if (!s.artist.isEmpty()) {
                try { exact = lrclib.get(s.title, artist, s.album, dur); } catch (Exception ignored) { }
                if (exact == null && !title.equals(s.title)) { try { exact = lrclib.get(title, artist, s.album, dur); } catch (Exception ignored) { } }
            }
            if (exact != null) pool.add(exact);
            try { pool.addAll(lrclib.search(title, artist)); } catch (Exception ignored) { }
            if (pool.isEmpty()) pool.addAll(lrclib.search((artist + " " + title).strip()));
            List<LrclibClient.Record> ranked = LyricsMatcher.rank(dedupe(pool), s.title, s.artist, dur);
            if (gen != generation) return;
            s.lyricsChoices = ranked;
            SongPrefs.Entry pref = store.songPrefs().peek(s.key);
            LrclibClient.Record pick = null;
            if (pref != null && pref.lrclibId > 0) {
                for (LrclibClient.Record r : ranked) if (r.id() == pref.lrclibId) pick = r;
                if (pick == null) { try { pick = lrclib.getById(pref.lrclibId); } catch (Exception ignored) { } }
            }
            if (pick == null && !ranked.isEmpty()) pick = ranked.get(0);
            if (pick == null) {
                s.lyricsSource = dur > 0 ? "LRCLIB: nothing within 3 s of this song's length" : "LRCLIB: nothing found";
                return;
            }
            applyRecord(s, pick, cacheNextToSong);
        } catch (Exception e) {
            if (gen == generation) s.lyricsSource = "LRCLIB lookup failed: " + SafeMode.shortMessage(e);
        }
    }

    private static List<LrclibClient.Record> dedupe(List<LrclibClient.Record> in) {
        List<LrclibClient.Record> out = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (LrclibClient.Record r : in) if (r != null && seen.add(r.id())) out.add(r);
        return out;
    }

    /** User picked another LRCLIB version from the list: use it and remember the choice. */
    public void chooseLyrics(LrclibClient.Record r) {
        Session s = session;
        if (s == null) return;
        SongPrefs.Entry e = store.songPrefs().get(s.key);
        e.lrclibId = r.id();
        e.lrclibLabel = r.label();
        store.songPrefs().save();
        worker.submit(() -> SafeMode.run(SafeMode.Part.NETWORK, () -> applyRecord(s, r, s.kind == Session.Kind.FILE)));
    }

    private void applyRecord(Session s, LrclibClient.Record r, boolean cacheNextToSong) {
        Lyrics lyr = toLyrics(r, s.durationMs);
        s.lyrics = lyr;
        s.chosenLrclibId = r.id();
        s.lyricsSource = "LRCLIB #" + r.id() + (r.synced() ? " (synced)" : " (approximate: plain lyrics spread over the song)");
        try {
            if (cacheNextToSong && s.audioFile != null) {
                String text = r.synced() ? r.syncedLyrics() : r.plainLyrics();
                Files.writeString(SongLibrary.cachedLyricsPath(s.audioFile), text, StandardCharsets.UTF_8);
            }
            if (s.kind == Session.Kind.SPOTIFY || s.kind == Session.Kind.JAMENDO) {
                Path f = cacheDir.resolve("lyrics").resolve(safe(s.key) + ".json");
                Files.createDirectories(f.getParent());
                Files.writeString(f, ConfigStore.GSON.toJson(r), StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) { }
    }

    static Lyrics toLyrics(LrclibClient.Record r, long durationMs) {
        long dur = durationMs > 0 ? durationMs : Math.round(r.durationSec() * 1000);
        if (r.synced()) return LrcParser.parse(r.syncedLyrics(), dur);
        return PlainSpreader.spread(r.plainLyrics(), dur);
    }

    private LrclibClient.Record cachedRecord(String key) {
        try {
            Path f = cacheDir.resolve("lyrics").resolve(safe(key) + ".json");
            if (!Files.exists(f)) return null;
            JsonObject o = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            return ConfigStore.GSON.fromJson(o, LrclibClient.Record.class);
        } catch (Exception e) {
            return null;
        }
    }

    static String safe(String key) { return key.replaceAll("[^A-Za-z0-9._-]", "_"); }

    // ------------------------------------------------------------------ Spotify
    public void setFollowSpotify(boolean on) {
        cfg.sources.followSpotify = on;
        store.save(cfg);
        if (on) {
            spotify.start(cfg.sources.spotifyMode, cfg.sources.spotifyClientId);
            status = "Following Spotify...";
        } else {
            spotify.stop();
            Session s = session;
            if (s != null && s.kind == Session.Kind.SPOTIFY) { session = null; generation++; }
            status = "Stopped following Spotify";
        }
    }

    private void onSpotify(NowPlaying np) {
        lastSpotify = np;
        if (!cfg.sources.followSpotify) return;
        Session s = session;
        switch (np.kind()) {
            case TRACK -> {
                if (s == null || s.kind != Session.Kind.SPOTIFY || !s.key.equals(np.key())) {
                    // new track: start a Spotify session and look up lyrics
                    if (s != null && s.player != null) s.player.stop();
                    Session ns = new Session(Session.Kind.SPOTIFY, np.key(), np.title(), np.artist());
                    ns.album = np.album();
                    ns.durationMs = np.durationMs();
                    ns.noAudioReason = "Spotify plays the sound itself (in the Spotify app). Sky Lyrics only shows the lyrics.";
                    ns.spotifyClock.seek(np.positionMs(), np.sampleNanos());
                    ns.spotifyClock.setPlaying(np.playing(), np.sampleNanos());
                    begin(ns, "Spotify: " + ns.display());
                    if (cfg.player.nowPlayingMessage) host.message("♪ " + ns.display() + " (Spotify)");
                    int gen = generation;
                    LrclibClient.Record cached = cachedRecord(ns.key);
                    SongPrefs.Entry pref = store.songPrefs().peek(ns.key);
                    if (cached != null && (pref == null || pref.lrclibId == 0 || pref.lrclibId == cached.id())) {
                        applyRecord(ns, cached, false);
                        ns.lyricsSource += " (cached)";
                        worker.submit(() -> SafeMode.run(SafeMode.Part.NETWORK, () -> {
                            // refresh the alternatives list in the background
                            try {
                                List<LrclibClient.Record> pool = lrclib.search(ns.title, SpotifyApi.primaryArtist(ns.artist));
                                if (gen == generation) ns.lyricsChoices = LyricsMatcher.rank(pool, ns.title, ns.artist, ns.durationMs / 1000.0);
                            } catch (Exception ignored) { }
                        }));
                    } else {
                        ns.lyricsSource = "looking up LRCLIB...";
                        worker.submit(() -> SafeMode.run(SafeMode.Part.NETWORK, () -> findOnline(ns, gen, false)));
                    }
                } else {
                    s.hidden = false;
                    s.status = "";
                    s.spotifyClock.setPlaying(np.playing(), np.sampleNanos());
                    s.spotifyClock.sample(np.positionMs(), np.sampleNanos());
                    status = (np.playing() ? "Spotify: " : "Spotify paused: ") + s.display();
                }
            }
            case AD -> {
                if (s != null && s.kind == Session.Kind.SPOTIFY) { s.hidden = true; s.status = np.message(); }
                status = np.message();
            }
            default -> {
                if (s != null && s.kind == Session.Kind.SPOTIFY) {
                    s.status = np.message();
                    if (np.kind() == NowPlaying.Kind.NO_DEVICE || np.kind() == NowPlaying.Kind.NOTHING
                            || np.kind() == NowPlaying.Kind.PODCAST || np.kind() == NowPlaying.Kind.LOCAL_FILE) {
                        s.hidden = true;
                        s.spotifyClock.setPlaying(false, np.sampleNanos());
                    }
                }
                status = np.message();
            }
        }
    }

    /** Why Spotify buttons are disabled, or null if they work. */
    public String spotifyControlReason() {
        if (spotify.effectiveMode() == SkyConfig.SpotifyMode.LOCAL) return LocalMediaSession.unsupportedReason();
        if (!spotifyTokens.connected()) return "Connect Spotify first";
        if (!spotifyTokens.canControl()) return "Controls need the 'control playback' permission: tick it and log in again";
        return null;
    }

    private void spotifyCommand(LocalMediaSession.Cmd cmd, long ms, String what) {
        String reason = spotifyControlReason();
        if (reason != null) { problem = reason; return; }
        spotify.command(cmd, ms).exceptionally(t -> {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            String m = c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage();
            if (m.contains("403")) m = "Spotify only allows this with Premium (the Spotify app on this PC works without)";
            problem = "Spotify " + what + " failed: " + m;
            return null;
        });
    }

    public void spotifyNext() { spotifyCommand(LocalMediaSession.Cmd.NEXT, 0, "next"); }
    public void spotifyPrevious() { spotifyCommand(LocalMediaSession.Cmd.PREVIOUS, 0, "previous"); }

    public String removeSong(SongLibrary.Entry e, Path removedDir) {
        Session s = session;
        if (s != null && s.key.equals(e.key())) stop();
        int moved = 0;
        try {
            Files.createDirectories(removedDir);
            for (Path p : new Path[]{e.audio(), e.lyrics(), e.audio() == null ? null : SongLibrary.cachedLyricsPath(e.audio())}) {
                if (p != null && Files.exists(p)) {
                    Files.move(p, removedDir.resolve(p.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                    moved++;
                }
            }
        } catch (Exception ex) {
            return "Could not remove: " + ex.getMessage();
        }
        library.rescan();
        return moved > 0 ? "Moved to config/skylyrics/removed" : "Nothing to remove";
    }

    public void shutdown() {
        stopInternal(false);
        spotify.stop();
        worker.shutdownNow();
    }
}
