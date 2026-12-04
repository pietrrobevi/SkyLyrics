package org.jackeyy.skylyrics.spotify;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Talks to the real Spotify desktop app through Windows media controls. Skipped unless this is
 * Windows and Spotify is running. Read-only: it sends no play/pause/skip commands.
 */
class LocalSpotifyAppTest {
    @Test
    void readsTheRealSpotifyAppThroughOneHelperProcess() throws Exception {
        Assumptions.assumeTrue(LocalMediaSession.isWindows(), "Windows only");
        Assumptions.assumeTrue(LocalMediaSession.spotifyRunning(), "Spotify app is not open");
        try (LocalMediaSession m = new LocalMediaSession()) {
            NowPlaying np = null;
            long until = System.currentTimeMillis() + 25_000;
            while (System.currentTimeMillis() < until) {
                np = m.read();
                if (np.kind() != NowPlaying.Kind.NOTHING || !np.message().startsWith("Connecting")) break;
                Thread.sleep(250);
            }
            assertNotNull(np);
            System.out.println("SPOTIFY-APP " + np.kind() + " | " + np.artist() + " - " + np.title() + " | " + np.positionMs() + " / " + np.durationMs() + " | playing " + np.playing() + " | " + np.message());
            assertTrue(np.kind() == NowPlaying.Kind.TRACK || np.kind() == NowPlaying.Kind.NO_DEVICE || np.kind() == NowPlaying.Kind.AD
                    || np.kind() == NowPlaying.Kind.NOTHING, "real answer: " + np);
            if (np.kind() == NowPlaying.Kind.TRACK) {
                assertFalse(np.title().isBlank());
                assertTrue(np.durationMs() > 0, "Spotify gives the track length");
                assertTrue(m.helperAlive(), "one long-running helper");
                // a second read comes from the same helper, quickly
                long t0 = System.nanoTime();
                NowPlaying again = m.read();
                assertTrue((System.nanoTime() - t0) / 1_000_000 < 200, "reading is instant (no new PowerShell each time)");
                assertEquals(np.title(), again.title());
                if (!np.playing()) assertEquals(np.positionMs(), again.positionMs(), 50, "paused position is stable");
            }
        }
    }
}
