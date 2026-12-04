package org.jackeyy.skylyrics.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * LRCLIB (https://lrclib.net) public API: /api/get and /api/search. Free, no key, lyrics only (no audio).
 */
public final class LrclibClient {
    public static final String BASE = "https://lrclib.net/api";

    public record Record(long id, String trackName, String artistName, String albumName, double durationSec,
                         boolean instrumental, String plainLyrics, String syncedLyrics) {
        public boolean synced() { return syncedLyrics != null && !syncedLyrics.isBlank(); }
        public boolean hasAny() { return synced() || (plainLyrics != null && !plainLyrics.isBlank()); }
        public String label() {
            int d = (int) Math.round(durationSec);
            return artistName + " - " + trackName + "  (" + (d / 60) + ":" + String.format("%02d", d % 60) + (synced() ? ", synced" : ", plain") + ")";
        }
    }

    /** Exact lookup by signature. Returns null on 404. */
    public Record get(String track, String artist, String album, double durationSec) throws Exception {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("track_name", track);
        q.put("artist_name", artist);
        if (album != null && !album.isBlank()) q.put("album_name", album);
        if (durationSec > 0) q.put("duration", String.valueOf(Math.round(durationSec)));
        Http.Response r = Http.get(BASE + "/get?" + Http.query(q), null);
        if (r.status() == 404) return null;
        if (!r.ok()) throw new java.io.IOException("LRCLIB HTTP " + r.status());
        return parse(JsonParser.parseString(r.body()).getAsJsonObject());
    }

    public Record getById(long id) throws Exception {
        Http.Response r = Http.get(BASE + "/get/" + id, null);
        if (r.status() == 404) return null;
        if (!r.ok()) throw new java.io.IOException("LRCLIB HTTP " + r.status());
        return parse(JsonParser.parseString(r.body()).getAsJsonObject());
    }

    /** Free-text search. */
    public List<Record> search(String query) throws Exception {
        return searchUrl(BASE + "/search?" + Http.query(Map.of("q", query)));
    }

    public List<Record> search(String track, String artist) throws Exception {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("track_name", track);
        if (artist != null && !artist.isBlank()) q.put("artist_name", artist);
        return searchUrl(BASE + "/search?" + Http.query(q));
    }

    private List<Record> searchUrl(String url) throws Exception {
        Http.Response r = Http.get(url, null);
        if (!r.ok()) throw new java.io.IOException("LRCLIB HTTP " + r.status());
        return parseList(r.body());
    }

    public static List<Record> parseList(String body) {
        List<Record> out = new ArrayList<>();
        JsonElement e;
        try { e = JsonParser.parseString(body == null ? "" : body); } catch (Exception bad) { return out; }
        if (e == null || !e.isJsonArray()) return out;
        JsonArray a = e.getAsJsonArray();
        for (JsonElement x : a) if (x.isJsonObject()) out.add(parse(x.getAsJsonObject()));
        return out;
    }

    public static Record parse(JsonObject o) {
        return new Record(
                o.has("id") && !o.get("id").isJsonNull() ? o.get("id").getAsLong() : 0,
                str(o, "trackName"), str(o, "artistName"), str(o, "albumName"),
                o.has("duration") && !o.get("duration").isJsonNull() ? o.get("duration").getAsDouble() : 0,
                o.has("instrumental") && !o.get("instrumental").isJsonNull() && o.get("instrumental").getAsBoolean(),
                strOrNull(o, "plainLyrics"), strOrNull(o, "syncedLyrics"));
    }

    private static String str(JsonObject o, String k) { String s = strOrNull(o, k); return s == null ? "" : s; }
    private static String strOrNull(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }
}
