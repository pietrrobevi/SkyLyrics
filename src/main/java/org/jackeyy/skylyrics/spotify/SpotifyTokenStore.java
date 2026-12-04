package org.jackeyy.skylyrics.spotify;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Keeps the Spotify refresh token in config/skylyrics/spotify.json and nowhere else.
 * The token is never logged and only ever sent to accounts.spotify.com.
 */
public final class SpotifyTokenStore {
    private final Path file;
    private String refreshToken;
    private String clientId;
    private String scopes = "";

    public SpotifyTokenStore(Path file) { this.file = file; load(); }

    public synchronized void load() {
        refreshToken = null;
        try {
            if (!Files.exists(file)) return;
            JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            if (o.has("refresh_token")) refreshToken = o.get("refresh_token").getAsString();
            if (o.has("client_id")) clientId = o.get("client_id").getAsString();
            if (o.has("scopes")) scopes = o.get("scopes").getAsString();
        } catch (Exception e) {
            refreshToken = null; // unreadable: treat as disconnected
        }
    }

    public synchronized void save(String refresh, String client, String grantedScopes) {
        this.refreshToken = refresh;
        this.clientId = client;
        if (grantedScopes != null) this.scopes = grantedScopes;
        try {
            Files.createDirectories(file.getParent());
            JsonObject o = new JsonObject();
            o.addProperty("refresh_token", refresh);
            o.addProperty("client_id", client);
            o.addProperty("scopes", scopes);
            Files.writeString(file, o.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // still usable for this session
        }
    }

    /** Disconnect: deletes the stored token. */
    public synchronized void clear() {
        refreshToken = null;
        scopes = "";
        try { Files.deleteIfExists(file); } catch (Exception ignored) { }
    }

    public synchronized String refreshToken() { return refreshToken; }
    public synchronized String clientId() { return clientId; }
    public synchronized String scopes() { return scopes; }
    public synchronized boolean connected() { return refreshToken != null && !refreshToken.isBlank(); }
    public synchronized boolean canControl() { return scopes != null && scopes.contains("user-modify-playback-state"); }
}
