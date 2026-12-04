package org.jackeyy.skylyrics.spotify;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.jackeyy.skylyrics.net.Http;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Spotify Authorization Code flow with PKCE. Opens the browser, listens on a short-lived loopback
 * HTTP server (http://127.0.0.1:PORT/callback, never "localhost", which Spotify no longer accepts),
 * exchanges the code, then closes the listener.
 */
public final class SpotifyAuth {
    public static final String AUTHORIZE = "https://accounts.spotify.com/authorize";
    public static final String TOKEN = "https://accounts.spotify.com/api/token";
    public static final String READ_SCOPES = "user-read-playback-state user-read-currently-playing";
    public static final String CONTROL_SCOPE = "user-modify-playback-state";
    static final long LOGIN_TIMEOUT_SEC = 180;

    public record Tokens(String accessToken, String refreshToken, long expiresAtNanos, String scopes) {}

    public static String redirectUri(int port) { return "http://127.0.0.1:" + port + "/callback"; }

    public static String scopes(boolean control) { return control ? READ_SCOPES + " " + CONTROL_SCOPE : READ_SCOPES; }

    public static String authorizeUrl(String clientId, int port, String challenge, String state, boolean control) {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("client_id", clientId);
        q.put("response_type", "code");
        q.put("redirect_uri", redirectUri(port));
        q.put("code_challenge_method", "S256");
        q.put("code_challenge", challenge);
        q.put("state", state);
        q.put("scope", scopes(control));
        return AUTHORIZE + "?" + Http.query(q);
    }

    /**
     * Starts the login. {@code openBrowser} receives the URL. The future completes with tokens,
     * or exceptionally (timeout, denied, port busy).
     */
    /** The login that is waiting for the browser, so pressing the button again replaces it instead of failing. */
    private static Runnable pending;

    public static CompletableFuture<Tokens> login(String clientId, int port, boolean control, Consumer<String> openBrowser) {
        synchronized (SpotifyAuth.class) {
            if (pending != null) { pending.run(); pending = null; }
        }
        CompletableFuture<Tokens> result = new CompletableFuture<>();
        String verifier = Pkce.verifier();
        String state = Pkce.state();
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), port), 0);
        } catch (IOException e) {
            result.completeExceptionally(new IOException("Port " + port + " is used by another program. Close it (or another Minecraft), then try again.", e));
            return result;
        }
        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SkyLyrics-SpotifyLogin");
            t.setDaemon(true);
            return t;
        });
        Runnable shutdown = () -> {
            try { server.stop(0); } catch (Exception ignored) { }
            timer.shutdownNow();
            result.completeExceptionally(new IOException("Login replaced by a new one"));
        };
        synchronized (SpotifyAuth.class) { pending = shutdown; }
        server.createContext("/callback", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String html;
            try {
                if (q.containsKey("error")) throw new IOException("access_denied".equals(q.get("error"))
                        ? "You pressed Cancel on the Spotify page" : "Spotify said: " + q.get("error"));
                if (!state.equals(q.get("state"))) throw new IOException("State mismatch, login ignored");
                String code = q.get("code");
                if (code == null) throw new IOException("No code in callback");
                Tokens t = exchange(clientId, port, code, verifier);
                html = "<html><body style='font-family:sans-serif;background:#121212;color:#eee;text-align:center;padding-top:80px'>"
                        + "<h1 style='color:#1DB954'>&#10003; Connected</h1><h2>Sky Lyrics can now follow your Spotify</h2>"
                        + "<p>Close this tab and go back to Minecraft. Lyrics appear as soon as you play a song.</p></body></html>";
                result.complete(t);
            } catch (Exception e) {
                html = "<html><body style='font-family:sans-serif;background:#121212;color:#eee;text-align:center;padding-top:80px'>"
                        + "<h2>Sky Lyrics: login did not work</h2><p>" + escape(friendly(e)) + "</p>"
                        + "<p>Go back to Minecraft and press <b>Log in with Spotify</b> again.</p></body></html>";
                result.completeExceptionally(e);
            }
            byte[] b = html.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(b); }
            timer.schedule(shutdown, 300, TimeUnit.MILLISECONDS);
        });
        server.start();
        timer.schedule(() -> {
            result.completeExceptionally(new IOException("Login timed out"));
            shutdown.run();
        }, LOGIN_TIMEOUT_SEC, TimeUnit.SECONDS);
        try {
            openBrowser.accept(authorizeUrl(clientId, port, Pkce.challenge(verifier), state, control));
        } catch (Exception e) {
            shutdown.run();
            result.completeExceptionally(e);
        }
        return result;
    }

    /** A message a player understands. */
    public static String friendly(Throwable e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        String l = m.toLowerCase(java.util.Locale.ROOT);
        if (l.contains("invalid_client")) return "Spotify does not know this Client ID. Copy it again from your app's page.";
        if (l.contains("redirect")) return "The redirect URI in your Spotify app must be exactly " + redirectUri(43117) + " (press Add, then Save).";
        if (l.contains("invalid_grant")) return "The login code expired. Please try again.";
        return m;
    }

    static Tokens exchange(String clientId, int port, String code, String verifier) throws Exception {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("grant_type", "authorization_code");
        f.put("code", code);
        f.put("redirect_uri", redirectUri(port));
        f.put("client_id", clientId);
        f.put("code_verifier", verifier);
        return tokenRequest(f, null);
    }

    /** Refreshes the access token. Spotify may rotate the refresh token: use the returned one. */
    public static Tokens refresh(String clientId, String refreshToken) throws Exception {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("grant_type", "refresh_token");
        f.put("refresh_token", refreshToken);
        f.put("client_id", clientId);
        return tokenRequest(f, refreshToken);
    }

    public static final class AuthException extends IOException {
        public final int status;
        public AuthException(int status, String msg) { super(msg); this.status = status; }
    }

    private static Tokens tokenRequest(Map<String, String> form, String previousRefresh) throws Exception {
        Http.Response r = Http.send("POST", TOKEN, Map.of("Content-Type", "application/x-www-form-urlencoded"), Http.query(form));
        if (!r.ok()) {
            String err = "HTTP " + r.status();
            try {
                JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
                if (o.has("error_description")) err = o.get("error_description").getAsString();
                else if (o.has("error")) err = o.get("error").getAsString();
            } catch (Exception ignored) { }
            throw new AuthException(r.status(), "Spotify token request failed: " + err);
        }
        JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
        String access = o.get("access_token").getAsString();
        String refresh = o.has("refresh_token") ? o.get("refresh_token").getAsString() : previousRefresh;
        long expires = o.has("expires_in") ? o.get("expires_in").getAsLong() : 3600;
        String scope = o.has("scope") ? o.get("scope").getAsString() : null;
        return new Tokens(access, refresh, System.nanoTime() + (expires - 60) * 1_000_000_000L, scope);
    }

    static Map<String, String> parseQuery(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null) return m;
        for (String kv : raw.split("&")) {
            int i = kv.indexOf('=');
            if (i <= 0) continue;
            m.put(URLDecoder.decode(kv.substring(0, i), StandardCharsets.UTF_8), URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
