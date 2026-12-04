package org.jackeyy.skylyrics.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Upgrades old config JSON step by step to {@link SkyConfig#CURRENT_VERSION}.
 * Works on the raw JSON tree so renamed or removed fields never break loading.
 *
 * <ul>
 *   <li>v1: flat file: scale (1.0 = 100%), distance, preset, color, volume (0..1)</li>
 *   <li>v2: nested sections; follow was STATIC/FOLLOW; followMusicVolume was on by default</li>
 *   <li>v3: no arrangement yet, height was in blocks, per-song offsets lived in config.json</li>
 *   <li>v4: current</li>
 * </ul>
 */
public final class ConfigMigrator {
    private ConfigMigrator() {}

    public record Result(JsonObject json, int fromVersion, Map<String, Long> movedSongOffsets) {}

    public static Result migrate(JsonObject in) {
        JsonObject j = in.deepCopy();
        int v = j.has("version") && j.get("version").isJsonPrimitive() ? safeInt(j.get("version"), 1) : 1;
        int from = v;
        Map<String, Long> moved = new LinkedHashMap<>();
        if (v > SkyConfig.CURRENT_VERSION) {
            // file from a newer mod version: keep what we understand
            j.addProperty("version", SkyConfig.CURRENT_VERSION);
            return new Result(j, from, moved);
        }
        if (v <= 1) { v1to2(j); v = 2; }
        if (v == 2) { v2to3(j); v = 3; }
        if (v == 3) { v3to4(j, moved); v = 4; }
        if (v == 4) { v4to5(j); v = 5; }
        j.addProperty("version", SkyConfig.CURRENT_VERSION);
        return new Result(j, from, moved);
    }

    private static void v1to2(JsonObject j) {
        JsonObject pos = obj(j, "position");
        JsonObject player = obj(j, "player");
        if (j.has("scale")) {
            double s = safeDouble(j.remove("scale"), 2.0);
            pos.addProperty("sizePercent", (int) Math.round(s * 100));
        }
        if (j.has("distance")) pos.addProperty("distance", safeInt(j.remove("distance"), 40));
        if (j.has("volume")) {
            double vol = safeDouble(j.remove("volume"), 0.8);
            player.addProperty("volume", (int) Math.round(vol <= 1.0 ? vol * 100 : vol));
        }
        String preset = j.has("preset") ? safeString(j.remove("preset")) : null;
        if (preset != null) {
            LookStyle s = Presets.byName(preset);
            if (s != null) j.add("look", ConfigStore.GSON.toJsonTree(s));
        }
        if (j.has("color")) {
            int c = LookStyle.parseHex(safeString(j.remove("color")), 0xFFFFFF);
            JsonObject look = j.has("look") && j.get("look").isJsonObject() ? j.getAsJsonObject("look")
                    : ConfigStore.GSON.toJsonTree(Presets.cinema()).getAsJsonObject();
            if (look.has("colors") && look.get("colors").isJsonArray() && look.getAsJsonArray("colors").size() > 0) {
                look.getAsJsonArray("colors").set(0, new JsonPrimitive(c));
            }
            j.add("look", look);
        }
    }

    private static void v2to3(JsonObject j) {
        JsonObject pos = obj(j, "position");
        if (pos.has("follow")) {
            String f = safeString(pos.get("follow"));
            if ("STATIC".equalsIgnoreCase(f)) pos.addProperty("follow", "FIXED");
            else if ("FOLLOW".equalsIgnoreCase(f)) pos.addProperty("follow", "SMOOTH");
        }
        JsonObject player = obj(j, "player");
        if (player.has("followMusicVolume")) {
            player.remove("followMusicVolume");
        }
        // "Follow Minecraft's volume" silenced songs when the Music slider was 0: switch it off once.
        player.addProperty("followGameVolume", false);
    }

    private static void v3to4(JsonObject j, Map<String, Long> moved) {
        JsonObject pos = obj(j, "position");
        if (!pos.has("arrangement")) pos.addProperty("arrangement", "SCATTER");
        // v3 height was in blocks and put everything too low; the new value is % of screen, 0 = upper half
        if (pos.has("height")) pos.addProperty("height", 0);
        if (!pos.has("wrapChars")) pos.addProperty("wrapChars", 16);
        if (j.has("songOffsets") && j.get("songOffsets").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : j.getAsJsonObject("songOffsets").entrySet()) {
                moved.put(e.getKey(), (long) safeInt(e.getValue(), 0));
            }
        }
        j.remove("songOffsets");
    }

    private static void v4to5(JsonObject j) {
        // Spotify: "Automatic" (no login needed for the desktop app; uses the account when connected)
        JsonObject src = obj(j, "sources");
        src.addProperty("spotifyMode", "AUTO");
    }

    private static JsonObject obj(JsonObject j, String key) {
        if (!j.has(key) || !j.get(key).isJsonObject()) j.add(key, new JsonObject());
        return j.getAsJsonObject(key);
    }

    private static int safeInt(JsonElement e, int d) { try { return e.getAsInt(); } catch (Exception x) { return d; } }
    private static double safeDouble(JsonElement e, double d) { try { return e.getAsDouble(); } catch (Exception x) { return d; } }
    private static String safeString(JsonElement e) { try { return e.getAsString(); } catch (Exception x) { return null; } }
}
