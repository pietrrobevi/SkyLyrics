package org.jackeyy.skylyrics.player;

import org.jackeyy.skylyrics.audio.AudioPlayer;
import org.jackeyy.skylyrics.clock.SmoothClock;
import org.jackeyy.skylyrics.clock.TimerClock;
import org.jackeyy.skylyrics.lyrics.Lyrics;
import org.jackeyy.skylyrics.net.LrclibClient;

import java.nio.file.Path;
import java.util.List;

/** Everything about the song that is playing now. Fields written by the controller only. */
public final class Session {
    public enum Kind {
        FILE("My songs"), JAMENDO("Free music (Jamendo)"), LRCLIB("Lyrics only (LRCLIB)"), SPOTIFY("Spotify"), DEMO("Demo");
        public final String label;
        Kind(String l) { label = l; }
    }

    public final Kind kind;
    public final String key;
    public volatile String title;
    public volatile String artist;
    public volatile String album = "";
    public volatile long durationMs;
    public final long seed;

    public volatile Lyrics lyrics = Lyrics.empty();
    public volatile String lyricsSource = "none yet";
    public volatile String noAudioReason;   // null when there is sound
    public volatile String license = "";
    public volatile String licenseUrl = "";
    public volatile boolean hidden;         // e.g. Spotify ad
    public volatile String status = "";
    public volatile List<LrclibClient.Record> lyricsChoices = List.of();
    public volatile long chosenLrclibId;
    public volatile Path audioFile;
    public volatile Path lyricsFile;

    // clocks
    final SmoothClock audioClock = new SmoothClock(SmoothClock.Params.audio());
    final SmoothClock spotifyClock = new SmoothClock(SmoothClock.Params.spotify());
    final TimerClock timer = new TimerClock();
    volatile AudioPlayer player;
    volatile long lastAudioSampleNanos;
    volatile boolean userPaused;
    volatile boolean gamePaused;
    volatile boolean ended;

    public Session(Kind kind, String key, String title, String artist) {
        this.kind = kind;
        this.key = key;
        this.title = title == null ? "" : title;
        this.artist = artist == null ? "" : artist;
        long h = 1125899906842597L;
        for (char c : key.toCharArray()) h = 31 * h + c;
        this.seed = h;
    }

    public boolean hasAudio() { return player != null; }
    public String display() { return artist.isEmpty() ? title : artist + " - " + title; }
}
