package org.jackeyy.skylyrics.ui;

import org.jackeyy.skylyrics.config.ConfigStore;
import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.config.Presets;
import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.core.SafeMode;
import org.jackeyy.skylyrics.library.SongLibrary;
import org.jackeyy.skylyrics.player.PlayerController;
import org.jackeyy.skylyrics.ui.Widgets.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** Drives the real menu with simulated mouse and keyboard input on a recording fake painter (6 px per character). */
class MenuTest {
    @TempDir Path dir;
    SkyConfig cfg;
    SkyMenu menu;
    FakeHost host;
    PlayerController ctl;
    FakePainter painter = new FakePainter();
    AtomicLong nanos = new AtomicLong(1_000_000_000L);
    int logins;

    @org.junit.jupiter.api.AfterEach
    void tearDown() { ctl.shutdown(); }

    static final class FakePainter implements Painter {
        final List<int[]> fills = new ArrayList<>();
        final List<String> texts = new ArrayList<>();
        final List<int[]> textPos = new ArrayList<>();
        int clipDepth, previews;
        @Override public void fill(int x0, int y0, int x1, int y1, int argb) { fills.add(new int[]{x0, y0, x1, y1}); }
        @Override public void text(String s, int x, int y, int argb) { texts.add(s); textPos.add(new int[]{x, y, textWidth(s)}); }
        @Override public int textWidth(String s) { return s == null ? 0 : s.length() * 6; }
        @Override public void pushClip(int x0, int y0, int x1, int y1) { clipDepth++; }
        @Override public void popClip() { clipDepth--; assertTrue(clipDepth >= 0, "unbalanced clip"); }
        @Override public void preview(String text, int cx, int cy, LookStyle look, double sung, long timeMs, float scale, float alpha, float tiltDeg) { previews++; }
        void clear() { fills.clear(); texts.clear(); textPos.clear(); previews = 0; }
        boolean drew(String needle) { return texts.stream().anyMatch(t -> t.contains(needle)); }
    }

    static final class FakeHost implements MenuHost {
        boolean closed; int saves; String clip = ""; final List<String> urls = new ArrayList<>(); Path opened;
        @Override public void close() { closed = true; }
        @Override public void openFolder(Path d) { opened = d; }
        @Override public void openUrl(String url) { urls.add(url); }
        @Override public String clipboard() { return clip; }
        @Override public void setClipboard(String s) { clip = s; }
        @Override public void saveConfig() { saves++; }
        @Override public String placeHere() { return "placed"; }
        @Override public String openKeyName() { return "Ä"; }
        @Override public String fontWarning() { return null; }
        @Override public String skyWarning() { return null; }
        @Override public boolean inWorld() { return true; }
        int resets;
        @Override public String resetLyrics() { resets++; return "Lyrics redrawn (settings unchanged)"; }
    }

    @BeforeEach
    void setUp() throws Exception {
        SafeMode.init(dir);
        SafeMode.reset();
        Files.createDirectories(dir.resolve("songs"));
        Files.writeString(dir.resolve("songs/Artist - Song One.lrc"), "[00:01.00]hello\n[00:03.00]world");
        ConfigStore store = new ConfigStore(dir);
        cfg = store.load();
        SongLibrary lib = new SongLibrary(dir.resolve("songs"));
        lib.rescan();
        host = new FakeHost();
        ctl = new PlayerController(cfg, store, lib, dir, new PlayerController.Host() {
            @Override public void message(String text) { }
            @Override public double gameVolume() { return 1; }
        }, nanos::get);
        menu = new SkyMenu(ctl, lib, cfg, host, () -> { logins++; return "login started"; });
        menu.layout(854, 480);
    }

    // --------------------------------------------------------------- helpers
    /** Scrolls the widget's groups so it is in view, then returns its on-screen centre. */
    double[] centre(Widget target) {
        List<Group> path = new ArrayList<>();
        assertTrue(pathTo(menu.root(), target, path), "widget is in the menu");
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

    static boolean pathTo(Group g, Widget target, List<Group> path) {
        path.add(g);
        for (Widget c : g.children) {
            if (c == target) return true;
            if (c instanceof Group cg && pathTo(cg, target, path)) return true;
        }
        path.remove(path.size() - 1);
        return false;
    }

    void click(Widget w) { click(w, 0.5); }
    void click(Widget w, double fx) {
        double[] c = centre(w);
        double x = w.x + w.w * fx;
        render();
        menu.mouseDown(x, c[1], 0);
        menu.mouseUp(x, c[1], 0);
    }
    void clickButton(String label) {
        Button b = menu.button(label);
        if (b == null && label.equals("Spotify")) b = (Button) menu.find(w -> w instanceof Button bb && visible(bb) && bb.labelText().startsWith("Spotify "));
        assertNotNull(b, "button '" + label + "' is visible");
        click(b);
    }
    void render() { painter.clear(); menu.render(painter, -1, -1, System.currentTimeMillis()); }

    @SuppressWarnings("unchecked")
    <T extends Widget> T widget(Class<T> type, String label) {
        Widget w = menu.find(x -> type.isInstance(x) && x.isVisible() && label.equals(labelOf(x)) && visible(x));
        assertNotNull(w, type.getSimpleName() + " '" + label + "'");
        return (T) w;
    }
    boolean visible(Widget w) {
        List<Group> path = new ArrayList<>();
        if (!pathTo(menu.root(), w, path)) return false;
        for (Group g : path) if (!g.isVisible()) return false;
        return w.isVisible();
    }
    static String labelOf(Widget w) {
        if (w instanceof Toggle t) return t.label;
        if (w instanceof Slider s) return s.label;
        if (w instanceof Cycle<?> c) return c.label;
        if (w instanceof TextField f) return f.placeholder;
        if (w instanceof Button b) return b.labelText();
        return null;
    }

    // --------------------------------------------------------------- tests
    @Test
    void panelStaysOffTheHotbarAndUnder55Percent() {
        int[][] sizes = {{427, 240}, {480, 270}, {640, 360}, {854, 480}, {960, 540}, {1280, 720}, {1920, 1080}, {320, 240}};
        for (int[] s : sizes) {
            menu.layout(s[0], s[1]);
            assertTrue(menu.ph <= s[1] * SkyMenu.MAX_HEIGHT_SHARE + 1, "height share at " + s[0] + "x" + s[1] + ": " + menu.ph);
            assertTrue(menu.py + menu.ph <= s[1] - SkyMenu.BOTTOM_MARGIN, "above the hotbar at " + s[0] + "x" + s[1]);
            assertTrue(menu.px >= 0 && menu.px + menu.pw <= s[0], "inside the screen width");
            assertTrue(menu.py >= 0);
            for (SkyMenu.Tab t : SkyMenu.Tab.values()) {
                menu.setTab(t);
                for (SkyMenu.Source src : SkyMenu.Source.values()) {
                    menu.setSource(src);
                    painter.clear();
                    assertDoesNotThrow(() -> menu.render(painter, menu.px + 40, menu.py + 60, System.currentTimeMillis()));
                    assertEquals(0, painter.clipDepth);
                    for (int i = 0; i < painter.textPos.size(); i++) {
                        int[] p = painter.textPos.get(i);
                        assertTrue(p[0] >= 0 && p[0] + p[2] <= s[0] + 2, "text inside the screen: '" + painter.texts.get(i) + "' at " + s[0] + "x" + s[1]);
                    }
                    if (t != SkyMenu.Tab.SEARCH) break;
                }
            }
        }
        assertTrue(SafeMode.problems().isEmpty(), "no part failed: " + SafeMode.problems());
    }

    @Test
    void headerHasPlayerControlsPeekAndClose() {
        render();
        for (String l : new String[]{"|◀", "■", "▶|", "◉ Peek", "✕"}) assertNotNull(menu.button(l), l);
        assertTrue(painter.drew("Sky Lyrics"));
        assertTrue(painter.drew("7r3nnie (on discord)"), "author in the footer");
        clickButton("◉ Peek");
        assertTrue(menu.peeking());
        render();
        assertTrue(painter.drew("hidden"), "peek hint");
        assertTrue(painter.fills.size() <= 2, "panel hidden while peeking");
        menu.mouseDown(5, 5, 0);
        assertFalse(menu.peeking(), "click brings it back");
        menu.setPeek(true);
        menu.key(65, 0, false);
        assertFalse(menu.peeking(), "a key brings it back");
        clickButton("✕");
        assertTrue(host.closed);
    }

    @Test
    void tabsSwitchByClicking() {
        for (SkyMenu.Tab t : SkyMenu.Tab.values()) {
            clickButton(t.label);
            assertEquals(t, menu.tab());
            assertEquals(t.name().toLowerCase(), cfg.lastTab, "remembered");
            assertTrue(menu.tabGroup(t).isVisible());
            for (SkyMenu.Tab o : SkyMenu.Tab.values()) if (o != t) assertFalse(menu.tabGroup(o).isVisible());
        }
    }

    @Test
    void sourceChipsAndPlayingALyricsOnlySong() throws Exception {
        clickButton("Search");
        for (SkyMenu.Source s : SkyMenu.Source.values()) {
            clickButton(s.label);
            assertEquals(s, menu.source());
            render();
        }
        clickButton(SkyMenu.Source.MY_SONGS.label);
        render();
        assertTrue(painter.drew("Song One"), "library row shown");
        assertTrue(painter.drew("No audio"), "orange No audio badge");
        ListView<?> list = (ListView<?>) menu.find(w -> w instanceof ListView<?> && visible(w));
        assertNotNull(list);
        double[] c = centre(list);
        menu.mouseDown(list.x + 20, list.y + 4, 0);
        ctl.worker().submit(() -> { }).get();
        assertNotNull(ctl.session(), "clicking the row plays it");
        assertEquals("Song One", ctl.session().title);
        assertNotNull(ctl.session().noAudioReason, "silent timer");
        assertEquals(2, ctl.session().lyrics.size());
    }

    @Test
    void togglesSlidersAndTyping() {
        clickButton("Player");
        Toggle debug = widget(Toggle.class, "Sync debug");
        boolean before = cfg.player.syncDebug;
        click(debug, 0.95);
        assertNotEquals(before, cfg.player.syncDebug, "toggle flips");

        Slider vol = widget(Slider.class, "Volume");
        double[] c = centre(vol);
        menu.mouseDown(vol.x + 3, c[1], 0);
        assertEquals(0, cfg.player.volume, "left end = 0");
        menu.mouseDrag(vol.x + 3 + (vol.w - 6) / 2.0, c[1], 0);
        assertEquals(50, cfg.player.volume, 1, "drag to the middle");
        menu.mouseDrag(vol.x + vol.w + 50, c[1], 0);
        assertEquals(100, cfg.player.volume, "drag past the end clamps");
        menu.mouseUp(vol.x + vol.w + 50, c[1], 0);
        menu.mouseDrag(vol.x, c[1], 0);
        assertEquals(100, cfg.player.volume, "released: no more changes");
        menu.scroll(c[0], c[1], -1);
        assertEquals(99, cfg.player.volume, "wheel steps");

        clickButton("Position");
        Slider dist = widget(Slider.class, "Distance");
        double[] d = centre(dist);
        menu.mouseDown(dist.x + dist.w - 3, d[1], 0);
        menu.mouseUp(dist.x + dist.w - 3, d[1], 0);
        assertEquals(80, cfg.position.distance);
        Slider size = widget(Slider.class, "Size");
        double[] sz = centre(size);
        menu.mouseDown(size.x + 3, sz[1], 0);
        menu.mouseUp(size.x + 3, sz[1], 0);
        assertEquals(30, cfg.position.sizePercent);
        clickButton("Reset position");
        assertEquals(40, cfg.position.distance, "reset restores default distance");
        assertEquals(200, cfg.position.sizePercent);

        clickButton("Search");
        TextField search = widget(TextField.class, "Search songs, artists, lyrics...");
        click(search);
        assertTrue(search.focused());
        menu.chars("song");
        assertEquals("song", search.value());
        menu.key(Widgets.KEY_BACKSPACE, 0, false);
        assertEquals("son", search.value());
        host.clip = "g one";
        menu.key(Widgets.KEY_V, Widgets.MOD_CTRL, false);
        assertEquals("song one", search.value(), "ctrl+V pastes");
        // Esc while typing only leaves the field; the open key types nothing and does not close
        assertTrue(menu.key(Widgets.KEY_ESC, 0, false));
        assertFalse(host.closed);
        assertFalse(search.focused());
        menu.key(Widgets.KEY_ESC, 0, false);
        assertTrue(host.closed, "second Esc closes");
        host.closed = false;
        menu.key(39, 0, true);
        assertTrue(host.closed, "open key closes");
    }

    @Test
    void presetsFontsAndSavedLooks() {
        clickButton("Looks");
        render();
        assertTrue(painter.previews > 0, "live preview drawn");
        int found = 0;
        for (LookStyle p : Presets.all()) {
            Button b = menu.button(p.name);
            if (b == null) continue;
            found++;
            click(b);
            assertEquals(p.name, cfg.look.name, "preset applied");
            assertEquals(p.font, cfg.look.font);
        }
        assertEquals(14, Presets.all().size());
        assertEquals(14, found, "all 14 preset buttons are on the Looks tab");
        clickButton("Cinema");
        assertEquals(LookStyle.FontChoice.POPPINS_BOLD, cfg.look.font);
        assertEquals(LookStyle.CaseMode.UPPER, cfg.look.caseMode);
        assertEquals(0xB9C6E8, cfg.look.colors[LookStyle.UPCOMING] & 0xFFFFFF);
        assertEquals(0x0A1230, cfg.look.colors[LookStyle.OUTLINE] & 0xFFFFFF);

        Cycle<?> font = widget(Cycle.class, "Font");
        click(font);
        assertNotEquals(LookStyle.FontChoice.POPPINS_BOLD, cfg.look.font, "font cycles");

        TextField hex = widget(TextField.class, "hex");
        click(hex);
        for (int i = 0; i < 10; i++) menu.key(Widgets.KEY_BACKSPACE, 0, false);
        menu.chars("#FF8800");
        menu.key(Widgets.KEY_ENTER, 0, false);
        assertEquals(0xFF8800, cfg.look.colors[LookStyle.SUNG] & 0xFFFFFF, "hex box sets the colour");

        TextField name = widget(TextField.class, "Name for your look");
        for (int i = 0; i < SkyConfig.MAX_SAVED_LOOKS + 3; i++) {
            click(name);
            for (int k = 0; k < 30; k++) menu.key(Widgets.KEY_BACKSPACE, 0, false);
            menu.chars("Mine " + i);
            menu.unfocusAll();
            clickButton("Save look");
        }
        assertEquals(SkyConfig.MAX_SAVED_LOOKS, cfg.savedLooks.size(), "at most 12 saved looks");
        assertEquals("Mine 0", cfg.savedLooks.get(0).name);
    }

    @Test
    void problemsLineShowsAndResets() {
        SafeMode.run(SafeMode.Part.PARTICLES, () -> { throw new IllegalStateException("boom"); });
        render();
        assertTrue(painter.drew("Problem:"), "red problem line");
        assertFalse(SafeMode.enabled(SafeMode.Part.PARTICLES));
        assertTrue(SafeMode.enabled(SafeMode.Part.SKY), "only the failing part is switched off");
        menu.mouseDown(menu.px + 20, menu.py + menu.ph - 6, 0);
        assertTrue(SafeMode.enabled(SafeMode.Part.PARTICLES));
        assertTrue(Files.exists(dir.resolve("errors.log")));
    }

    @Test
    void dropFilesImports() throws Exception {
        Path src = dir.resolve("drop");
        Files.createDirectories(src);
        Path f = Files.writeString(src.resolve("New - Tune.lrc"), "[00:01.00]x");
        Path bad = Files.writeString(src.resolve("notes.docx"), "x");
        menu.setTab(SkyMenu.Tab.LOOKS);
        menu.filesDropped(List.of(f, bad));
        assertEquals(SkyMenu.Tab.SEARCH, menu.tab());
        assertTrue(Files.exists(dir.resolve("songs/New - Tune.lrc")));
        assertFalse(Files.exists(dir.resolve("songs/notes.docx")));
        assertTrue(menu.toast().contains("Added 1"));
    }

    @Test
    void resetButtonRedrawsTextOnlyAndSaysSo() {
        render();
        Button reset = menu.button("↺ Reset");
        assertNotNull(reset, "Reset button in the header");
        String before = com.google.gson.JsonParser.parseString(new com.google.gson.Gson().toJson(cfg)).toString();
        // hovering shows what it does
        painter.clear();
        menu.render(painter, reset.x + reset.w / 2, reset.y + reset.h / 2, System.currentTimeMillis());
        assertTrue(painter.drew("Redraws the lyrics"), "tooltip on hover");
        click(reset);
        assertEquals(1, host.resets);
        assertEquals(before, new com.google.gson.Gson().toJson(cfg), "settings untouched");
        render();
        assertTrue(painter.drew("settings unchanged"), "says so after the click");
    }

    @Test
    void spotifyNeedsOneClickAndNoLogin() {
        clickButton("Search");
        clickButton("Spotify");
        render();
        assertTrue(painter.drew("Spotify"), "status card");
        assertFalse(painter.drew("Client ID"), "no developer setup shown by default");
        Button show = menu.button("♪  Show Spotify lyrics");
        assertNotNull(show, "one big button");
        click(show);
        assertTrue(cfg.sources.followSpotify, "following after one click, no login");
        assertEquals(SkyConfig.SpotifyMode.AUTO, cfg.sources.spotifyMode);
        assertNull(menu.button("♪  Show Spotify lyrics"), "button swaps to Stop");
        assertNotNull(menu.button("Stop showing Spotify lyrics"));
        clickButton("Stop showing Spotify lyrics");
        assertFalse(cfg.sources.followSpotify);
    }

    @Test
    void accountWizardCopiesRedirectAndPicksUpClientIdFromClipboard() {
        clickButton("Search");
        clickButton("Spotify");
        Button more = (Button) menu.find(w -> w instanceof Button b && visible(b) && b.labelText().contains("phone"));
        assertNotNull(more);
        click(more);
        Button step1 = (Button) menu.find(w -> w instanceof Button b && visible(b) && b.labelText().startsWith("1"));
        assertNotNull(step1, "step 1 visible");
        click(step1);
        assertEquals("https://developer.spotify.com/dashboard/create", host.urls.get(host.urls.size() - 1));
        assertEquals("http://127.0.0.1:43117/callback", host.clip, "redirect URI copied for the user");
        Button step3 = (Button) menu.find(w -> w instanceof Button b && visible(b) && b.labelText().startsWith("3"));
        assertFalse(step3.isEnabled(), "log in waits for a Client ID");
        // the user copies the Client ID in the browser: the menu notices it by itself and starts the login
        host.clip = "  0123456789abcdef0123456789ABCDEF\n";
        long t = System.currentTimeMillis();
        menu.render(painter, -1, -1, t + 1000);
        menu.render(painter, -1, -1, t + 2000);
        assertEquals("0123456789abcdef0123456789ABCDEF", cfg.sources.spotifyClientId);
        assertEquals(1, logins, "login started automatically, once");
        assertTrue(step3.isEnabled());
        menu.render(painter, -1, -1, t + 3000);
        assertEquals(1, logins, "same clipboard does not start it again");
        host.clip = "some other text";
        menu.render(painter, -1, -1, t + 4000);
        assertEquals(1, logins);
        assertTrue(SkyMenu.looksLikeClientId("0123456789abcdef0123456789abcdef"));
        assertFalse(SkyMenu.looksLikeClientId("http://127.0.0.1:43117/callback"));
        assertFalse(SkyMenu.looksLikeClientId("0123456789abcdef0123456789abcde"));
    }
}
