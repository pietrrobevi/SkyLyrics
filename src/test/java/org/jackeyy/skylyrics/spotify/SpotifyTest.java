package org.jackeyy.skylyrics.spotify;

import com.google.gson.JsonParser;
import org.jackeyy.skylyrics.net.LrclibClient;
import org.jackeyy.skylyrics.net.LyricsMatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Spotify Web API handling against recorded-style JSON (no live account was used). */
class SpotifyTest {
    static final long RTT = 80_000_000L; // 80 ms

    static final String TRACK = """
            {"device":{"id":"d","is_active":true,"name":"My PC","type":"Computer"},
             "progress_ms":42000,"is_playing":true,"currently_playing_type":"track",
             "item":{"id":"4uLU6hMCjMI75M1A2tKUQC","name":"Some Song","duration_ms":215000,"is_local":false,
                     "album":{"name":"Some Album"},"artists":[{"name":"First"},{"name":"Second"}]}}""";

    @Test
    void parsesTrackAndAddsHalfTheRoundTrip() throws Exception {
        NowPlaying np = SpotifyApi.interpret(200, TRACK, null, 123, RTT);
        assertEquals(NowPlaying.Kind.TRACK, np.kind());
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", np.trackId());
        assertEquals("Some Song", np.title());
        assertEquals("First, Second", np.artist());
        assertEquals("First", SpotifyApi.primaryArtist(np.artist()));
        assertEquals("Some Album", np.album());
        assertEquals(215000, np.durationMs());
        assertEquals(42040, np.positionMs(), "progress + RTT/2");
        assertTrue(np.playing());
        assertEquals("spotify:4uLU6hMCjMI75M1A2tKUQC", np.key());
    }

    @Test
    void pausedTrackDoesNotAddRoundTrip() throws Exception {
        NowPlaying np = SpotifyApi.interpret(200, TRACK.replace("\"is_playing\":true", "\"is_playing\":false"), null, 0, RTT);
        assertEquals(42000, np.positionMs());
        assertFalse(np.playing());
    }

    @Test
    void adsPodcastsLocalFilesAndNoDevice() throws Exception {
        NowPlaying ad = SpotifyApi.interpret(200, "{\"is_playing\":true,\"currently_playing_type\":\"ad\",\"item\":null,\"progress_ms\":3000}", null, 0, RTT);
        assertEquals(NowPlaying.Kind.AD, ad.kind());
        NowPlaying ep = SpotifyApi.interpret(200, "{\"is_playing\":true,\"currently_playing_type\":\"episode\",\"progress_ms\":1,\"item\":{\"name\":\"Pod\"}}", null, 0, RTT);
        assertEquals(NowPlaying.Kind.PODCAST, ep.kind());
        NowPlaying local = SpotifyApi.interpret(200, TRACK.replace("\"is_local\":false", "\"is_local\":true").replace("\"id\":\"4uLU6hMCjMI75M1A2tKUQC\"", "\"id\":null"), null, 0, RTT);
        assertEquals(NowPlaying.Kind.LOCAL_FILE, local.kind());
        assertEquals(NowPlaying.Kind.NO_DEVICE, SpotifyApi.interpret(204, "", null, 0, RTT).kind());
        assertEquals(NowPlaying.Kind.NO_DEVICE, SpotifyApi.interpret(200, "", null, 0, RTT).kind());
        assertEquals(NowPlaying.Kind.ERROR, SpotifyApi.interpret(403, "{}", null, 0, RTT).kind());
        assertEquals(NowPlaying.Kind.ERROR, SpotifyApi.interpret(502, "x", null, 0, RTT).kind());
    }

    @Test
    void rateLimitAndExpiredToken() {
        SpotifyApi.RateLimited rl = assertThrows(SpotifyApi.RateLimited.class, () -> SpotifyApi.interpret(429, "", "7", 0, RTT));
        assertEquals(7, rl.retryAfterSec);
        assertEquals(5, assertThrows(SpotifyApi.RateLimited.class, () -> SpotifyApi.interpret(429, "", null, 0, RTT)).retryAfterSec);
        assertThrows(SpotifyApi.Unauthorized.class, () -> SpotifyApi.interpret(401, "{}", null, 0, RTT));
    }

    @Test
    void pkceMatchesRfc7636Vector() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));
        String v = Pkce.verifier();
        assertTrue(v.length() >= 43 && v.length() <= 128);
        assertTrue(v.matches("[A-Za-z0-9._~-]+"));
        assertNotEquals(v, Pkce.verifier());
    }

    @Test
    void authorizeUrlUsesLoopbackIpAndScopes() {
        String url = SpotifyAuth.authorizeUrl("abc123", 43117, "CHAL", "STATE", false);
        assertTrue(url.startsWith("https://accounts.spotify.com/authorize?"));
        Map<String, String> q = SpotifyAuth.parseQuery(url.substring(url.indexOf('?') + 1));
        assertEquals("abc123", q.get("client_id"));
        assertEquals("code", q.get("response_type"));
        assertEquals("http://127.0.0.1:43117/callback", q.get("redirect_uri"));
        assertFalse(q.get("redirect_uri").contains("localhost"), "Spotify no longer accepts localhost");
        assertEquals("S256", q.get("code_challenge_method"));
        assertEquals("CHAL", q.get("code_challenge"));
        assertEquals("STATE", q.get("state"));
        assertEquals("user-read-playback-state user-read-currently-playing", q.get("scope"));
        String withControl = SpotifyAuth.authorizeUrl("abc123", 43117, "C", "S", true);
        assertTrue(SpotifyAuth.parseQuery(withControl.substring(withControl.indexOf('?') + 1)).get("scope").contains("user-modify-playback-state"));
    }

    @Test
    void tokenStoreOnlyInSpotifyJsonAndDeletedOnDisconnect(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("spotify.json");
        SpotifyTokenStore s = new SpotifyTokenStore(f);
        assertNull(s.refreshToken());
        s.save("REFRESH-SECRET", "cid", "user-read-playback-state user-modify-playback-state");
        assertTrue(Files.readString(f).contains("REFRESH-SECRET"));
        assertTrue(s.canControl());
        SpotifyTokenStore again = new SpotifyTokenStore(f);
        assertEquals("REFRESH-SECRET", again.refreshToken());
        again.clear();
        assertFalse(Files.exists(f), "Disconnect deletes the file");
        assertNull(new SpotifyTokenStore(f).refreshToken());
        // secret never in the error log
        Path log = dir.resolve("errors.log");
        assertTrue(!Files.exists(log) || !Files.readString(log).contains("REFRESH-SECRET"));
    }

    @Test
    void windowsMediaSessionParse() {
        long wall = 1_700_000_000_000L;
        String json = "{\"found\":true,\"status\":\"Playing\",\"title\":\"Song\",\"artist\":\"Band\",\"album\":\"LP\",\"positionMs\":10000,\"endMs\":200000,\"lastUpdated\":" + (wall - 500) + ",\"now\":" + wall + "}";
        NowPlaying np = LocalMediaSession.parseWindows("noise before " + json, 5, wall + 100);
        assertEquals(NowPlaying.Kind.TRACK, np.kind());
        assertEquals(10_600, np.positionMs(), "adds the time since the timeline update and the script exit");
        assertEquals("media:band|song", np.key().toLowerCase());
        assertEquals(NowPlaying.Kind.NO_DEVICE, LocalMediaSession.parseWindows("{\"found\":false}", 0, 0).kind());
        assertEquals(NowPlaying.Kind.ERROR, LocalMediaSession.parseWindows("garbage", 0, 0).kind());
        String ad = "{\"found\":true,\"status\":\"Playing\",\"title\":\"Advertisement\",\"artist\":\"\",\"album\":\"\",\"positionMs\":0,\"endMs\":0,\"lastUpdated\":0,\"now\":0}";
        assertEquals(NowPlaying.Kind.AD, LocalMediaSession.parseWindows(ad, 0, 0).kind());
    }

    @Test
    void cleanTitleForLrclib() {
        assertEquals("After The Storm", LyricsMatcher.cleanTitle("After The Storm (feat. Tyler, The Creator & Bootsy Collins)"));
        assertEquals("Song", LyricsMatcher.cleanTitle("Song - Remastered 2011"));
        assertEquals("Song", LyricsMatcher.cleanTitle("Song (2011 Remaster)"));
        assertEquals("Song", LyricsMatcher.cleanTitle("Song [ft. Someone]"));
        assertEquals("Song", LyricsMatcher.cleanTitle("Song (with Other Artist)"));
        assertEquals("Song - Live", LyricsMatcher.cleanTitle("Song - Live"), "live versions keep their name (other timing)");
        assertEquals("Song (Acoustic)", LyricsMatcher.cleanTitle("Song (Acoustic)"));
        assertEquals("(feat. X)", LyricsMatcher.cleanTitle("(feat. X)"), "never empty");
        // ranking uses the clean name: the feat. title matches the plain LRCLIB title exactly
        List<LrclibClient.Record> rs = List.of(rec(1, "After The Storm", "Kali Uchis", 207, true), rec(2, "After The Storm - Remix", "Kali Uchis", 207, true));
        assertEquals(1, LyricsMatcher.best(rs, "After The Storm (feat. Tyler, The Creator & Bootsy Collins)", "Kali Uchis", 207.4).id());
    }

    @Test
    void autoModeUsesAccountOnlyWhenConnected() {
        assertEquals(org.jackeyy.skylyrics.config.SkyConfig.SpotifyMode.LOCAL, SpotifyFollower.choose(org.jackeyy.skylyrics.config.SkyConfig.SpotifyMode.AUTO, false));
        assertEquals(org.jackeyy.skylyrics.config.SkyConfig.SpotifyMode.WEB_API, SpotifyFollower.choose(org.jackeyy.skylyrics.config.SkyConfig.SpotifyMode.AUTO, true));
        assertEquals(org.jackeyy.skylyrics.config.SkyConfig.SpotifyMode.LOCAL, SpotifyFollower.choose(org.jackeyy.skylyrics.config.SkyConfig.SpotifyMode.LOCAL, true));
    }

    @Test
    void friendlyErrorsAndPremiumMessage() throws Exception {
        assertTrue(SpotifyAuth.friendly(new java.io.IOException("Token exchange failed: {\"error\":\"invalid_client\"}")).contains("Client ID"));
        assertTrue(SpotifyApi.interpret(403, "{\"error\":{\"message\":\"Active premium subscription required for the owner of the app.\"}}", null, 0, 0).message().contains("Premium"));
        assertTrue(SpotifyApi.interpret(403, "{}", null, 0, 0).message().contains("User Management"));
    }

    @Test
    void spotifyProcessNames() {
        assertTrue(LocalMediaSession.isSpotifyCommand("C:\\Users\\me\\AppData\\Roaming\\Spotify\\Spotify.exe"));
        assertTrue(LocalMediaSession.isSpotifyCommand("/usr/bin/spotify"));
        assertTrue(LocalMediaSession.isSpotifyCommand("/Applications/Spotify.app/Contents/MacOS/Spotify"));
        assertFalse(LocalMediaSession.isSpotifyCommand("C:\\Program Files\\SpotifyHelper\\helper.exe"));
        assertFalse(LocalMediaSession.isSpotifyCommand("/usr/bin/java"));
    }

    // ------------------------------------------------------------- LRCLIB matching
    static LrclibClient.Record rec(long id, String t, String a, double dur, boolean synced) {
        return new LrclibClient.Record(id, t, a, "", dur, false, "plain words", synced ? "[00:01.00]x" : null);
    }

    @Test
    void matcherKeepsDurationWithin3sAndPrefersSynced() {
        List<LrclibClient.Record> rs = List.of(
                rec(1, "Song", "Band", 200, false),
                rec(2, "Song", "Band", 202.5, true),
                rec(3, "Song", "Band", 206, true),       // 6 s off: rejected
                rec(4, "Song (Live)", "Band", 200, true),
                new LrclibClient.Record(5, "Song", "Band", "", 200, true, null, null)); // instrumental
        List<LrclibClient.Record> ranked = LyricsMatcher.rank(rs, "Song", "Band", 200);
        assertFalse(ranked.stream().anyMatch(r -> r.id() == 3 || r.id() == 5));
        assertEquals(2, ranked.get(0).id(), "synced beats plain, exact name beats (Live)");
        assertFalse(LyricsMatcher.acceptable(rs.get(2), 200));
        assertTrue(LyricsMatcher.acceptable(rs.get(0), 0), "unknown duration accepts");
    }

    @Test
    void lrclibJsonParse() {
        String body = "[{\"id\":7,\"trackName\":\"T\",\"artistName\":\"A\",\"albumName\":\"L\",\"duration\":180.0,\"instrumental\":false,\"plainLyrics\":\"a\\nb\",\"syncedLyrics\":\"[00:01.00]a\"}," +
                "{\"id\":8,\"trackName\":\"T2\",\"artistName\":null,\"duration\":null,\"instrumental\":true,\"plainLyrics\":null,\"syncedLyrics\":null}]";
        List<LrclibClient.Record> l = LrclibClient.parseList(body);
        assertEquals(2, l.size());
        assertTrue(l.get(0).synced());
        assertEquals(180.0, l.get(0).durationSec());
        assertFalse(l.get(1).hasAny());
        assertEquals("", l.get(1).artistName());
        assertTrue(LrclibClient.parseList("not json").isEmpty());
        assertNotNull(LrclibClient.parse(JsonParser.parseString("{}").getAsJsonObject()));
    }
}
