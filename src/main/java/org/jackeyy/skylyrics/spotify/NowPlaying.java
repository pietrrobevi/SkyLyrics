package org.jackeyy.skylyrics.spotify;

/**
 * What Spotify is doing right now, as one reading.
 * {@code positionMs} is the best estimate of the position at {@code sampleNanos} (System.nanoTime),
 * already corrected by half the request round-trip.
 */
public record NowPlaying(Kind kind, String trackId, String title, String artist, String album, long durationMs,
                         long positionMs, boolean playing, long sampleNanos, long rttMs, String device, String message) {
    public enum Kind {
        TRACK, AD, PODCAST, LOCAL_FILE, NO_DEVICE, NOTHING, NEEDS_RECONNECT, ERROR, RATE_LIMITED
    }

    public static NowPlaying status(Kind k, String message) {
        return new NowPlaying(k, "", "", "", "", 0, 0, false, System.nanoTime(), 0, "", message);
    }

    public boolean hasTrack() { return kind == Kind.TRACK; }

    /** Cache / preference key. Spotify track id when known, otherwise artist + title. */
    public String key() {
        if (trackId != null && !trackId.isBlank()) return "spotify:" + trackId;
        return "media:" + (artist + "|" + title).toLowerCase(java.util.Locale.ROOT);
    }

    public boolean sameTrack(NowPlaying o) { return o != null && key().equals(o.key()) && kind == o.kind; }
}
