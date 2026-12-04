package org.jackeyy.skylyrics.spotify;

import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.core.SafeMode;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Follows Spotify while "Show Spotify lyrics" is on. AUTO mode uses the Spotify account (Web API) when one is
 * connected and falls back to the Spotify app on this computer (no login) otherwise, or when the account stops
 * working. Web API polls every 2.5 s, the local app every 1-2 s.
 * Respects Retry-After on 429, backs off on errors, refreshes an expired token once, then asks to reconnect.
 * Everything runs on its own daemon thread; the game thread is never blocked.
 */
public final class SpotifyFollower {
    public static final long POLL_MS = 2500;
    public static final long LOCAL_POLL_MS = 3000;
    static final long MAX_BACKOFF_MS = 60_000;

    private final SpotifyTokenStore tokens;
    private final SpotifyApi api = new SpotifyApi();
    private final LocalMediaSession local;
    private final Consumer<NowPlaying> listener;
    private ScheduledExecutorService exec;
    private ScheduledFuture<?> next;
    private volatile boolean running;
    private volatile SkyConfig.SpotifyMode mode = SkyConfig.SpotifyMode.AUTO;
    private volatile SkyConfig.SpotifyMode effective = SkyConfig.SpotifyMode.LOCAL;
    private volatile String accountProblem;
    private volatile String clientId = "";
    private volatile String accessToken;
    private volatile long accessExpiresNanos;
    private volatile NowPlaying latest = NowPlaying.status(NowPlaying.Kind.NOTHING, "Not following Spotify");
    private long backoffMs = 0;

    public SpotifyFollower(SpotifyTokenStore tokens, Consumer<NowPlaying> listener) {
        this(tokens, listener, new LocalMediaSession());
    }

    SpotifyFollower(SpotifyTokenStore tokens, Consumer<NowPlaying> listener, LocalMediaSession local) {
        this.tokens = tokens;
        this.listener = listener;
        this.local = local;
    }

    public synchronized void start(SkyConfig.SpotifyMode m, String client) {
        mode = m;
        clientId = client == null ? "" : client.strip();
        if (running) { reschedule(0); return; }
        running = true;
        exec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SkyLyrics-Spotify");
            t.setDaemon(true);
            return t;
        });
        reschedule(0);
    }

    public synchronized void stop() {
        running = false;
        if (exec != null) exec.shutdownNow();
        exec = null;
        local.close();
        latest = NowPlaying.status(NowPlaying.Kind.NOTHING, "Not following Spotify");
    }

    public boolean running() { return running; }
    public NowPlaying latest() { return latest; }
    public SkyConfig.SpotifyMode mode() { return mode; }
    /** What is really used right now: LOCAL (the app on this PC) or WEB_API (the account). */
    public SkyConfig.SpotifyMode effectiveMode() { return effective; }
    /** Why the account is not used in AUTO mode (null if fine or not connected). */
    public String accountProblem() { return accountProblem; }

    static SkyConfig.SpotifyMode choose(SkyConfig.SpotifyMode m, boolean connected) {
        if (m == SkyConfig.SpotifyMode.AUTO) return connected ? SkyConfig.SpotifyMode.WEB_API : SkyConfig.SpotifyMode.LOCAL;
        return m;
    }

    /** Poll again right away (e.g. after a seek or a control button). */
    public synchronized void pollSoon() { if (running) reschedule(150); }

    private synchronized void reschedule(long delayMs) {
        if (!running || exec == null) return;
        if (next != null) next.cancel(false);
        next = exec.schedule(this::pollOnce, delayMs, TimeUnit.MILLISECONDS);
    }

    private void pollOnce() {
        if (!running) return;
        SkyConfig.SpotifyMode eff = choose(mode, tokens.connected());
        if (mode == SkyConfig.SpotifyMode.AUTO && eff == SkyConfig.SpotifyMode.WEB_API && accountProblem != null) eff = SkyConfig.SpotifyMode.LOCAL;
        effective = eff;
        long delay = eff == SkyConfig.SpotifyMode.LOCAL ? local.pollMs() : POLL_MS;
        NowPlaying np;
        try {
            if (eff == SkyConfig.SpotifyMode.LOCAL) {
                np = local.read();
                // in AUTO, try the account again now and then (it may work again)
                if (accountProblem != null && ++localPolls % 60 == 0) accountProblem = null;
            } else {
                np = pollWeb();
                if (mode == SkyConfig.SpotifyMode.AUTO && np.kind() == NowPlaying.Kind.ERROR) {
                    accountProblem = np.message();
                    effective = SkyConfig.SpotifyMode.LOCAL;
                    np = local.read();
                    delay = local.pollMs();
                }
            }
            backoffMs = 0;
        } catch (SpotifyApi.RateLimited rl) {
            np = NowPlaying.status(NowPlaying.Kind.RATE_LIMITED, "Spotify asked us to slow down (" + rl.retryAfterSec + " s)");
            delay = Math.max(delay, rl.retryAfterSec * 1000);
        } catch (NeedsReconnect nr) {
            if (mode == SkyConfig.SpotifyMode.AUTO) {
                // account login expired or missing: keep going with the app on this PC
                accountProblem = nr.getMessage();
                effective = SkyConfig.SpotifyMode.LOCAL;
                publish(local.read());
                reschedule(local.pollMs());
                return;
            }
            np = NowPlaying.status(NowPlaying.Kind.NEEDS_RECONNECT, nr.getMessage());
            publish(np);
            return; // stop polling until the user reconnects
        } catch (Throwable t) {
            backoffMs = backoffMs == 0 ? 5000 : Math.min(MAX_BACKOFF_MS, backoffMs * 2);
            delay = Math.max(delay, backoffMs);
            np = NowPlaying.status(NowPlaying.Kind.ERROR, "Spotify: " + SafeMode.shortMessage(t) + " (retrying in " + delay / 1000 + " s)");
        }
        publish(np);
        reschedule(delay);
    }

    private int localPolls;

    private void publish(NowPlaying np) {
        latest = np;
        SafeMode.run(SafeMode.Part.SPOTIFY, () -> listener.accept(np));
    }

    static final class NeedsReconnect extends Exception {
        NeedsReconnect(String m) { super(m); }
    }

    private NowPlaying pollWeb() throws Exception {
        if (!tokens.connected()) throw new NeedsReconnect("Connect your Spotify account first");
        String token = ensureToken(false);
        try {
            return api.playback(token);
        } catch (SpotifyApi.Unauthorized u) {
            token = ensureToken(true); // refresh once
            try {
                return api.playback(token);
            } catch (SpotifyApi.Unauthorized again) {
                throw new NeedsReconnect("Spotify login expired: press Reconnect");
            }
        }
    }

    private synchronized String ensureToken(boolean force) throws Exception {
        if (!force && accessToken != null && System.nanoTime() < accessExpiresNanos) return accessToken;
        String cid = tokens.clientId() != null && !tokens.clientId().isBlank() ? tokens.clientId() : clientId;
        try {
            SpotifyAuth.Tokens t = SpotifyAuth.refresh(cid, tokens.refreshToken());
            accessToken = t.accessToken();
            accessExpiresNanos = t.expiresAtNanos();
            if (t.refreshToken() != null && !t.refreshToken().equals(tokens.refreshToken())) {
                tokens.save(t.refreshToken(), cid, t.scopes());
            }
            return accessToken;
        } catch (SpotifyAuth.AuthException e) {
            if (e.status == 400 || e.status == 401) throw new NeedsReconnect("Spotify login expired: press Reconnect");
            throw e;
        }
    }

    /** Stores fresh tokens after a login. */
    public synchronized void onLogin(SpotifyAuth.Tokens t, String client) {
        accountProblem = null;
        accessToken = t.accessToken();
        accessExpiresNanos = t.expiresAtNanos();
        tokens.save(t.refreshToken(), client, t.scopes());
    }

    public synchronized void forgetAccess() { accessToken = null; }

    /** Runs a control call (pause, next, seek) off-thread. */
    public CompletableFuture<Void> control(ControlCall call) {
        return CompletableFuture.runAsync(() -> {
            try {
                String tok = ensureToken(false);
                try { call.run(api, tok); }
                catch (SpotifyApi.Unauthorized u) { call.run(api, ensureToken(true)); }
                pollSoon();
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
    }

    public interface ControlCall { void run(SpotifyApi api, String token) throws Exception; }

    /**
     * Play / pause / next / previous / seek through whatever is followed right now: the Spotify app on
     * this PC (no login, free accounts too) or the account's Web API (needs Premium).
     */
    public CompletableFuture<Void> command(LocalMediaSession.Cmd cmd, long ms) {
        if (effective == SkyConfig.SpotifyMode.LOCAL) {
            return CompletableFuture.runAsync(() -> {
                try { local.control(cmd, ms); pollSoon(); }
                catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
            });
        }
        return control((api, tok) -> {
            switch (cmd) {
                case PLAY -> api.play(tok);
                case PAUSE -> api.pause(tok);
                case TOGGLE -> { NowPlaying n = latest; if (n != null && n.playing()) api.pause(tok); else api.play(tok); }
                case NEXT -> api.next(tok);
                case PREVIOUS -> api.previous(tok);
                case SEEK -> api.seek(tok, ms);
            }
        });
    }
}
