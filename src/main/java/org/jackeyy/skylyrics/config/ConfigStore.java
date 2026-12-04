package org.jackeyy.skylyrics.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Loads / saves config.json with migration. A broken file is moved aside and defaults are used. */
public final class ConfigStore {
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    private final SongPrefs songPrefs;
    private String lastProblem;

    public ConfigStore(Path dir) {
        this.file = dir.resolve("config.json");
        this.songPrefs = new SongPrefs(dir.resolve("songs.json"));
    }

    public SongPrefs songPrefs() { return songPrefs; }
    public String lastProblem() { return lastProblem; }

    public SkyConfig load() {
        lastProblem = null;
        songPrefs.load();
        if (!Files.exists(file)) return new SkyConfig().sanitize();
        try {
            String txt = Files.readString(file, StandardCharsets.UTF_8);
            JsonObject raw = JsonParser.parseString(txt).getAsJsonObject();
            ConfigMigrator.Result r = ConfigMigrator.migrate(raw);
            SkyConfig cfg = GSON.fromJson(r.json(), SkyConfig.class);
            if (cfg == null) cfg = new SkyConfig();
            cfg.sanitize();
            if (!r.movedSongOffsets().isEmpty()) {
                r.movedSongOffsets().forEach((k, v) -> songPrefs.get(k).offsetMs = v);
                songPrefs.save();
            }
            if (r.fromVersion() != SkyConfig.CURRENT_VERSION) {
                Files.copy(file, file.resolveSibling("config.v" + r.fromVersion() + ".bak.json"), StandardCopyOption.REPLACE_EXISTING);
                save(cfg);
            }
            return cfg;
        } catch (Exception e) {
            lastProblem = "Config could not be read, defaults used (old file kept as config.broken.json)";
            try { Files.move(file, file.resolveSibling("config.broken.json"), StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) { }
            return new SkyConfig().sanitize();
        }
    }

    public synchronized void save(SkyConfig cfg) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling("config.json.tmp");
            Files.writeString(tmp, GSON.toJson(cfg), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailed) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            lastProblem = "Could not save config: " + e.getMessage();
        }
    }
}
