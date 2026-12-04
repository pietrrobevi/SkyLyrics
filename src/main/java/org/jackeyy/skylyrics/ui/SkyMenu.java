package org.jackeyy.skylyrics.ui;

import org.jackeyy.skylyrics.audio.AudioPlayer;
import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.config.Presets;
import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.layout.SkyScene;
import org.jackeyy.skylyrics.core.SafeMode;
import org.jackeyy.skylyrics.library.SongLibrary;
import org.jackeyy.skylyrics.net.JamendoClient;
import org.jackeyy.skylyrics.net.LrclibClient;
import org.jackeyy.skylyrics.player.PlayerController;
import org.jackeyy.skylyrics.player.Session;
import org.jackeyy.skylyrics.spotify.LocalMediaSession;
import org.jackeyy.skylyrics.spotify.NowPlaying;
import org.jackeyy.skylyrics.spotify.SpotifyAuth;
import org.jackeyy.skylyrics.ui.Widgets.*;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The Sky Lyrics menu: header + four tabs (Search, Player, Looks, Position). Free of Minecraft classes:
 * the screen only forwards input and supplies a {@link Painter}, so the whole menu can be driven by
 * simulated input in tests.
 */
public final class SkyMenu {
    public enum Tab { SEARCH("Search"), PLAYER("Player"), LOOKS("Looks"), POSITION("Position"); final String label; Tab(String l) { label = l; } }
    public enum Source { MY_SONGS("My songs"), FREE_MUSIC("Free music"), LYRICS_ONLY("Lyrics only"), SPOTIFY("Spotify"); final String label; Source(String l) { label = l; } }

    public static final int HEADER_H = 22, TABS_H = 16, PROBLEM_H = 12, BOTTOM_MARGIN = 44, MAX_W = 480;
    public static final double MAX_HEIGHT_SHARE = 0.55;

    private final PlayerController ctl;
    private final SongLibrary library;
    private final SkyConfig cfg;
    private final MenuHost host;
    private final java.util.function.Supplier<String> spotifyLogin;

    private Tab tab;
    private Source source = Source.MY_SONGS;
    private boolean peek;
    private int screenW, screenH;
    public int px, py, pw, ph;

    private Group root;
    private Group header;
    private final Group[] tabs = new Group[4];
    private Widget lookPreview;

    // state
    private String query = "";
    private volatile List<JamendoClient.Track> jamendoResults = List.of();
    private volatile List<LrclibClient.Record> lrclibResults = List.of();
    private volatile String searchStatus = "";
    private volatile String testSoundResult = "";
    private String toast = "";
    private long toastUntil;
    private int colorSlot = LookStyle.SUNG;
    private String saveName = "";
    private String hexEdit = null;
    private long dirtySince = -1;

    public SkyMenu(PlayerController ctl, SongLibrary library, SkyConfig cfg, MenuHost host, java.util.function.Supplier<String> spotifyLogin) {
        this.ctl = ctl;
        this.library = library;
        this.cfg = cfg;
        this.host = host;
        this.spotifyLogin = spotifyLogin;
        Tab t = Tab.SEARCH;
        for (Tab x : Tab.values()) if (x.name().equalsIgnoreCase(cfg.lastTab)) t = x;
        this.tab = t;
    }

    // ================================================================ geometry
    public void layout(int width, int height) {
        screenW = width;
        screenH = height;
        pw = Math.min(width - 16, MAX_W);
        int maxH = (int) (height * MAX_HEIGHT_SHARE);
        ph = Math.max(Math.min(110, height - 16), Math.min(maxH, 320));
        px = (width - pw) / 2;
        py = height - ph - BOTTOM_MARGIN;
        if (py < 6) py = 6;
        if (py + ph > height - 4) ph = height - 4 - py;
        build();
    }

    public Tab tab() { return tab; }
    public Source source() { return source; }
    public boolean peeking() { return peek; }
    public Group root() { return root; }
    public Group tabGroup(Tab t) { return tabs[t.ordinal()]; }
    public String toast() { return System.currentTimeMillis() < toastUntil ? toast : ""; }

    public void setTab(Tab t) { tab = t; cfg.lastTab = t.name().toLowerCase(); unfocusAll(); }
    public void setSource(Source s) { source = s; searchStatus = ""; }
    public void setPeek(boolean p) { peek = p; }

    private void say(String msg) { toast = msg; toastUntil = System.currentTimeMillis() + 4000; }
    private void changed() { if (dirtySince < 0) dirtySince = System.currentTimeMillis(); }

    // ================================================================ build
    private void build() {
        root = new Group(px, py, pw, ph);
        header = new Group(px, py, pw, HEADER_H);
        int bx = px + 4, by = py + 3, bs = 18;
        header.add(new Button(bx, by, bs, 16, "|◀", ctl::prevLine).enableIf(this::linesEnabled).tip(this::lineTip)); bx += bs + 2;
        header.add(new Button(bx, by, bs, 16, () -> ctl.playing() ? "❚❚" : "▶", ctl::togglePause).enableIf(() -> ctl.session() != null).tip("Play / pause")); bx += bs + 2;
        header.add(new Button(bx, by, bs, 16, "■", ctl::stop).enableIf(() -> ctl.session() != null).tip("Stop")); bx += bs + 2;
        header.add(new Button(bx, by, bs, 16, "▶|", ctl::nextLine).enableIf(this::linesEnabled).tip(this::lineTip)); bx += bs + 6;
        int rightW = 40 + 2 + 44 + 2 + 18;
        int titleW = px + pw - 6 - rightW - bx;
        final int titleX = bx;
        header.add(new Canvas(titleX, py + 2, titleW, 18, (p, x, y, w, h, mx, my, now) -> {
            Session s = ctl.session();
            String main = s == null ? "Sky Lyrics" : s.display();
            boolean spot = s != null && s.kind == Session.Kind.SPOTIFY;
            String sub = s == null ? ctl.status() : spot ? s.kind.label + "  • sound plays in Spotify"
                    : (s.kind.label + (s.noAudioReason != null ? "  • no sound" : ""));
            p.text(p.ellipsize(main, w), x, y + 1, Theme.TEXT);
            p.text(p.ellipsize(sub, w), x, y + 10, !spot && s != null && s.noAudioReason != null ? Theme.WARN : Theme.DIM);
        }));
        header.add(new Button(px + pw - 6 - 18 - 2 - 44 - 2 - 40, by, 40, 16, "↺ Reset", () -> say(host.resetLyrics()))
                .tip("Redraws the lyrics in the sky from scratch, in case they look stuck or glitched. Only the text is reset: your settings and song stay as they are."));
        header.add(new Button(px + pw - 6 - 18 - 2 - 44, by, 44, 16, "◉ Peek", () -> peek = true).tip("Hide the menu to see the sky. Click anywhere or press a key to bring it back."));
        header.add(new Button(px + pw - 6 - 18, by, 18, 16, "✕", host::close).tip("Close (Esc or " + host.openKeyName() + ")"));
        root.add(header);

        int tx = px + 4, ty = py + HEADER_H;
        int tw = (pw - 8) / 4;
        for (Tab t : Tab.values()) {
            final Tab tt = t;
            root.add(new Button(tx + t.ordinal() * tw, ty, tw - 2, TABS_H - 2, t.label, () -> setTab(tt)).highlight(() -> tab == tt));
        }
        int cx = px + 6, cy = py + HEADER_H + TABS_H + 4, cw = pw - 12, ch = ph - HEADER_H - TABS_H - 4 - PROBLEM_H - 2;
        tabs[0] = buildSearch(cx, cy, cw, ch);
        tabs[1] = buildPlayer(cx, cy, cw, ch);
        tabs[2] = buildLooks(cx, cy, cw, ch);
        tabs[3] = buildPosition(cx, cy, cw, ch);
        for (Tab t : Tab.values()) {
            Group g = tabs[t.ordinal()];
            g.visible = () -> tab == t;
            root.add(g);
        }
    }

    private boolean linesEnabled() {
        Session s = ctl.session();
        if (s == null || s.lyrics.isEmpty()) return false;
        return s.kind != Session.Kind.SPOTIFY || ctl.spotifyControlReason() == null;
    }

    private String lineTip() {
        Session s = ctl.session();
        if (s != null && s.kind == Session.Kind.SPOTIFY && ctl.spotifyControlReason() != null) return ctl.spotifyControlReason();
        return "Previous / next lyric line";
    }

    // ---------------------------------------------------------------- Search tab
    private Group buildSearch(int x, int y, int w, int h) {
        Group g = new Group(x, y, w, h);
        TextField search = g.add(new TextField(x, y, w - 66, "Search songs, artists, lyrics...", () -> query, v -> query = v));
        search.clipboard = host::clipboard;
        search.onEnter(this::runSearch);
        g.add(new Button(x + w - 62, y, 62, 16, "Search", this::runSearch).enableIf(() -> source != Source.SPOTIFY));
        int cy = y + 20;
        int chipW = (w - 6) / 4;
        for (Source s : Source.values()) {
            final Source ss = s;
            g.add(new Button(x + s.ordinal() * (chipW + 2), cy, chipW, 14, () -> chipLabel(ss), () -> setSource(ss)).highlight(() -> source == ss));
        }
        int ry = cy + 18;
        // My songs actions
        g.add(new Button(x, ry, 56, 14, "Rescan", () -> { library.rescan(); say(library.entries().size() + " songs found"); }).showIf(() -> source == Source.MY_SONGS));
        g.add(new Button(x + 58, ry, 74, 14, "Open folder", () -> host.openFolder(library.dir())).showIf(() -> source == Source.MY_SONGS)
                .tip("config/skylyrics/songs. You can also drag files onto this window."));
        g.add(new Label(x + 136, ry + 2, w - 136, () -> library.entries().size() + " songs • drop .ogg/.wav/.mp3/.lrc files here", Theme.FAINT).showIf(() -> source == Source.MY_SONGS));
        // Jamendo client id
        TextField jam = g.add(new TextField(x, ry, w - 92, "Your Jamendo client id (free)", () -> cfg.sources.jamendoClientId,
                v -> { cfg.sources.jamendoClientId = v.strip(); changed(); }));
        jam.clipboard = host::clipboard;
        jam.showIf(() -> source == Source.FREE_MUSIC);
        g.add(new Button(x + w - 88, ry, 88, 14, "Get a free id", () -> host.openUrl("https://devportal.jamendo.com/")).showIf(() -> source == Source.FREE_MUSIC));
        g.add(new Label(x, ry + 2, w, () -> "LRCLIB has lyrics but no sound: they run on a silent timer.", Theme.FAINT).showIf(() -> source == Source.LYRICS_ONLY));

        int ly = ry + 18;
        int lh = Math.max(20, y + h - ly);
        ListView<SongLibrary.Entry> mine = g.add(new ListView<>(x, ly, w, lh, 20,
                () -> SongLibrary.filter(library.entries(), query), new SongRows()));
        mine.empty(() -> "No songs yet.\nPut .ogg, .wav or .mp3 files (\"Artist - Title.ogg\") and their .lrc\nfiles in config/skylyrics/songs, or drag them onto this window.");
        mine.showIf(() -> source == Source.MY_SONGS);
        ListView<JamendoClient.Track> jl = g.add(new ListView<>(x, ly, w, lh, 20, () -> jamendoResults, new JamendoRows()));
        jl.empty(() -> searchStatus.isEmpty() ? (cfg.sources.jamendoClientId.isBlank()
                ? "Free Creative Commons music from Jamendo.\nEnter your own free client id above, then search." : "Search for an artist, a song or a mood.") : searchStatus);
        jl.showIf(() -> source == Source.FREE_MUSIC);
        ListView<LrclibClient.Record> ll = g.add(new ListView<>(x, ly, w, lh, 20, () -> lrclibResults, new LrclibRows()));
        ll.empty(() -> searchStatus.isEmpty() ? "Search LRCLIB for synced lyrics (no audio)." : searchStatus);
        ll.showIf(() -> source == Source.LYRICS_ONLY);

        buildSpotify(g, x, ry, w, y + h - ry);
        return g;
    }

    private String chipLabel(Source s) {
        if (s == Source.SPOTIFY) return "Spotify" + (cfg.sources.followSpotify ? " ●" : "");
        return s.label;
    }

    private void runSearch() {
        String q = query.strip();
        switch (source) {
            case MY_SONGS -> { } // filter is live
            case FREE_MUSIC -> {
                JamendoClient jc = new JamendoClient(cfg.sources.jamendoClientId);
                if (!jc.configured()) { searchStatus = "Enter your Jamendo client id first (free at devportal.jamendo.com)."; return; }
                searchStatus = "Searching Jamendo...";
                jamendoResults = List.of();
                ctl.worker().submit(() -> SafeMode.run(SafeMode.Part.NETWORK, () -> {
                    try {
                        List<JamendoClient.Track> r = jc.search(q);
                        jamendoResults = r;
                        searchStatus = r.isEmpty() ? "Nothing found on Jamendo." : "";
                    } catch (Exception e) { searchStatus = "Jamendo: " + SafeMode.shortMessage(e); }
                }));
            }
            case LYRICS_ONLY -> {
                if (q.isEmpty()) { searchStatus = "Type a song or artist first."; return; }
                searchStatus = "Searching LRCLIB...";
                lrclibResults = List.of();
                ctl.worker().submit(() -> SafeMode.run(SafeMode.Part.NETWORK, () -> {
                    try {
                        List<LrclibClient.Record> r = new LrclibClient().search(q);
                        r.removeIf(rec -> !rec.hasAny());
                        lrclibResults = r;
                        searchStatus = r.isEmpty() ? "No lyrics found on LRCLIB." : "";
                    } catch (Exception e) { searchStatus = "LRCLIB: " + SafeMode.shortMessage(e); }
                }));
            }
            case SPOTIFY -> { }
        }
    }

    static boolean inPlayButton(int x, int w, double mx) { return mx >= x + w - 44; }

    static void playButton(Painter p, int x, int y, int w, int h, boolean enabled, int mx, int my) {
        int bx = x + w - 42;
        boolean hov = enabled && mx >= bx && mx < x + w && my >= y && my < y + h;
        p.fill(bx, y + 2, x + w - 2, y + h - 2, !enabled ? Theme.BUTTON_DISABLED : hov ? Theme.ACCENT : Theme.ACCENT_DARK);
        p.centered("▶ Play", bx + 20, y + (h - 8) / 2, enabled ? 0xFFFFFFFF : Theme.FAINT);
    }

    private final class SongRows implements RowRenderer<SongLibrary.Entry> {
        @Override public void render(Painter p, SongLibrary.Entry e, int x, int y, int w, int h, boolean hover, int mx, int my) {
            int tx = x + 4;
            int badgeW = 0;
            String badge = null;
            int badgeColor = 0;
            if (!e.playable()) { badge = "." + e.format(); badgeColor = Theme.BAD; }
            else if (e.noAudio()) { badge = "No audio"; badgeColor = Theme.WARN; }
            else if (!e.hasLyrics()) { badge = "no lyrics file"; badgeColor = Theme.FAINT; }
            if (badge != null) badgeW = p.textWidth(badge) + 8;
            String name = p.ellipsize(e.display(), w - 52 - badgeW - 8);
            p.text(name, tx, y + 6, e.playable() ? Theme.TEXT : Theme.DIM);
            if (badge != null) {
                int bx = x + w - 48 - badgeW;
                p.fill(bx, y + 4, bx + badgeW - 2, y + h - 4, (badgeColor & 0x00FFFFFF) | 0x40000000);
                p.text(badge, bx + 3, y + 6, badgeColor);
            }
            playButton(p, x, y, w, h, e.playable(), mx, my);
        }
        @Override public boolean click(SongLibrary.Entry e, int x, int y, int w, int h, double mx, double my, int b) {
            if (!e.playable()) { say(e.note()); return true; }
            if (inPlayButton(x, w, mx) || b == 0) { ctl.playFile(e); say("Playing " + e.display()); setTab(Tab.PLAYER); }
            return true;
        }
    }

    private final class JamendoRows implements RowRenderer<JamendoClient.Track> {
        @Override public void render(Painter p, JamendoClient.Track t, int x, int y, int w, int h, boolean hover, int mx, int my) {
            String lic = t.licenseLabel();
            int lw = p.textWidth(lic) + 6;
            p.text(p.ellipsize(t.display(), w - 52 - lw - 6), x + 4, y + 6, Theme.TEXT);
            p.text(lic, x + w - 46 - lw, y + 6, Theme.GOOD);
            playButton(p, x, y, w, h, true, mx, my);
        }
        @Override public boolean click(JamendoClient.Track t, int x, int y, int w, int h, double mx, double my, int b) {
            ctl.playJamendo(t); setTab(Tab.PLAYER); return true;
        }
    }

    private final class LrclibRows implements RowRenderer<LrclibClient.Record> {
        @Override public void render(Painter p, LrclibClient.Record r, int x, int y, int w, int h, boolean hover, int mx, int my) {
            String tag = r.synced() ? "synced" : "plain";
            int lw = p.textWidth(tag) + 6;
            p.text(p.ellipsize(r.label(), w - 52 - lw - 6), x + 4, y + 6, Theme.TEXT);
            p.text(tag, x + w - 46 - lw, y + 6, r.synced() ? Theme.GOOD : Theme.WARN);
            playButton(p, x, y, w, h, true, mx, my);
        }
        @Override public boolean click(LrclibClient.Record r, int x, int y, int w, int h, double mx, double my, int b) {
            ctl.playLrclib(r); setTab(Tab.PLAYER); return true;
        }
    }

    // ---------------------------------------------------------------- Spotify panel (inside Search)
    // ---------------------------------------------------------------- Spotify panel
    static final String DASHBOARD_CREATE = "https://developer.spotify.com/dashboard/create";
    static final java.util.regex.Pattern CLIENT_ID = java.util.regex.Pattern.compile("^[0-9a-fA-F]{32}$");
    private boolean showAccount;
    private boolean wizardStarted;
    private String lastClipSeen = "";
    private long nextClipCheck;

    public static boolean looksLikeClientId(String s) { return s != null && CLIENT_ID.matcher(s.strip()).matches(); }

    private boolean following() { return cfg.sources.followSpotify; }
    private boolean accountConnected() { return ctl.spotifyTokens().connected(); }

    private void buildSpotify(Group parent, int x, int y, int w, int h) {
        Group g = new Group(x, y, w, Math.max(40, h));
        g.scrollable = true;
        g.visible = () -> source == Source.SPOTIFY;
        int yy = y;

        // status card: what Spotify is doing right now. Not following: the big button sits beside it, so it is
        // visible even at a small GUI size.
        final int btnW = Math.min(150, w / 2);
        g.add(new Canvas(x, yy, w, 30, (p, cx, cy, cw, ch, mx, my, now) -> {
            int cardW = following() ? cw : cw - btnW - 4;
            p.fill(cx, cy, cx + cardW, cy + ch, 0x40000000);
            p.fill(cx, cy, cx + 3, cy + ch, 0xFF1DB954);
            String[] l = spotifyCard();
            p.text(p.ellipsize(l[0], cardW - 12), cx + 8, cy + 4, 0xFF1DB954);
            p.text(p.ellipsize(l[1], cardW - 12), cx + 8, cy + 16, Theme.TEXT);
        }));
        // the one button most people need: no login, no setup
        g.add(new Button(x + w - btnW, yy, btnW, 30, "♪  Show Spotify lyrics", this::startFollowing).color(0xFF1DB954)
                .showIf(() -> !following())
                .tip("Shows the lyrics of whatever Spotify plays. No login: it reads the Spotify app on this computer "
                        + "(free or Premium). Sky Lyrics remembers this, so next time it just works."));
        yy += 34;
        g.add(new Button(x, yy, w / 2 - 2, 18, "Stop showing Spotify lyrics", () -> { ctl.setFollowSpotify(false); say("Stopped following Spotify"); })
                .showIf(this::following)
                .tip("Play, pause and skip at the top control Spotify. Pick other lyrics in the Player tab."));
        g.add(new Cycle<>(x + w / 2 + 2, yy + 1, w / 2 - 2, "Use", SkyConfig.SpotifyMode.values(), () -> cfg.sources.spotifyMode,
                m -> { cfg.sources.spotifyMode = m; changed(); if (following()) ctl.setFollowSpotify(true); }, m -> m.label)
                .showIf(this::following)
                .tip("Automatic: your Spotify account if you connected one, otherwise the Spotify app on this PC."));
        g.add(new Label(x, yy + 4, w, () -> "Works with Spotify Free and Premium: just play music in the Spotify app on this computer.", Theme.FAINT)
                .showIf(() -> !following()));
        yy += 22;

        // phone / console / web player: optional account login, as a guided 3-step wizard
        g.add(new Button(x, yy, w, 14, () -> (showAccount ? "▾ " : "▸ ") + "Listening on your phone, a console or the web player?",
                () -> showAccount = !showAccount).tip("Only needed when the music doesn't play in the Spotify app on this computer."));
        yy += 18;
        int wy = yy;
        // connected state
        g.add(new Label(x, wy, w, () -> "✓ Spotify account connected" + (ctl.spotify().accountProblem() != null
                ? ": " + ctl.spotify().accountProblem() + " (using the app on this PC meanwhile)" : ". Lyrics follow any device you play on."),
                () -> ctl.spotify().accountProblem() != null ? Theme.WARN : Theme.GOOD).showIf(() -> showAccount && accountConnected()));
        g.add(new Button(x, wy + 14, 96, 14, "Log in again", this::login).showIf(() -> showAccount && accountConnected()));
        g.add(new Button(x + 100, wy + 14, 96, 14, "Disconnect", () -> {
            ctl.spotify().forgetAccess();
            ctl.spotifyTokens().clear();
            if (following()) ctl.setFollowSpotify(true);
            say("Disconnected: the Spotify token was deleted");
        }).showIf(() -> showAccount && accountConnected()));
        // wizard
        g.add(new Paragraph(x, wy, w, 20, () -> "One-time setup, about 2 minutes. Spotify requires that the account making the app has Premium.",
                Theme.DIM).showIf(() -> showAccount && !accountConnected()));
        int sy = wy + 22;
        g.add(new Button(x, sy, w, 16, () -> "1   Open Spotify's \"Create app\" page" + (wizardStarted ? "  ✓" : ""), this::wizardStep1)
                .showIf(() -> showAccount && !accountConnected())
                .tip("Opens " + DASHBOARD_CREATE + " and copies the redirect address for you."));
        g.add(new Paragraph(x + 4, sy + 18, w - 4, 40, () -> "There: any App name and description, paste into Redirect URIs (already copied: "
                + SpotifyAuth.redirectUri(cfg.sources.spotifyPort) + ", press Add), tick Web API, accept the terms, Save.",
                Theme.DIM).showIf(() -> showAccount && !accountConnected()));
        g.add(new Button(x + w - 90, sy + 58, 90, 12, "Copy it again", this::copyRedirect).showIf(() -> showAccount && !accountConnected()));
        int s2 = sy + 74;
        g.add(new Label(x, s2, w, () -> "2   Copy the Client ID shown on your new app's page: Sky Lyrics picks it up by itself.", Theme.TEXT)
                .showIf(() -> showAccount && !accountConnected()));
        TextField cid = g.add(new TextField(x + 4, s2 + 12, w - 4, "...or paste the Client ID here",
                () -> cfg.sources.spotifyClientId, v -> { cfg.sources.spotifyClientId = v.strip(); changed(); }));
        cid.clipboard = host::clipboard;
        cid.showIf(() -> showAccount && !accountConnected());
        int s3 = s2 + 32;
        g.add(new Button(x, s3, w, 16, "3   Log in with Spotify", this::login)
                .enableIf(() -> looksLikeClientId(cfg.sources.spotifyClientId))
                .showIf(() -> showAccount && !accountConnected())
                .tip(() -> looksLikeClientId(cfg.sources.spotifyClientId) ? "Opens your browser. Log in and press Agree, then come back here."
                        : "Do step 2 first: the Client ID is 32 letters and numbers."));
        g.add(new Paragraph(x, s3 + 18, w, 30, () -> "Only you and up to 5 people you add under User Management on the app page can log in. "
                + "Sky Lyrics only reads what is playing; the sound stays in Spotify.", Theme.FAINT).showIf(() -> showAccount && !accountConnected()));
        g.contentH = s3 + 52 - y;
        parent.add(g);
    }

    /** Big button: start following. Works without any login. */
    private void startFollowing() {
        String unsupported = org.jackeyy.skylyrics.spotify.LocalMediaSession.unsupportedReason();
        if (unsupported != null && !accountConnected()) { say(unsupported + ": connect a Spotify account below"); showAccount = true; return; }
        ctl.setFollowSpotify(true);
        say(accountConnected() ? "Following your Spotify account" : "Following the Spotify app on this PC");
    }

    private void copyRedirect() {
        host.setClipboard(SpotifyAuth.redirectUri(cfg.sources.spotifyPort));
        lastClipSeen = SpotifyAuth.redirectUri(cfg.sources.spotifyPort);
        say("Copied " + SpotifyAuth.redirectUri(cfg.sources.spotifyPort));
    }

    private void wizardStep1() {
        copyRedirect();
        wizardStarted = true;
        host.openUrl(DASHBOARD_CREATE);
        say("Redirect URI copied: paste it into \"Redirect URIs\" on the Spotify page");
    }

    private void login() {
        if (!looksLikeClientId(cfg.sources.spotifyClientId)) { say("Copy the Client ID from your Spotify app page first"); return; }
        host.saveConfig();
        say(spotifyLogin.get());
    }

    /** While the wizard is open: notice a Client ID copied in the browser and log in right away. */
    private void watchClipboard(long nowMs) {
        if (source != Source.SPOTIFY || !showAccount || accountConnected() || nowMs < nextClipCheck) return;
        nextClipCheck = nowMs + 700;
        String clip;
        try { clip = host.clipboard(); } catch (Exception e) { return; }
        if (clip == null) return;
        clip = clip.strip();
        if (clip.equals(lastClipSeen)) return;
        lastClipSeen = clip;
        if (!looksLikeClientId(clip) || clip.equalsIgnoreCase(cfg.sources.spotifyClientId)) return;
        cfg.sources.spotifyClientId = clip;
        host.saveConfig();
        say("Client ID found in your clipboard. " + spotifyLogin.get());
    }

    /** Two lines for the status card. */
    private String[] spotifyCard() {
        NowPlaying np = ctl.lastSpotify();
        boolean viaApp = ctl.spotify().effectiveMode() == SkyConfig.SpotifyMode.LOCAL;
        String via = viaApp ? "Spotify app on this PC" : "your Spotify account";
        if (!following()) {
            boolean open = org.jackeyy.skylyrics.spotify.LocalMediaSession.spotifyRunningCached();
            if (accountConnected()) return new String[]{"Spotify account connected", "Press the button to show the lyrics"};
            return open ? new String[]{"Spotify is open on this PC", "Press the green button, that's all"}
                    : new String[]{"Spotify", "Open the Spotify app on this PC and play a song"};
        }
        if (np == null) return new String[]{"Following " + via, "Waiting for Spotify..."};
        if (np.hasTrack()) {
            Session s = ctl.session();
            String lyr = s != null && s.kind == Session.Kind.SPOTIFY ? "  •  lyrics: " + s.lyricsSource : "";
            return new String[]{(np.playing() ? "♪ Playing " : "Paused ") + SeekBar.time(np.positionMs()) + " / " + SeekBar.time(np.durationMs())
                    + "  •  " + (viaApp ? "app on this PC" : "account") + lyr,
                    np.artist() + " - " + np.title()};
        }
        return new String[]{"Following " + via, np.message()};
    }

    // ---------------------------------------------------------------- Player tab
    private Group buildPlayer(int x, int y, int w, int h) {
        Group g = new Group(x, y, w, h);
        g.scrollable = true;
        int yy = y;
        g.add(new Label(x, yy, w, () -> { Session s = ctl.session(); return s == null ? "Nothing playing. Pick a song in Search." : s.display(); }, Theme.TEXT));
        yy += 11;
        g.add(new Label(x, yy, w, () -> {
            Session s = ctl.session();
            if (s == null) return ctl.status();
            String lic = s.license.isEmpty() ? "" : "  • Licence: " + s.license;
            return s.kind.label + lic + (s.status.isEmpty() ? "" : "  • " + s.status);
        }, Theme.DIM));
        yy += 11;
        g.add(new Label(x, yy, w, () -> { Session s = ctl.session(); return s == null ? "" : "Lyrics: " + s.lyricsSource; }, () -> {
            Session s = ctl.session();
            return s != null && s.lyrics.approximate() && !s.lyrics.isEmpty() ? Theme.WARN : Theme.DIM;
        }));
        yy += 11;
        g.add(new Label(x, yy, w, () -> { Session s = ctl.session(); return s == null || s.noAudioReason == null ? "" : "No sound: " + s.noAudioReason; }, Theme.WARN)
                .tip(() -> { Session s = ctl.session(); return s == null ? null : s.noAudioReason; }));
        yy += 12;
        g.add(new SeekBar(x, yy, w, ctl::masterMs, ctl::durationMs, ctl::seekTo).enableIf(() -> {
            Session s = ctl.session();
            return s != null && (s.kind != Session.Kind.SPOTIFY || ctl.spotifyControlReason() == null);
        }));
        yy += 20;
        int bw = (w - 10) / 6;
        String[] labels = {"|◀ line", "-5 s", "", "+5 s", "line ▶|", "■ Stop"};
        Runnable[] acts = {ctl::prevLine, () -> ctl.seekBy(-5000), ctl::togglePause, () -> ctl.seekBy(5000), ctl::nextLine, ctl::stop};
        for (int i = 0; i < 6; i++) {
            final int k = i;
            Button b = i == 2 ? new Button(x + i * (bw + 2), yy, bw, 16, () -> ctl.playing() ? "❚❚ Pause" : "▶ Play", acts[i])
                    : new Button(x + i * (bw + 2), yy, bw, 16, labels[i], acts[i]);
            b.enableIf(() -> {
                Session s = ctl.session();
                if (s == null) return false;
                if (k == 5 || k == 2) return true;
                if (s.kind == Session.Kind.SPOTIFY) return ctl.spotifyControlReason() == null && (k != 0 && k != 4 || !s.lyrics.isEmpty());
                return k != 0 && k != 4 || !s.lyrics.isEmpty();
            });
            b.tip(() -> {
                Session s = ctl.session();
                if (s != null && s.kind == Session.Kind.SPOTIFY && ctl.spotifyControlReason() != null && k != 5) return ctl.spotifyControlReason();
                return null;
            });
            g.add(b);
        }
        yy += 20;
        g.add(new Slider(x, yy, w - 110, "Volume", 0, 100, 1, () -> cfg.player.volume, v -> { cfg.player.volume = v; changed(); }, v -> v + "%"));
        g.add(new Button(x + w - 104, yy + 4, 104, 16, "♫ Test sound", () -> {
            testSoundResult = "Playing test chime...";
            AudioPlayer.testChime(ctl.currentGain(), r -> testSoundResult = r == null ? "Test chime played. If you heard nothing, check your system output device." : r);
        }));
        yy += 22;
        g.add(new Label(x, yy, w, () -> testSoundResult, () -> testSoundResult.startsWith("Test chime") || testSoundResult.startsWith("Playing") ? Theme.GOOD : Theme.WARN));
        yy += 11;
        g.add(new Toggle(x, yy, w, "Follow Minecraft's volume (Master x Music)", () -> cfg.player.followGameVolume, v -> { cfg.player.followGameVolume = v; changed(); })
                .tip("Off by default: with Minecraft's Music slider at 0 your songs would be silent."));
        yy += 16;
        g.add(new Label(x, yy + 3, w - 150, () -> {
            long o = ctl.offsetMs();
            return "Timing offset: " + (o > 0 ? "+" : "") + o + " ms" + (o > 0 ? " (lyrics later)" : o < 0 ? " (lyrics earlier)" : "");
        }, Theme.TEXT).tip("Remembered for this song"));
        g.add(new Button(x + w - 146, yy, 46, 14, "-50 ms", () -> ctl.nudgeOffset(-50)).enableIf(() -> ctl.session() != null).tip("Lyrics earlier"));
        g.add(new Button(x + w - 98, yy, 46, 14, "+50 ms", () -> ctl.nudgeOffset(50)).enableIf(() -> ctl.session() != null).tip("Lyrics later"));
        g.add(new Button(x + w - 50, yy, 50, 14, "Reset", ctl::resetOffset).enableIf(() -> ctl.session() != null));
        yy += 18;
        int half = w / 2 - 3;
        g.add(new Cycle<>(x, yy, half, "Repeat", SkyConfig.Repeat.values(), () -> cfg.player.repeat, v -> { cfg.player.repeat = v; changed(); }, v -> v.label));
        g.add(new Toggle(x + half + 6, yy + 1, half, "Pause with the game", () -> cfg.player.pauseWithGame, v -> { cfg.player.pauseWithGame = v; changed(); }));
        yy += 18;
        g.add(new Toggle(x, yy, half, "\"Now playing\" message", () -> cfg.player.nowPlayingMessage, v -> { cfg.player.nowPlayingMessage = v; changed(); }));
        g.add(new Toggle(x + half + 6, yy, half, "Hide lyrics (music keeps going)", () -> cfg.player.hideLyrics, v -> { cfg.player.hideLyrics = v; changed(); }));
        yy += 16;
        g.add(new Toggle(x, yy, w, "Look up missing lyrics on LRCLIB when I press Play", () -> cfg.player.autoFindLyrics, v -> { cfg.player.autoFindLyrics = v; changed(); }));
        yy += 18;
        g.add(new Button(x, yy, half, 16, "Find lyrics online", ctl::findLyricsOnline).enableIf(() -> ctl.session() != null && ctl.session().kind != Session.Kind.DEMO));
        g.add(new Button(x + half + 6, yy, half, 16, "Remove song", () -> {
            Session s = ctl.session();
            if (s == null || s.kind != Session.Kind.FILE) return;
            for (SongLibrary.Entry e : library.entries()) if (e.key().equals(s.key)) {
                say(ctl.removeSong(e, library.dir().resolveSibling("removed")));
                return;
            }
        }).enableIf(() -> ctl.session() != null && ctl.session().kind == Session.Kind.FILE).color(Theme.BAD)
                .tip("Moves the song and its lyrics to config/skylyrics/removed"));
        yy += 20;
        g.add(new Label(x, yy, w, () -> {
            Session s = ctl.session();
            int n = s == null ? 0 : s.lyricsChoices.size();
            return n == 0 ? "Other LRCLIB versions: none loaded (press Find lyrics online)" : "Wrong timing? Pick another LRCLIB version (" + n + "):";
        }, Theme.DIM));
        yy += 11;
        g.add(new ListView<LrclibClient.Record>(x, yy, w, 62, 16, () -> { Session s = ctl.session(); return s == null ? List.of() : s.lyricsChoices; },
                new RowRenderer<>() {
                    @Override public void render(Painter p, LrclibClient.Record r, int rx, int ry, int rw, int rh, boolean hov, int mx, int my) {
                        Session s = ctl.session();
                        boolean cur = s != null && s.chosenLrclibId == r.id();
                        p.text(p.ellipsize((cur ? "✔ " : "   ") + r.label(), rw - 6), rx + 3, ry + 4, cur ? Theme.GOOD : Theme.TEXT);
                    }
                    @Override public boolean click(LrclibClient.Record r, int rx, int ry, int rw, int rh, double mx, double my, int b) {
                        ctl.chooseLyrics(r); say("Using " + r.label() + " (remembered for this song)"); return true;
                    }
                }).empty(() -> "Versions within 3 s of the song length appear here."));
        yy += 66;
        g.add(new Slider(x, yy, half, "Lead-in", 0, 600, 10, () -> cfg.player.leadInMs, v -> { cfg.player.leadInMs = v; changed(); }, v -> v + " ms")
                .tip("Lines appear this much before they are sung"));
        g.add(new Slider(x + half + 6, yy, half, "Audio latency fix", -300, 300, 5, () -> cfg.player.extraLatencyMs, v -> { cfg.player.extraLatencyMs = v; changed(); }, v -> v + " ms")
                .tip("For Bluetooth headphones etc.: a positive value makes all songs' lyrics later"));
        yy += 22;
        g.add(new Toggle(x, yy, w, "Sync debug", () -> cfg.player.syncDebug, v -> { cfg.player.syncDebug = v; changed(); })
                .tip("Shows audio position, lyric clock and drift in ms (also as an overlay in game)"));
        yy += 16;
        g.add(new Canvas(x, yy, w, 34, (p, cx, cy, cw, chh, mx, my, now) -> {
            if (!cfg.player.syncDebug) return;
            PlayerController.Debug d = ctl.debug();
            p.text("Source: " + d.source() + "   master " + d.masterMs() + " ms   lyric clock " + d.lyricMs() + " ms", cx, cy, Theme.DIM);
            p.text(String.format("Drift %.1f ms   rate %.4f   re-syncs %d", d.driftMs(), d.rate(), d.snaps()), cx, cy + 10, Theme.DIM);
            p.text(p.ellipsize(d.extra() + lyricStatus(), cw), cx, cy + 20, Theme.DIM);
        }).showIf(() -> cfg.player.syncDebug));
        g.contentH = yy + 38 - y;
        return g;
    }

    private String lyricStatus() {
        Session s = ctl.session();
        if (s == null) return "";
        int i = s.lyrics.indexAt(ctl.lyricMs());
        return "   line " + (i + 1) + "/" + s.lyrics.size() + (s.hidden ? " (hidden)" : "");
    }

    // ---------------------------------------------------------------- Looks tab
    private Group buildLooks(int x, int y, int w, int h) {
        Group outer = new Group(x, y, w, h);
        int prevH = 46;
        lookPreview = outer.add(new Canvas(x, y, w, prevH, this::drawPreview));
        Group g = new Group(x, y + prevH + 2, w, h - prevH - 2);
        g.scrollable = true;
        outer.add(g);
        LookStyle L = cfg.look;
        int yy = y + prevH + 4;
        g.add(new Label(x, yy, w, () -> "Presets  (current: " + cfg.look.name + ")", Theme.DIM));
        yy += 11;
        List<LookStyle> presets = Presets.all();
        int cols = w >= 380 ? 5 : 4;
        int pbw = (w - (cols - 1) * 2) / cols;
        for (int i = 0; i < presets.size(); i++) {
            LookStyle ps = presets.get(i);
            int cx = x + (i % cols) * (pbw + 2), cy = yy + (i / cols) * 16;
            g.add(new Button(cx, cy, pbw, 14, ps.name, () -> applyLook(ps.copy())).highlight(() -> cfg.look.name.equals(ps.name)));
        }
        yy += ((presets.size() + cols - 1) / cols) * 16 + 4;
        int half = w / 2 - 3;
        g.add(new Cycle<>(x, yy, half, "Font", LookStyle.FontChoice.values(), () -> cfg.look.font, v -> { cfg.look.font = v; edited(); }, v -> v.label));
        int sx = x + half + 6;
        int sw = (half - 6) / 4;
        String[] st = {"B", "I", "U", "S"};
        String[] tips = {"Bold (Poppins Bold is never emboldened twice)", "Italic", "Underline", "Strikethrough"};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            g.add(new Button(sx + i * (sw + 2), yy, sw, 16, st[i], () -> { toggleStyle(k); edited(); }).highlight(() -> styleOn(k)).tip(tips[i]));
        }
        yy += 20;
        g.add(new Cycle<>(x, yy, half, "Case", LookStyle.CaseMode.values(), () -> cfg.look.caseMode, v -> { cfg.look.caseMode = v; edited(); }, v -> v.label));
        g.add(new Toggle(sx, yy + 1, half, "Wide letters", () -> cfg.look.wide, v -> { cfg.look.wide = v; edited(); }));
        yy += 20;
        g.add(new Cycle<>(x, yy, half, "Colours", LookStyle.ColorMode.values(), () -> cfg.look.colorMode, v -> { cfg.look.colorMode = v; edited(); }, v -> v.label));
        g.add(new Toggle(sx, yy + 1, half, "Karaoke sweep", () -> cfg.look.karaoke, v -> { cfg.look.karaoke = v; edited(); }));
        yy += 20;
        for (int i = 0; i < 7; i++) {
            final int k = i;
            g.add(new Swatch(x + i * 22, yy, 16, LookStyle.SLOT_NAMES[i], () -> cfg.look.colors[k], () -> colorSlot == k, () -> { colorSlot = k; hexEdit = null; }));
        }
        g.add(new Label(x + 7 * 22 + 4, yy + 3, w - 7 * 22 - 100, () -> LookStyle.SLOT_NAMES[colorSlot], Theme.TEXT));
        TextField hex = g.add(new TextField(x + w - 80, yy, 80, "hex", () -> hexEdit != null ? hexEdit : "#" + LookStyle.hex(cfg.look.colors[colorSlot]),
                v -> {
                    hexEdit = v;
                    int c = LookStyle.parseHex(v, -1);
                    if (c >= 0) { cfg.look.colors[colorSlot] = c; edited(); }
                }).maxLen(7));
        hex.clipboard = host::clipboard;
        hex.onEnter(() -> { hexEdit = null; hex.unfocus(); });
        yy += 20;
        String[] rgb = {"Red", "Green", "Blue"};
        int tw3 = (w - 8) / 3;
        for (int i = 0; i < 3; i++) {
            final int shift = 16 - 8 * i;
            g.add(new Slider(x + i * (tw3 + 4), yy, tw3, rgb[i], 0, 255, 1, () -> (cfg.look.colors[colorSlot] >> shift) & 255,
                    v -> { int c = cfg.look.colors[colorSlot]; c = (c & ~(255 << shift)) | (v << shift); cfg.look.colors[colorSlot] = c; hexEdit = null; edited(); }, null));
        }
        yy += 24;
        g.add(new Cycle<>(x, yy, half, "Outline", LookStyle.Outline.values(), () -> cfg.look.outline, v -> { cfg.look.outline = v; edited(); }, v -> v.label)
                .tip("Outline colour = the Outline swatch"));
        g.add(new Toggle(sx, yy + 1, half, "Shadow", () -> cfg.look.shadow, v -> { cfg.look.shadow = v; edited(); }));
        yy += 20;
        g.add(new Toggle(x, yy + 3, half, "Glow", () -> cfg.look.glow, v -> { cfg.look.glow = v; edited(); }));
        g.add(new Slider(sx, yy, half, "Glow strength", 0, 100, 5, () -> cfg.look.glowStrength, v -> { cfg.look.glowStrength = v; edited(); }, v -> v + "%")
                .enableIf(() -> cfg.look.glow));
        yy += 24;
        g.add(new Toggle(x, yy, half, "Soft halo", () -> cfg.look.softHalo, v -> { cfg.look.softHalo = v; edited(); })
                .tip("A soft dark glow around the letters (Outline colour), so lyrics read well on bright sky and water"));
        g.add(new Toggle(sx, yy, half, "Word pop", () -> cfg.look.wordPop, v -> { cfg.look.wordPop = v; edited(); })
                .tip("The word being sung lifts and grows a little"));
        yy += 18;
        g.add(new Toggle(x, yy, half, "Blur in", () -> cfg.look.blurIn, v -> { cfg.look.blurIn = v; edited(); })
                .tip("Lines come into focus as they appear and soften as they leave"));
        yy += 20;
        g.add(new Cycle<>(x, yy, half, "Movement", LookStyle.Movement.values(), () -> cfg.look.movement, v -> { cfg.look.movement = v; edited(); }, v -> v.label));
        g.add(new Slider(sx, yy - 2, half, "Speed", 50, 200, 10, () -> cfg.look.movementSpeed, v -> { cfg.look.movementSpeed = v; edited(); }, v -> v + "%"));
        yy += 22;
        g.add(new Toggle(x, yy, half, "Music pulse", () -> cfg.look.musicPulse, v -> { cfg.look.musicPulse = v; edited(); }).tip("Current line breathes with the music (own songs only)"));
        g.add(new Toggle(sx, yy, half, "Gentle floating", () -> cfg.look.floating, v -> { cfg.look.floating = v; edited(); }));
        yy += 18;
        g.add(new Cycle<>(x, yy, half, "Backdrop", LookStyle.Backdrop.values(), () -> cfg.look.backdrop, v -> { cfg.look.backdrop = v; edited(); }, v -> v.label));
        g.add(new Cycle<>(sx, yy, half, "Particles", LookStyle.Particles.values(), () -> cfg.look.particles, v -> { cfg.look.particles = v; edited(); }, v -> v.label));
        yy += 20;
        int t3 = (w - 8) / 3;
        g.add(new Slider(x, yy, t3, "Earlier lines", 0, 4, 1, () -> cfg.look.linesBefore, v -> { cfg.look.linesBefore = v; edited(); }, null));
        g.add(new Slider(x + t3 + 4, yy, t3, "Coming lines", 0, 4, 1, () -> cfg.look.linesAfter, v -> { cfg.look.linesAfter = v; edited(); }, null));
        g.add(new Slider(x + 2 * (t3 + 4), yy, t3, "Their brightness", 10, 100, 5, () -> cfg.look.sideBrightness, v -> { cfg.look.sideBrightness = v; edited(); }, v -> v + "%"));
        yy += 26;
        TextField name = g.add(new TextField(x, yy, w - 170, "Name for your look", () -> saveName, v -> saveName = v).maxLen(24));
        name.clipboard = host::clipboard;
        g.add(new Button(x + w - 166, yy, 70, 16, "Save look", this::saveLook).tip("Up to " + SkyConfig.MAX_SAVED_LOOKS + " own looks"));
        g.add(new Button(x + w - 92, yy, 92, 16, "Try it in the sky", () -> { ctl.playDemo(); peek = true; say("Silent demo running"); })
                .enableIf(host::inWorld).tip("Runs a silent demo so you can see the look in the sky"));
        yy += 20;
        g.add(new ListView<LookStyle>(x, yy, w, 52, 16, () -> cfg.savedLooks, new RowRenderer<>() {
            @Override public void render(Painter p, LookStyle s, int rx, int ry, int rw, int rh, boolean hov, int mx, int my) {
                p.text(p.ellipsize(s.name, rw - 110), rx + 4, ry + 4, Theme.TEXT);
                p.fill(rx + rw - 100, ry + 1, rx + rw - 52, ry + rh - 1, Theme.BUTTON);
                p.centered("Apply", rx + rw - 76, ry + 4, Theme.TEXT);
                p.fill(rx + rw - 48, ry + 1, rx + rw, ry + rh - 1, Theme.BUTTON);
                p.centered("Delete", rx + rw - 24, ry + 4, Theme.BAD);
            }
            @Override public boolean click(LookStyle s, int rx, int ry, int rw, int rh, double mx, double my, int b) {
                if (mx >= rx + rw - 48) { cfg.savedLooks.remove(s); changed(); say("Deleted " + s.name); }
                else if (mx >= rx + rw - 100) { applyLook(s.copy()); say("Applied " + s.name); }
                return true;
            }
        }).empty(() -> "Your saved looks appear here."));
        yy += 56;
        g.contentH = yy - (y + prevH + 2);
        return outer;
    }

    private void drawPreview(Painter p, int x, int y, int w, int h, int mx, int my, long now) {
        p.fill(x, y, x + w, y + h, 0xFF0B1030);
        p.fill(x, y + h - 10, x + w, y + h, 0xFF0C1A12);
        long t = now % 5000;
        double sung = Math.max(0, Math.min(1, (t - 600) / 2800.0));
        LookStyle L = cfg.look;
        p.pushClip(x, y, x + w, y + h);
        p.preview("I see the lights", x + w / 4, y + 9, L, 1, now, 0.55f, (float) (L.sideBrightness / 100.0), (float) cfg.position.lean);
        p.preview("Pink and purple in the night", x + w / 2, y + 23, L, sung, now, 1.0f, 1f, (float) -cfg.position.lean * 0.5f);
        p.preview("Floating high", x + 3 * w / 4, y + 37, L, 0, now, 0.6f, (float) (L.sideBrightness / 100.0 * 0.85), (float) cfg.position.lean * 0.7f);
        p.popClip();
        p.text("Live preview", x + 3, y + 2, 0x80FFFFFF);
    }

    private boolean styleOn(int k) {
        LookStyle L = cfg.look;
        return switch (k) { case 0 -> L.bold; case 1 -> L.italic; case 2 -> L.underline; default -> L.strike; };
    }

    private void toggleStyle(int k) {
        LookStyle L = cfg.look;
        switch (k) {
            case 0 -> { L.bold = !L.bold; if (L.bold && !L.font.allowsFakeBold()) say("Poppins Bold is already bold: no extra bold is added"); }
            case 1 -> L.italic = !L.italic;
            case 2 -> L.underline = !L.underline;
            default -> L.strike = !L.strike;
        }
    }

    private void edited() {
        if (Presets.byName(cfg.look.name) != null && !cfg.look.name.endsWith("*")) cfg.look.name = cfg.look.name + "*";
        changed();
    }

    private void applyLook(LookStyle s) {
        cfg.look = s.sanitize();
        hexEdit = null;
        changed();
    }

    private void saveLook() {
        String n = saveName.strip();
        if (n.isEmpty()) n = cfg.look.name.replace("*", "") + " (mine)";
        LookStyle copy = cfg.look.copy();
        copy.name = n;
        final String fn = n;
        cfg.savedLooks.removeIf(s -> s.name.equalsIgnoreCase(fn));
        if (cfg.savedLooks.size() >= SkyConfig.MAX_SAVED_LOOKS) { say("You can save up to " + SkyConfig.MAX_SAVED_LOOKS + " looks. Delete one first."); return; }
        cfg.savedLooks.add(copy);
        cfg.look.name = n;
        saveName = "";
        changed();
        say("Saved \"" + n + "\"");
    }

    // ---------------------------------------------------------------- Position tab
    private Group buildPosition(int x, int y, int w, int h) {
        Group g = new Group(x, y, w, h);
        g.scrollable = true;
        int yy = y;
        g.add(new Canvas(x, yy, w, 56, this::drawSideView));
        yy += 60;
        int b3 = (w - 4) / 3;
        int[] presets = {10, 22, 40};
        String[] pn = {"Close", "Medium", "Far"};
        for (int i = 0; i < 3; i++) {
            final int d = presets[i];
            g.add(new Button(x + i * (b3 + 2), yy, b3, 14, pn[i] + " (" + d + ")", () -> { cfg.position.distance = d; changed(); distanceHint(); })
                    .highlight(() -> cfg.position.distance == d));
        }
        yy += 18;
        int half = w / 2 - 3, sx = x + half + 6;
        g.add(new Slider(x, yy, half, "Distance", 3, 80, 1, () -> cfg.position.distance, v -> { cfg.position.distance = v; changed(); distanceHint(); }, v -> v + " blocks")
                .tip(() -> cfg.position.constantSize
                        ? "How far away the lyrics sit. \"Same size at any distance\" is on, so they keep their size: turn it off to make far lyrics smaller."
                        : "How far away the lyrics sit. Closer looks bigger, farther looks smaller (Size is exact at 40 blocks)."));
        g.add(new Slider(sx, yy, half, "Size", 30, 400, 5, () -> cfg.position.sizePercent, v -> { cfg.position.sizePercent = v; changed(); }, v -> v + "%"));
        yy += 24;
        g.add(new Slider(x, yy, half, "Height", -20, 20, 1, () -> cfg.position.height, v -> { cfg.position.height = v; changed(); }, v -> (v > 0 ? "+" : "") + v + "%"));
        g.add(new Slider(sx, yy, half, "Left / right", -40, 40, 1, () -> cfg.position.horizontal, v -> { cfg.position.horizontal = v; changed(); }, v -> (v > 0 ? "+" : "") + v + "%"));
        yy += 24;
        g.add(new Cycle<>(x, yy, half, "Arrange", SkyConfig.Arrangement.values(), () -> cfg.position.arrangement, v -> { cfg.position.arrangement = v; changed(); }, v -> v.label)
                .tip("Scatter: each line somewhere else in the upper half. Trail: stepped arc. Straight: one column."));
        g.add(new Cycle<>(sx, yy, half, "Align", SkyConfig.Align.values(), () -> cfg.position.align, v -> { cfg.position.align = v; changed(); }, v -> v.label));
        yy += 20;
        g.add(new Cycle<>(x, yy, half, "Follow", SkyConfig.Follow.values(), () -> cfg.position.follow, v -> { cfg.position.follow = v; changed(); }, v -> v.label)
                .tip("Fixed: each line is dropped into the world in front of you when it starts, and stays there (walk past it). Smooth: lines glide after your view. Always ahead: locked to your view."));
        g.add(new Button(sx, yy, half / 2 - 1, 16, "Place here", () -> { say(host.placeHere()); changed(); }).enableIf(host::inWorld)
                .tip("Fixed mode: put the lyrics where you are looking now"));
        g.add(new Button(sx + half / 2 + 1, yy, half / 2 - 1, 16, "Clear", () -> { cfg.position.hasAnchor = false; changed(); say("Lyrics follow your view again"); })
                .enableIf(() -> cfg.position.hasAnchor));
        yy += 20;
        g.add(new Slider(x, yy, half, "Lean", -15, 15, 1, () -> cfg.position.lean, v -> { cfg.position.lean = v; changed(); }, v -> v + "°"));
        g.add(new Slider(sx, yy, half, "Line spacing", 50, 200, 5, () -> cfg.position.lineSpacing, v -> { cfg.position.lineSpacing = v; changed(); }, v -> v + "%"));
        yy += 24;
        g.add(new Slider(x, yy, half, "Wrap width", 8, 40, 1, () -> cfg.position.wrapChars, v -> { cfg.position.wrapChars = v; changed(); }, v -> v + " chars"));
        g.add(new Toggle(sx, yy + 4, half, "Visible through terrain", () -> cfg.position.throughTerrain, v -> { cfg.position.throughTerrain = v; changed(); })
                .tip("Lyrics show through hills and roofs. Not used while an Iris shader pack is on: shader packs draw clouds over see-through text."));
        yy += 24;
        g.add(new Toggle(x, yy, half, "Same size at any distance", () -> cfg.position.constantSize, v -> {
            cfg.position.constantSize = v; changed();
            say(v ? "Lyrics keep their size at any distance" : "Closer lyrics look bigger, farther ones smaller");
        }).tip("On: Distance only moves the lyrics nearer or farther (you see it when you walk, or when terrain is in front). Off: Distance changes how big they look."));
        g.add(new Button(sx, yy, half, 14, "Reset position", () -> {
            cfg.position = new SkyConfig.Position();
            changed();
            build();
            say("Position reset");
        }));
        yy += 20;
        g.add(new Label(x, yy, w, () -> host.skyNote() == null ? "" : host.skyNote(), Theme.FAINT).showIf(() -> host.skyNote() != null));
        yy += 14;
        g.contentH = yy - y;
        return g;
    }

    private void distanceHint() {
        say(cfg.position.constantSize
                ? "Distance " + cfg.position.distance + " blocks. \"Same size at any distance\" is on, so the lyrics keep their size (turn it off below to see them shrink)"
                : "Distance " + cfg.position.distance + " blocks: lyrics look " + Math.round(SkyScene.distanceSizeFactor(cfg.position) * 100) + "% as big as at 40 blocks");
    }

    private void drawSideView(Painter p, int x, int y, int w, int h, int mx, int my, long now) {
        p.fill(x, y, x + w, y + h, 0xFF0B1030);
        p.fill(x, y + h - 8, x + w, y + h, 0xFF16301C);
        int px0 = x + 16, feet = y + h - 8;
        // player
        p.fill(px0, feet - 14, px0 + 4, feet, 0xFFD9B38C);
        p.fill(px0 - 1, feet - 19, px0 + 5, feet - 14, 0xFFE8C9A0);
        int eyeX = px0 + 4, eyeY = feet - 17;
        double d = cfg.position.distance / 80.0;
        int tx = eyeX + 14 + (int) (d * (w - 90));
        // the zone is the upper half of the view, shifted by the height setting
        double pitchUp = 18 + cfg.position.height * 0.9;
        int ty = eyeY - (int) Math.round(Math.tan(Math.toRadians(pitchUp)) * (tx - eyeX) * 0.55);
        ty = Math.max(y + 6, Math.min(feet - 10, ty));
        for (int k = 0; k < 40; k++) {
            int xx = eyeX + (tx - eyeX) * k / 40, yyy = eyeY + (ty - eyeY) * k / 40;
            if (k % 2 == 0) p.fill(xx, yyy, xx + 1, yyy + 1, 0x80FFFFFF);
        }
        int size = Math.max(10, Math.min(70, (int) Math.round(cfg.position.sizePercent / 5.0 * SkyScene.distanceSizeFactor(cfg.position))));
        p.fill(tx, ty - 3, tx + size, ty + 1, 0xFFFFFFFF);
        p.fill(tx + 4, ty + 3, tx + size - 6, ty + 6, 0x99B9C6E8);
        p.text(cfg.position.distance + " blocks", tx + size + 4, ty - 3, Theme.DIM);
        p.text("Side view", x + w - 46, y + 3, 0x80FFFFFF);
    }

    // ================================================================ frame + input
    public void render(Painter p, int mx, int my, long nowMs) {
        if (dirtySince >= 0 && nowMs - dirtySince > 800) { host.saveConfig(); dirtySince = -1; }
        watchClipboard(nowMs);
        if (peek) {
            String hint = "Sky Lyrics hidden • click or press any key to show the menu";
            int tw = p.textWidth(hint) + 12;
            p.fill(screenW / 2 - tw / 2, 4, screenW / 2 + tw / 2, 17, 0x90000000);
            p.centered(hint, screenW / 2, 7, Theme.DIM);
            return;
        }
        p.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, Theme.PANEL_EDGE);
        p.fill(px, py, px + pw, py + ph, Theme.PANEL);
        p.fill(px, py, px + pw, py + HEADER_H, Theme.HEADER);
        root.render(p, mx, my, nowMs);
        // problems + toast
        List<String> probs = problems();
        int by = py + ph - PROBLEM_H;
        if (!probs.isEmpty()) {
            String s = "Problem: " + probs.get(probs.size() - 1) + (probs.size() > 1 ? "  (+" + (probs.size() - 1) + ", click to retry)" : "  (click to retry)");
            p.text(p.ellipsize(s, pw - 10), px + 5, by + 2, Theme.BAD);
        } else if (!toast().isEmpty()) {
            p.text(p.ellipsize(toast(), pw - 10), px + 5, by + 2, Theme.GOOD);
        } else {
            p.text(p.ellipsize("Drag songs here • " + host.openKeyName() + " or Esc closes • Sky Lyrics by 7r3nnie (on discord)", pw - 10), px + 5, by + 2, Theme.FAINT);
        }
        String tip = root.tooltipAt(mx, my);
        if (tip != null) drawTooltip(p, tip, mx, my);
    }

    private void drawTooltip(Painter p, String tip, int mx, int my) {
        int maxW = Math.min(240, screenW - 20);
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : tip.split(" ")) {
            String t = line.length() == 0 ? word : line + " " + word;
            if (p.textWidth(t) > maxW && line.length() > 0) { lines.add(line.toString()); line.setLength(0); line.append(word); }
            else { line.setLength(0); line.append(t); }
        }
        lines.add(line.toString());
        int tw = 0;
        for (String l : lines) tw = Math.max(tw, p.textWidth(l));
        int th = lines.size() * 10 + 4;
        int tx = Math.min(mx + 8, screenW - tw - 8), ty = my - th - 4 < 2 ? my + 14 : my - th - 4;
        p.fill(tx - 3, ty - 2, tx + tw + 3, ty + th, 0xF0080A12);
        p.outline(tx - 3, ty - 2, tx + tw + 3, ty + th, Theme.ACCENT_DARK);
        for (int i = 0; i < lines.size(); i++) p.text(lines.get(i), tx, ty + 1 + i * 10, Theme.TEXT);
    }

    public List<String> problems() {
        List<String> out = new ArrayList<>(SafeMode.problems());
        if (ctl.problem() != null) out.add(ctl.problem());
        String fw = host.fontWarning();
        if (fw != null) out.add(fw);
        String sw = host.skyWarning();
        if (sw != null) out.add(sw);
        if (library.lastProblem() != null) out.add(library.lastProblem());
        return out;
    }

    public boolean mouseDown(double mx, double my, int button) {
        if (peek) { peek = false; return true; }
        if (my >= py + ph - PROBLEM_H && my < py + ph && mx >= px && mx < px + pw && !problems().isEmpty()) {
            SafeMode.reset();
            ctl.clearProblem();
            say("Problems cleared, everything switched back on");
            return true;
        }
        boolean r = root.mouseDown(mx, my, button);
        return r || inside(mx, my);
    }

    public boolean mouseDrag(double mx, double my, int button) { return !peek && root.mouseDrag(mx, my, button); }
    public boolean mouseUp(double mx, double my, int button) { return !peek && root.mouseUp(mx, my, button); }
    public boolean scroll(double mx, double my, double amount) { return !peek && root.scroll(mx, my, amount); }

    /** @return true if the key was consumed; Esc / the open key close the menu unless a text field has focus. */
    public boolean key(int key, int mods, boolean isOpenKey) {
        if (peek) { peek = false; return true; }
        boolean typing = root.focused();
        if (typing) {
            if (key == Widgets.KEY_ESC) { root.unfocus(); return true; }
            return root.key(key, mods);
        }
        if (key == Widgets.KEY_ESC || isOpenKey) { host.saveConfig(); host.close(); return true; }
        return root.key(key, mods);
    }

    public boolean chars(String s) { return !peek && root.chars(s); }

    public boolean inside(double mx, double my) { return mx >= px && mx < px + pw && my >= py && my < py + ph; }

    public void unfocusAll() { if (root != null) root.unfocus(); }

    /** Files dropped on the window. */
    public void filesDropped(List<java.nio.file.Path> files) {
        int n = library.importFiles(files);
        if (n > 0) { say("Added " + n + " file" + (n == 1 ? "" : "s") + " to your songs"); setSource(Source.MY_SONGS); setTab(Tab.SEARCH); }
        else say("Nothing added: drop .ogg, .wav, .mp3, .lrc or .txt files");
    }

    public void onClose() { host.saveConfig(); }

    /** Called when the menu opens. With Spotify open and nothing playing, start on the Spotify page. */
    public void opened() {
        if (ctl.session() == null && !cfg.sources.followSpotify
                && org.jackeyy.skylyrics.spotify.LocalMediaSession.spotifyRunningCached()) {
            setTab(Tab.SEARCH);
            setSource(Source.SPOTIFY);
        }
        if (accountConnected()) showAccount = showAccount || cfg.sources.spotifyMode == SkyConfig.SpotifyMode.WEB_API;
    }

    /**
     * Scrolls the groups holding a widget so it is in view and returns its on-screen centre
     * (GUI coordinates), or null if it is not in the menu.
     */
    public double[] reveal(Widget target) {
        List<Group> path = new ArrayList<>();
        if (!pathTo(root, target, path)) return null;
        double off = 0;
        for (Group g : path) {
            if (g.scrollable) {
                double top = target.y - off - (int) g.scroll, bottom = top + target.h;
                double viewTop = g.y - off, viewBottom = viewTop + g.h;
                if (bottom > viewBottom) g.scroll = Math.min(g.maxScroll(), (int) g.scroll + (bottom - viewBottom) + 2);
                else if (top < viewTop) g.scroll = Math.max(0, (int) g.scroll - (viewTop - top) - 2);
            }
            off += (int) g.scroll;
        }
        return new double[]{target.x + target.w / 2.0, target.y - off + target.h / 2.0};
    }

    private static boolean pathTo(Group g, Widget target, List<Group> path) {
        path.add(g);
        for (Widget c : g.children) {
            if (c == target) return true;
            if (c instanceof Group cg && pathTo(cg, target, path)) return true;
        }
        path.remove(path.size() - 1);
        return false;
    }

    // test helpers
    public Widget find(java.util.function.Predicate<Widget> pred) {
        for (Widget w : root.all()) if (pred.test(w)) return w;
        return null;
    }

    public Button button(String label) {
        for (Widget w : root.all()) if (w instanceof Button b && b.isVisible() && visibleChain(b) && label.equals(b.labelText())) return b;
        return null;
    }

    private boolean visibleChain(Widget target) { return visibleIn(root, target); }

    private boolean visibleIn(Group g, Widget target) {
        for (Widget c : g.children) {
            if (c == target) return c.isVisible();
            if (c instanceof Group cg && c.isVisible() && visibleIn(cg, target)) return true;
        }
        return false;
    }

    public void forEachVisible(Consumer<Widget> fn) { walk(root, fn); }

    private void walk(Group g, Consumer<Widget> fn) {
        for (Widget c : g.children) {
            if (!c.isVisible()) continue;
            fn.accept(c);
            if (c instanceof Group cg) walk(cg, fn);
        }
    }
}
