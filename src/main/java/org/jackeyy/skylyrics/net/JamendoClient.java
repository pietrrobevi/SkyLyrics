package org.jackeyy.skylyrics.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Jamendo (Creative Commons music). Needs the user's own free client id from devportal.jamendo.com.
 * Tracks are downloaded as Ogg and cached in config/skylyrics/cache/jamendo.
 */
public final class JamendoClient {
    public static final String BASE = "https://api.jamendo.com/v3.0";

    public record Track(String id, String name, String artist, String album, int durationSec,
                        String audioUrl, String downloadUrl, boolean downloadAllowed, String licenseUrl) {
        public String display() { return artist + " - " + name; }
        public String licenseLabel() { return licenseLabel(licenseUrl); }

        public static String licenseLabel(String url) {
            if (url == null || url.isBlank()) return "Creative Commons";
            String u = url.toLowerCase();
            int i = u.indexOf("/licenses/");
            if (i < 0) return "Creative Commons";
            String rest = u.substring(i + 10);
            String[] parts = rest.split("/");
            String kind = parts[0].toUpperCase();
            String ver = parts.length > 1 ? " " + parts[1] : "";
            return "CC " + kind + ver;
        }
    }

    private final String clientId;

    public JamendoClient(String clientId) { this.clientId = clientId == null ? "" : clientId.strip(); }

    public boolean configured() { return !clientId.isEmpty(); }

    public List<Track> search(String query) throws Exception {
        if (!configured()) throw new IOException("Enter your Jamendo client id first");
        Map<String, String> q = new LinkedHashMap<>();
        q.put("client_id", clientId);
        q.put("format", "json");
        q.put("limit", "25");
        q.put("include", "licenses");
        q.put("audioformat", "ogg");
        q.put("audiodlformat", "ogg");
        if (query != null && !query.isBlank()) q.put("search", query);
        else q.put("order", "popularity_week");
        Http.Response r = Http.get(BASE + "/tracks/?" + Http.query(q), null);
        if (!r.ok()) throw new IOException("Jamendo HTTP " + r.status());
        return parse(r.body());
    }

    public static List<Track> parse(String body) throws IOException {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (root.has("headers")) {
            JsonObject h = root.getAsJsonObject("headers");
            if (h.has("status") && !"success".equals(h.get("status").getAsString())) {
                String msg = h.has("error_message") ? h.get("error_message").getAsString() : "error";
                throw new IOException("Jamendo: " + msg);
            }
        }
        List<Track> out = new ArrayList<>();
        if (!root.has("results")) return out;
        for (JsonElement e : root.getAsJsonArray("results")) {
            JsonObject o = e.getAsJsonObject();
            out.add(new Track(s(o, "id"), s(o, "name"), s(o, "artist_name"), s(o, "album_name"),
                    o.has("duration") ? o.get("duration").getAsInt() : 0,
                    s(o, "audio"), s(o, "audiodownload"),
                    !o.has("audiodownload_allowed") || o.get("audiodownload_allowed").getAsBoolean(),
                    s(o, "license_ccurl")));
        }
        return out;
    }

    /** Downloads (once) and returns the cached Ogg file. */
    public static Path cache(Track t, Path cacheDir) throws Exception {
        Path f = cacheDir.resolve("jamendo-" + t.id().replaceAll("[^0-9A-Za-z]", "") + ".ogg");
        if (Files.exists(f) && Files.size(f) > 1024) return f;
        String url = t.downloadAllowed() && !t.downloadUrl().isBlank() ? t.downloadUrl() : t.audioUrl();
        if (url.isBlank()) throw new IOException("This track has no downloadable audio");
        Http.download(url, f, 60L * 1024 * 1024);
        return f;
    }

    private static String s(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }
}
