package org.jackeyy.skylyrics.config;

import java.util.ArrayList;
import java.util.List;

/** Root config object (config/skylyrics/config.json). Safe to delete: defaults are rebuilt. */
public final class SkyConfig {
    public static final int CURRENT_VERSION = 5;
    public static final int MAX_SAVED_LOOKS = 12;

    public enum Follow { FIXED("Fixed"), SMOOTH("Smooth"), AHEAD("Always ahead"); public final String label; Follow(String l) { label = l; } }
    public enum Arrangement { SCATTER("Scatter"), TRAIL("Trail"), STRAIGHT("Straight"); public final String label; Arrangement(String l) { label = l; } }
    public enum Align { LEFT("Left"), CENTER("Centre"), RIGHT("Right"); public final String label; Align(String l) { label = l; } }
    public enum Repeat { OFF("Off"), ONE("One"), ALL("All"); public final String label; Repeat(String l) { label = l; } }
    public enum SpotifyMode {
        AUTO("Automatic"), LOCAL("Spotify app on this PC"), WEB_API("Spotify account");
        public final String label; SpotifyMode(String l) { label = l; }
    }

    public static final class Position {
        public int distance = 40;          // 3..80 blocks
        public int sizePercent = 200;      // 30..400
        public int height = 0;             // -20..20 % of screen, + is higher
        public int horizontal = 0;         // -40..40 % of screen, + is right
        public Align align = Align.CENTER;
        public Follow follow = Follow.SMOOTH;
        public Arrangement arrangement = Arrangement.SCATTER;
        public int lean = 6;               // -15..15 degrees
        public int lineSpacing = 100;      // 50..200 %
        public int wrapChars = 16;         // 8..40
        public boolean throughTerrain = true;
        public boolean constantSize = true;
        public boolean hasAnchor = false;  // "Place here"
        public float anchorYaw = 0, anchorPitch = 0;
    }

    public static final class Player {
        public int volume = 80;            // 0..100
        public boolean followGameVolume = false; // off by default: a Music slider at 0 silenced songs
        public Repeat repeat = Repeat.OFF;
        public boolean pauseWithGame = true;
        public boolean nowPlayingMessage = true;
        public boolean hideLyrics = false;
        public boolean autoFindLyrics = true;
        public boolean syncDebug = false;
        public int leadInMs = 220;         // lines appear this much before they are sung
        public int extraLatencyMs = 0;     // manual output latency correction
    }

    public static final class Sources {
        public String jamendoClientId = "";
        public String spotifyClientId = "";
        public int spotifyPort = 43117;
        public boolean followSpotify = false;
        public SpotifyMode spotifyMode = SpotifyMode.AUTO; // AUTO: account if connected, else the app on this PC
        public boolean spotifyControls = true;  // request user-modify-playback-state (Premium)
    }

    public int version = CURRENT_VERSION;
    public String lastTab = "search";
    public LookStyle look = Presets.cinema();
    public List<LookStyle> savedLooks = new ArrayList<>();
    public Position position = new Position();
    public Player player = new Player();
    public Sources sources = new Sources();

    public SkyConfig sanitize() {
        if (look == null) look = Presets.cinema();
        look.sanitize();
        if (savedLooks == null) savedLooks = new ArrayList<>();
        savedLooks.removeIf(s -> s == null);
        savedLooks.forEach(LookStyle::sanitize);
        while (savedLooks.size() > MAX_SAVED_LOOKS) savedLooks.remove(savedLooks.size() - 1);
        if (position == null) position = new Position();
        Position p = position;
        p.distance = LookStyle.clamp(p.distance, 3, 80);
        p.sizePercent = LookStyle.clamp(p.sizePercent, 30, 400);
        p.height = LookStyle.clamp(p.height, -20, 20);
        p.horizontal = LookStyle.clamp(p.horizontal, -40, 40);
        if (p.align == null) p.align = Align.CENTER;
        if (p.follow == null) p.follow = Follow.SMOOTH;
        if (p.arrangement == null) p.arrangement = Arrangement.SCATTER;
        p.lean = LookStyle.clamp(p.lean, -15, 15);
        p.lineSpacing = LookStyle.clamp(p.lineSpacing, 50, 200);
        p.wrapChars = LookStyle.clamp(p.wrapChars, 8, 40);
        if (player == null) player = new Player();
        player.volume = LookStyle.clamp(player.volume, 0, 100);
        if (player.repeat == null) player.repeat = Repeat.OFF;
        player.leadInMs = LookStyle.clamp(player.leadInMs, 0, 600);
        player.extraLatencyMs = LookStyle.clamp(player.extraLatencyMs, -500, 500);
        if (sources == null) sources = new Sources();
        if (sources.jamendoClientId == null) sources.jamendoClientId = "";
        if (sources.spotifyClientId == null) sources.spotifyClientId = "";
        if (sources.spotifyMode == null) sources.spotifyMode = SpotifyMode.AUTO;
        sources.spotifyPort = LookStyle.clamp(sources.spotifyPort, 1024, 65535);
        if (lastTab == null) lastTab = "search";
        version = CURRENT_VERSION;
        return this;
    }
}
