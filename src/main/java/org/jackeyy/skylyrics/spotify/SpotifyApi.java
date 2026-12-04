package org.jackeyy.skylyrics.spotify;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jackeyy.skylyrics.net.Http;

import java.io.IOException;
import java.util.Map;

/** Spotify Web API calls used by the mod: read playback state, and optional controls (Premium only). */
public final class SpotifyApi {
    public static final String API = "https://api.spotify.com/v1";

    /** Thrown on HTTP 429; carries Retry-After in seconds. */
    public static final class RateLimited extends IOException {
        public final long retryAfterSec;
        public RateLimited(long s) { super("Rate limited, retry after " + s + " s"); retryAfterSec = s; }
    }

    public static final class Unauthorized extends IOException {
        public Unauthorized() { super("Access token expired"); }
    }

    public NowPlaying playback(String accessToken) throws Exception {
        Http.Response r = Http.get(API + "/me/player?additional_types=episode", Map.of("Authorization", "Bearer " + accessToken));
        long arrival = System.nanoTime();
        return interpret(r.status(), r.body(), r.header("Retry-After"), arrival, r.rttNanos());
    }

    static NowPlaying interpret(int status, String body, String retryAfter, long arrivalNanos, long rttNanos) throws IOException {
        if (status == 204 || (status == 200 && (body == null || body.isBlank()))) {
            return NowPlaying.status(NowPlaying.Kind.NO_DEVICE, "Nothing is playing on Spotify (no active device)");
        }
        if (status == 401) throw new Unauthorized();
        if (status == 429) {
            long s = 5;
            try { s = Long.parseLong(retryAfter.strip()); } catch (Exception ignored) { }
            throw new RateLimited(Math.max(1, s));
        }
        if (status == 403) return NowPlaying.status(NowPlaying.Kind.ERROR, body != null && body.toLowerCase(java.util.Locale.ROOT).contains("premium")
                ? "Spotify wants Premium on the account that made the app"
                : "Spotify refused access: add your account under User Management on the app page");
        if (status / 100 != 2) return NowPlaying.status(NowPlaying.Kind.ERROR, "Spotify HTTP " + status);
        return parse(JsonParser.parseString(body).getAsJsonObject(), arrivalNanos, rttNanos);
    }

    public static NowPlaying parse(JsonObject o, long arrivalNanos, long rttNanos) {
        boolean playing = o.has("is_playing") && o.get("is_playing").getAsBoolean();
        long progress = o.has("progress_ms") && !o.get("progress_ms").isJsonNull() ? o.get("progress_ms").getAsLong() : 0;
        String type = o.has("currently_playing_type") ? o.get("currently_playing_type").getAsString() : "unknown";
        String device = "";
        if (o.has("device") && o.get("device").isJsonObject()) {
            JsonObject d = o.getAsJsonObject("device");
            if (d.has("name") && !d.get("name").isJsonNull()) device = d.get("name").getAsString();
        }
        long rttMs = rttNanos / 1_000_000;
        long pos = progress + (playing ? rttMs / 2 : 0);
        if ("ad".equals(type)) return new NowPlaying(NowPlaying.Kind.AD, "", "Advertisement", "", "", 0, 0, playing, arrivalNanos, rttMs, device, "Ad playing: lyrics hidden");
        JsonElement itemE = o.get("item");
        if ("episode".equals(type)) {
            String name = itemE != null && itemE.isJsonObject() && itemE.getAsJsonObject().has("name") ? itemE.getAsJsonObject().get("name").getAsString() : "Podcast";
            return new NowPlaying(NowPlaying.Kind.PODCAST, "", name, "", "", 0, pos, playing, arrivalNanos, rttMs, device, "Podcast: no lyrics");
        }
        if (itemE == null || !itemE.isJsonObject()) {
            return new NowPlaying(NowPlaying.Kind.NOTHING, "", "", "", "", 0, 0, playing, arrivalNanos, rttMs, device, "Spotify is open but nothing is loaded");
        }
        JsonObject item = itemE.getAsJsonObject();
        String id = item.has("id") && !item.get("id").isJsonNull() ? item.get("id").getAsString() : "";
        String name = item.has("name") ? item.get("name").getAsString() : "";
        long dur = item.has("duration_ms") ? item.get("duration_ms").getAsLong() : 0;
        StringBuilder artists = new StringBuilder();
        if (item.has("artists") && item.get("artists").isJsonArray()) {
            JsonArray a = item.getAsJsonArray("artists");
            for (JsonElement e : a) {
                if (!e.isJsonObject() || !e.getAsJsonObject().has("name")) continue;
                if (artists.length() > 0) artists.append(", ");
                artists.append(e.getAsJsonObject().get("name").getAsString());
            }
        }
        String album = "";
        if (item.has("album") && item.get("album").isJsonObject() && item.getAsJsonObject("album").has("name")) {
            album = item.getAsJsonObject("album").get("name").getAsString();
        }
        boolean local = item.has("is_local") && item.get("is_local").getAsBoolean();
        NowPlaying.Kind kind = local ? NowPlaying.Kind.LOCAL_FILE : NowPlaying.Kind.TRACK;
        return new NowPlaying(kind, id, name, artists.toString(), album, dur, pos, playing,
                arrivalNanos, rttMs, device, local ? "Local file in Spotify: no lyrics" : "");
    }

    /** Primary artist only (LRCLIB matches better with one name). */
    public static String primaryArtist(String artists) {
        int i = artists.indexOf(", ");
        return i > 0 ? artists.substring(0, i) : artists;
    }

    // ---- controls (need user-modify-playback-state and Spotify Premium) ----
    public void pause(String token) throws Exception { control("PUT", "/me/player/pause", token); }
    public void play(String token) throws Exception { control("PUT", "/me/player/play", token); }
    public void next(String token) throws Exception { control("POST", "/me/player/next", token); }
    public void previous(String token) throws Exception { control("POST", "/me/player/previous", token); }
    public void seek(String token, long ms) throws Exception { control("PUT", "/me/player/seek?position_ms=" + Math.max(0, ms), token); }

    private void control(String method, String path, String token) throws Exception {
        Http.Response r = Http.send(method, API + path, Map.of("Authorization", "Bearer " + token), "");
        if (r.status() == 401) throw new Unauthorized();
        if (r.status() == 403) throw new IOException("Spotify Premium is needed for playback controls");
        if (r.status() == 429) throw new RateLimited(5);
        if (r.status() / 100 != 2) throw new IOException("Spotify HTTP " + r.status());
    }
}
