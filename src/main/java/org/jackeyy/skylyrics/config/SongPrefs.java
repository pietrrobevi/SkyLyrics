package org.jackeyy.skylyrics.config;

import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Per-song memory (timing offset, chosen LRCLIB version). Keyed by file name, Jamendo id or Spotify track id. */
public final class SongPrefs {
    public static final class Entry {
        public long offsetMs = 0;
        public long lrclibId = 0;     // 0 = automatic choice
        public String lrclibLabel = "";
    }

    private final Path file;
    private Map<String, Entry> map = new LinkedHashMap<>();

    public SongPrefs(Path file) { this.file = file; }

    public synchronized void load() {
        try {
            if (!Files.exists(file)) return;
            Type t = new TypeToken<LinkedHashMap<String, Entry>>() {}.getType();
            Map<String, Entry> m = ConfigStore.GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), t);
            if (m != null) { m.values().removeIf(e -> e == null); map = m; }
        } catch (Exception e) {
            map = new LinkedHashMap<>();
        }
    }

    public synchronized Entry get(String key) { return map.computeIfAbsent(key, k -> new Entry()); }
    public synchronized Entry peek(String key) { return map.get(key); }

    public synchronized void save() {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, ConfigStore.GSON.toJson(map), StandardCharsets.UTF_8);
        } catch (Exception ignored) { }
    }
}
