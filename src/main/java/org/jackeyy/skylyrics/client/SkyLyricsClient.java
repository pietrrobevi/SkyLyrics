package org.jackeyy.skylyrics.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Util;
import org.jackeyy.skylyrics.config.ConfigStore;
import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.core.SafeMode;
import org.jackeyy.skylyrics.library.SongLibrary;
import org.jackeyy.skylyrics.player.PlayerController;
import org.jackeyy.skylyrics.player.Session;
import org.jackeyy.skylyrics.spotify.SpotifyAuth;
import org.jackeyy.skylyrics.ui.MenuHost;
import org.jackeyy.skylyrics.ui.SkyMenu;
import org.lwjgl.glfw.GLFW;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/** Client entry point. Client-side only: nothing is ever sent to the server. */
public final class SkyLyricsClient implements ClientModInitializer {
    public static final String MOD_ID = "skylyrics";

    private Path dir;
    private ConfigStore store;
    private SkyConfig cfg;
    private SongLibrary library;
    private PlayerController ctl;
    private SkyRenderer renderer;
    private SkyMenu menu;
    private KeyMapping openKey, pauseKey, stopKey;
    private String fontWarning;
    private boolean fontChecked;
    private boolean spotifyAutoStarted;

    private static SkyLyricsClient instance;

    /** For the in-game test only. */
    public static SkyLyricsClient instance() { return instance; }
    public PlayerController controller() { return ctl; }
    public SkyRenderer renderer() { return renderer; }
    public SkyConfig config() { return cfg; }
    public SongLibrary library() { return library; }
    public Path dir() { return dir; }

    @Override
    public void onInitializeClient() {
        instance = this;
        dir = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID);
        try { Files.createDirectories(dir.resolve("songs")); } catch (Exception ignored) { }
        SafeMode.init(dir);
        SafeMode.run(SafeMode.Part.CONFIG, this::setup);
    }

    private void setup() {
        store = new ConfigStore(dir);
        cfg = store.load();
        if (store.lastProblem() != null) SafeMode.problem(store.lastProblem());
        library = new SongLibrary(dir.resolve("songs"));
        Host host = new Host();
        ctl = new PlayerController(cfg, store, library, dir, host, System::nanoTime);
        renderer = new SkyRenderer(ctl, cfg);
        menu = new SkyMenu(ctl, library, cfg, host, this::spotifyLogin);
        ctl.worker().submit(() -> SafeMode.run(SafeMode.Part.LIBRARY, library::rescan));

        // the key right of Ö on a Swedish keyboard is GLFW's APOSTROPHE position (Ä)
        KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        openKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.skylyrics.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_APOSTROPHE, cat));
        pauseKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.skylyrics.pause", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        stopKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.skylyrics.stop", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            SafeMode.run(SafeMode.Part.INPUT, () -> keys(mc));
            SafeMode.run(SafeMode.Part.TICK, () -> tick(mc));
        });
        WorldRenderEvents.START_MAIN.register(ctx -> SafeMode.run(SafeMode.Part.SKY, renderer::frame));
        // the lyric text itself: normal text before water, see-through text after it (see TextDraw)
        WorldRenderEvents.BEFORE_TRANSLUCENT.register(ctx -> renderer.textDraw().draw(ctx.matrices().last().pose(), false));
        WorldRenderEvents.END_MAIN.register(ctx -> renderer.textDraw().draw(ctx.matrices().last().pose(), true));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "sync_debug"), (g, dt) -> SafeMode.run(SafeMode.Part.HUD, () -> hud(g)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> SafeMode.run(SafeMode.Part.TICK, () -> {
            renderer.forgetAll();
            fontChecked = false;
            Session s = ctl.session();
            if (s != null && s.kind != Session.Kind.SPOTIFY) ctl.stop();
        }));
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> SafeMode.run(SafeMode.Part.TICK, () -> {
            store.save(cfg);
            ctl.shutdown();
        }));
    }

    private void keys(Minecraft mc) {
        while (openKey.consumeClick()) {
            if (mc.screen == null) { menu.opened(); mc.setScreen(new SkyLyricsScreen(menu, openKey)); }
        }
        while (pauseKey.consumeClick()) ctl.togglePause();
        while (stopKey.consumeClick()) ctl.stop();
    }

    private void tick(Minecraft mc) {
        ctl.setGamePaused(mc.isPaused());
        ctl.frame();
        if (!spotifyAutoStarted && cfg.sources.followSpotify && mc.level != null) {
            spotifyAutoStarted = true;
            ctl.setFollowSpotify(true);
        }
        spotifyWatch(mc);
        if (!fontChecked && mc.level != null) {
            fontChecked = true;
            checkFont(mc);
        }
    }

    private int spotifyCheckTicks;
    private boolean spotifyHinted;

    /**
     * Every 10 s (off the game thread, no network): is the Spotify app open? Used for the menu's status and a
     * one-time hint, so players find the "Show Spotify lyrics" button without reading anything.
     */
    private void spotifyWatch(Minecraft mc) {
        if (++spotifyCheckTicks < 200) return;
        spotifyCheckTicks = 0;
        if (cfg.sources.followSpotify) return; // the follower reads Spotify itself; the check is only for the hint and menu card
        ctl.worker().submit(() -> SafeMode.run(SafeMode.Part.LOCAL_MEDIA, () -> {
            boolean open = org.jackeyy.skylyrics.spotify.LocalMediaSession.spotifyRunning();
            if (open && !spotifyHinted && !cfg.sources.followSpotify && ctl.session() == null && mc.level != null) {
                spotifyHinted = true;
                String key = openKey.getTranslatedKeyMessage().getString();
                mc.execute(() -> { if (mc.gui != null && mc.player != null)
                    mc.gui.setOverlayMessage(Component.literal("♪ Spotify is open: press " + key + " to show its lyrics in the sky"), false); });
            }
        }));
    }

    /** If Poppins didn't load, warn in the menu and use the normal font. */
    private void checkFont(Minecraft mc) {
        try {
            boolean exists = mc.getResourceManager().getResource(Identifier.fromNamespaceAndPath(MOD_ID, "font/poppins_bold.json")).isPresent();
            LookStyle probe = new LookStyle();
            probe.font = LookStyle.FontChoice.POPPINS_BOLD;
            LineText.poppinsOk = true;
            Style st = LineText.baseStyle(probe);
            String sample = "HELLO WORLD SKY";
            int wPoppins = mc.font.width(Component.literal(sample).withStyle(st));
            int wDefault = mc.font.width(sample);
            if (!exists || wPoppins == wDefault || wPoppins <= 0) {
                LineText.poppinsOk = false;
                fontWarning = "Poppins font did not load: using the normal Minecraft font";
            } else {
                fontWarning = null;
            }
        } catch (Throwable t) {
            LineText.poppinsOk = false;
            fontWarning = "Poppins font check failed: using the normal font";
            SafeMode.log(fontWarning, t);
        }
    }

    private void hud(GuiGraphics g) {
        if (!cfg.player.syncDebug || ctl.session() == null) return;
        Minecraft mc = Minecraft.getInstance();
        PlayerController.Debug d = ctl.debug();
        String[] lines = {
                "Sky Lyrics sync: " + d.source(),
                "master " + d.masterMs() + " ms  lyric " + d.lyricMs() + " ms  offset " + ctl.offsetMs() + " ms",
                String.format("drift %.1f ms  rate %.4f  re-syncs %d", d.driftMs(), d.rate(), d.snaps()),
                d.extra(),
                String.format(java.util.Locale.ROOT, "sky %.0f us/frame (worst %.0f)", renderer.avgFrameMicros(), renderer.maxFrameMicros())
        };
        int y = 4;
        for (String l : lines) {
            g.fill(2, y - 1, 6 + mc.font.width(l), y + 9, 0x90000000);
            g.drawString(mc.font, l, 4, y, 0xFFB9C6E8, false);
            y += 10;
        }
    }

    private String spotifyLogin() {
        String cid = cfg.sources.spotifyClientId;
        int port = cfg.sources.spotifyPort;
        SpotifyAuth.login(cid, port, cfg.sources.spotifyControls, url -> Util.getPlatform().openUri(URI.create(url)))
                .whenComplete((tokens, err) -> {
                    if (err != null) {
                        Throwable c = err.getCause() != null ? err.getCause() : err;
                        if (!String.valueOf(c.getMessage()).startsWith("Login replaced")) SafeMode.problem("Spotify login: " + SpotifyAuth.friendly(c));
                        return;
                    }
                    ctl.spotify().onLogin(tokens, cid);
                    Minecraft.getInstance().execute(() -> ctl.setFollowSpotify(true));
                });
        return "Opening your browser: log in to Spotify and press Agree, then come back here";
    }

    /** Game services for the controller and the menu. */
    private final class Host implements PlayerController.Host, MenuHost {
        @Override public void message(String text) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> { if (mc.gui != null && mc.player != null) mc.gui.setOverlayMessage(Component.literal(text), false); });
        }
        @Override public double gameVolume() {
            Minecraft mc = Minecraft.getInstance();
            return mc.options.getSoundSourceVolume(SoundSource.MASTER) * mc.options.getSoundSourceVolume(SoundSource.MUSIC);
        }
        @Override public void close() { Minecraft.getInstance().setScreen(null); }
        @Override public void openFolder(Path p) {
            try { Files.createDirectories(p); } catch (Exception ignored) { }
            Util.getPlatform().openPath(p);
        }
        @Override public void openUrl(String url) { Util.getPlatform().openUri(URI.create(url)); }
        @Override public String clipboard() { return Minecraft.getInstance().keyboardHandler.getClipboard(); }
        @Override public void setClipboard(String s) { Minecraft.getInstance().keyboardHandler.setClipboard(s); }
        @Override public void saveConfig() { store.save(cfg); }
        @Override public String placeHere() {
            Camera cam = Minecraft.getInstance().gameRenderer.getMainCamera();
            cfg.position.hasAnchor = true;
            cfg.position.anchorYaw = cam.yRot();
            cfg.position.anchorPitch = cam.xRot();
            cfg.position.follow = SkyConfig.Follow.FIXED;
            store.save(cfg);
            return "Lyrics placed where you are looking (Follow: Fixed)";
        }
        @Override public String openKeyName() { return openKey == null ? "the open key" : openKey.getTranslatedKeyMessage().getString(); }
        @Override public String fontWarning() { return fontWarning; }
        @Override public String skyWarning() { return renderer.warning(); }
        @Override public String skyNote() { return renderer.seeThroughNote(); }
        @Override public String resetLyrics() { renderer.resetText(); return "Lyrics redrawn (settings unchanged)"; }
        @Override public boolean inWorld() { return Minecraft.getInstance().level != null; }
    }
}
