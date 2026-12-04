package org.jackeyy.skylyrics.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import org.jackeyy.skylyrics.client.LineText;
import org.jackeyy.skylyrics.client.SkyLyricsClient;
import org.jackeyy.skylyrics.client.SkyLyricsScreen;
import org.jackeyy.skylyrics.client.SkyRenderer;
import org.jackeyy.skylyrics.config.Presets;
import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.core.SafeMode;
import org.jackeyy.skylyrics.library.SongLibrary;
import org.jackeyy.skylyrics.player.PlayerController;
import org.jackeyy.skylyrics.player.Session;
import org.jackeyy.skylyrics.ui.SkyMenu;
import org.jackeyy.skylyrics.ui.Widgets;
import org.lwjgl.glfw.GLFW;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs inside the real Minecraft 1.21.11 client (./gradlew runClientGameTest): makes a world, opens the
 * menu with the real Ä key binding, clicks a real button, runs songs and takes screenshots.
 * Results are printed as "SKYLYRICS-GT" lines and written to run/skylyrics-gametest.txt.
 */
public final class SkyLyricsGameTest implements FabricClientGameTest {
    private final List<String> report = new ArrayList<>();

    private void ok(String what) { report.add("OK   " + what); System.out.println("SKYLYRICS-GT OK   " + what); }
    private void info(String what) { report.add("INFO " + what); System.out.println("SKYLYRICS-GT INFO " + what); }
    private void check(boolean cond, String what) {
        if (!cond) { report.add("FAIL " + what); System.out.println("SKYLYRICS-GT FAIL " + what); writeReport(); throw new AssertionError(what); }
        ok(what);
    }

    @Override
    public void runTest(ClientGameTestContext ctx) {
        ctx.waitForScreen(TitleScreen.class);
        SkyLyricsClient mod = SkyLyricsClient.instance();
        check(mod != null && mod.controller() != null, "mod loaded and initialised in the real client");
        check(SafeMode.problems().isEmpty(), "no problems at start: " + SafeMode.problems());
        ctx.takeScreenshot("skylyrics-01-title");

        prepareSongs(mod.dir().resolve("songs"));

        try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
            sp.getClientWorld().waitForChunksRender();
            sp.getServer().runCommand("time set 18000");
            sp.getServer().runCommand("weather clear");
            ctx.runOnClient(mc -> { mc.player.setYRot(0); mc.player.setXRot(-10); });
            ctx.waitTicks(10);
            ctx.takeScreenshot("skylyrics-02-world");

            // --- the real key binding (Ä = GLFW apostrophe position)
            ctx.getInput().pressKey(GLFW.GLFW_KEY_APOSTROPHE);
            ctx.waitForScreen(SkyLyricsScreen.class);
            ok("Ä key opens the menu");
            boolean pausesGame = ctx.computeOnClient(mc -> mc.screen.isPauseScreen());
            check(!pausesGame, "menu does not pause the game");
            int[] geo = ctx.computeOnClient(mc -> {
                SkyMenu m = ((SkyLyricsScreen) mc.screen).menu();
                return new int[]{m.px, m.py, m.pw, m.ph, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight()};
            });
            info("GUI " + geo[4] + "x" + geo[5] + ", panel " + geo[2] + "x" + geo[3] + " at " + geo[0] + "," + geo[1]);
            check(geo[3] <= geo[5] * 0.56 + 1 || geo[5] < 220, "panel height <= ~55% of the screen");
            check(geo[1] + geo[3] <= geo[5] - SkyMenu.BOTTOM_MARGIN, "panel stays above the hotbar");
            for (SkyMenu.Tab t : SkyMenu.Tab.values()) {
                ctx.runOnClient(mc -> ((SkyLyricsScreen) mc.screen).menu().setTab(t));
                ctx.waitTicks(2);
                ctx.takeScreenshot("skylyrics-03-menu-" + t.name().toLowerCase());
            }
            check(SafeMode.problems().isEmpty(), "all four tabs render in the real GUI: " + SafeMode.problems());

            // --- a real mouse click on "Try it in the sky" (Looks tab)
            ctx.runOnClient(mc -> ((SkyLyricsScreen) mc.screen).menu().setTab(SkyMenu.Tab.LOOKS));
            ctx.waitTicks(2);
            double[] at = ctx.computeOnClient(mc -> {
                SkyMenu m = ((SkyLyricsScreen) mc.screen).menu();
                Widgets.Button b = m.button("Try it in the sky");
                if (b == null) return null;
                double[] c = m.reveal(b); // scrolls the Looks tab so the button is on screen
                double s = mc.getWindow().getGuiScale();
                return new double[]{c[0] * s, c[1] * s};
            });
            check(at != null, "\"Try it in the sky\" button found");
            ctx.waitTicks(1);
            ctx.takeScreenshot("skylyrics-03b-looks-scrolled");
            ctx.getInput().setCursorPos(at[0], at[1]);
            ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
            ctx.waitTicks(3);
            PlayerController ctl = mod.controller();
            check(ctl.session() != null && ctl.session().kind == Session.Kind.DEMO, "mouse click started the demo");
            boolean peeking = ctx.computeOnClient(mc -> mc.screen instanceof SkyLyricsScreen s && s.menu().peeking());
            check(peeking, "menu went into Peek mode");
            ctx.waitTicks(30);
            ctx.takeScreenshot("skylyrics-04-demo-peek");
            // close with the open key (Ä again): first key press leaves Peek, second closes
            ctx.getInput().pressKey(GLFW.GLFW_KEY_APOSTROPHE);
            ctx.waitTicks(1);
            ctx.getInput().pressKey(GLFW.GLFW_KEY_APOSTROPHE);
            ctx.waitForScreen(null);
            ok("Ä closes the menu again");

            // --- the sky display
            ctx.waitTicks(40);
            ctx.takeScreenshot("skylyrics-05-sky-cinema-a");
            ctx.waitTicks(50);
            ctx.takeScreenshot("skylyrics-06-sky-cinema-b");
            ctx.runOnClient(mc -> mod.config().position.throughTerrain = false);
            ctx.waitTicks(10);
            ctx.takeScreenshot("skylyrics-06b-sky-not-through-terrain");
            ctx.runOnClient(mc -> mod.config().position.throughTerrain = true);
            int[] counts = ctx.computeOnClient(mc -> countOwn(mc));
            info("renderer lines " + mod.renderer().lineCount() + ", own TextDisplay entities in the level " + counts[0] + ", other entities " + counts[1]);
            check(mod.renderer().lineCount() >= 2, "several lyric lines in the sky");
            check(counts[0] >= mod.renderer().lineCount(), "client-side TextDisplay entities exist in the client level");
            boolean onServer = ctx.computeOnClient(mc -> mc.getSingleplayerServer().overworld().getEntity(SkyRendererIds.firstId()) != null);
            check(!onServer, "nothing was added to the (integrated) server world");
            String warn = mod.renderer().warning();
            info("sky warning: " + warn);
            info("Poppins loaded: " + LineText.poppinsOk);
            check(SafeMode.problems().stream().noneMatch(p -> !p.startsWith("Poppins")), "no part switched off while drawing: " + SafeMode.problems());

            // --- seek, pause with the game is off by default, offset
            long before = ctl.masterMs();
            ctx.waitTicks(20);
            long after = ctl.masterMs();
            info("clock advanced " + (after - before) + " ms over 20 ticks");
            check(after > before, "lyric clock advances in game");
            mod.renderer().resetCost();
            mod.renderer().textDraw().resetCost();
            ctx.waitTicks(100);
            info(String.format(java.util.Locale.ROOT, "PERF text drawing with effects (halo, word pop, blur-in): avg %.1f us/frame", mod.renderer().textDraw().avgMicros()));
            ctx.runOnClient(mc -> { var l = mod.config().look; l.softHalo = false; l.wordPop = false; l.blurIn = false; });
            mod.renderer().textDraw().resetCost();
            ctx.waitTicks(100);
            info(String.format(java.util.Locale.ROOT, "PERF text drawing, effects off: avg %.1f us/frame", mod.renderer().textDraw().avgMicros()));
            ctx.runOnClient(mc -> { var l = mod.config().look; l.softHalo = true; l.wordPop = true; l.blurIn = true; });
            info(String.format(java.util.Locale.ROOT, "PERF sky cost (Cinema, 5 lines): avg %.1f us/frame, worst %.1f us, over %d frames",
                    mod.renderer().avgFrameMicros(), mod.renderer().maxFrameMicros(), mod.renderer().measuredFrames()));
            int fps = ctx.computeOnClient(mc -> mc.getFps());
            info("PERF client FPS " + fps + " | other mods: " + org.jackeyy.skylyrics.client.Compat.knownMods());
            if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("entityculling"))
                check(org.jackeyy.skylyrics.client.Compat.entityCullingHooked(), "EntityCulling hook found");

            // --- other looks and arrangements
            ctx.runOnClient(mc -> { SkyConfig c = mod.config(); c.look = Presets.byName("Cream Pixel").copy(); });
            ctx.waitTicks(30);
            ctx.takeScreenshot("skylyrics-07-sky-cream-pixel");
            ctx.runOnClient(mc -> { SkyConfig c = mod.config(); c.look = Presets.byName("Neon Pink").copy(); c.look.glow = true; c.look.glowStrength = 70; });
            ctx.waitTicks(30);
            ctx.takeScreenshot("skylyrics-07b-sky-neon-glow");
            ctx.runOnClient(mc -> { SkyConfig c = mod.config(); c.look = Presets.cinema(); c.position.arrangement = SkyConfig.Arrangement.TRAIL; });
            ctx.waitTicks(30);
            ctx.takeScreenshot("skylyrics-08-sky-trail");
            ctx.runOnClient(mc -> { SkyConfig c = mod.config(); c.position.arrangement = SkyConfig.Arrangement.SCATTER; c.position.distance = 10; });
            ctx.waitTicks(30);
            ctx.takeScreenshot("skylyrics-09-sky-close");
            ctx.runOnClient(mc -> mod.config().position.distance = 40);

            // --- Distance slider: with "Same size at any distance" off, half the distance = twice as big on screen
            ctx.runOnClient(mc -> { mod.config().position.constantSize = false; mod.config().position.distance = 20; mod.controller().playDemo(); });
            ctx.waitTicks(60);
            double near = ctx.computeOnClient(mc -> biggestOnScreen(mc));
            ctx.takeScreenshot("skylyrics-09b-distance-20-same-size-off");
            ctx.runOnClient(mc -> { mod.config().position.distance = 40; mod.controller().playDemo(); });
            ctx.waitTicks(60);
            double far = ctx.computeOnClient(mc -> biggestOnScreen(mc));
            ctx.takeScreenshot("skylyrics-09c-distance-40-same-size-off");
            info(String.format(java.util.Locale.ROOT, "Distance 20 vs 40 with same size off: biggest line %.4f vs %.4f (ratio %.2f)", near, far, near / far));
            check(Math.abs(near / far - 2) < 0.25, "half the distance looks twice as big");
            ctx.runOnClient(mc -> { mod.config().position.constantSize = true; mod.config().position.distance = 20; });
            ctx.waitTicks(10);
            double same20 = ctx.computeOnClient(mc -> biggestOnScreen(mc));
            ctx.runOnClient(mc -> mod.config().position.distance = 40);
            ctx.waitTicks(10);
            double same40 = ctx.computeOnClient(mc -> biggestOnScreen(mc));
            check(Math.abs(same20 / same40 - 1) < 0.1, "same size on: distance keeps the size on screen");

            // --- turn around: Smooth follow keeps lyrics in view
            ctx.runOnClient(mc -> mc.player.setYRot(140));
            ctx.waitTicks(30);
            ctx.takeScreenshot("skylyrics-10-sky-turned");

            // --- under a stone roof: "Visible through terrain" must keep the lyrics on screen (also with culling mods)
            int[] at0 = ctx.computeOnClient(mc -> new int[]{mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ()});
            String roof = (at0[0] - 12) + " " + (at0[1] + 4) + " " + (at0[2] - 12) + " " + (at0[0] + 12) + " " + (at0[1] + 4) + " " + (at0[2] + 12);
            sp.getServer().runCommand("fill " + roof + " minecraft:stone");
            ctx.runOnClient(mc -> { mc.player.setYRot(0); mod.controller().playDemo(); });
            if (org.jackeyy.skylyrics.client.Compat.entityCullingHooked() && !org.jackeyy.skylyrics.client.Compat.shaderPackInUse()) {
                // control run: switch the EntityCulling hook off for a moment to see what it prevents
                Object saved = swapHook(null);
                ctx.waitTicks(80);
                int[] off = ctx.computeOnClient(mc -> countCulled(mc));
                info("under roof WITHOUT the hook: own entities " + off[1] + ", hidden by EntityCulling " + off[0]);
                ctx.takeScreenshot("skylyrics-10a-under-roof-no-hook");
                swapHook(saved);
            }
            ctx.waitTicks(80);
            ctx.takeScreenshot("skylyrics-10b-under-roof");
            int[] culled = ctx.computeOnClient(mc -> countCulled(mc));
            info("under roof: own entities " + culled[1] + ", hidden by EntityCulling " + culled[0]);
            if (org.jackeyy.skylyrics.client.Compat.shaderPackInUse()) {
                info("shader pack on: lyrics are normal text, so a roof hides them (expected). Note: " + mod.renderer().seeThroughNote());
            } else {
                check(culled[1] > 0, "lyrics in the sky while under a roof");
                check(culled[0] == 0, "no lyric line hidden by culling under a roof");
            }
            sp.getServer().runCommand("fill " + roof + " minecraft:air");
            ctx.waitTicks(10);

            // --- Fixed follow: walking forward, the line being sung must appear in front, not where you were
            ctx.runOnClient(mc -> { mod.config().position.follow = SkyConfig.Follow.FIXED; mc.player.setYRot(0); mc.player.setXRot(-10); mod.controller().playDemo(); });
            ctx.waitTicks(40);
            int first = mod.renderer().currentIndex();
            net.minecraft.world.phys.Vec3 firstPos = ctx.computeOnClient(mc -> mod.renderer().linePos(first));
            int fixedBefore = mod.renderer().fixedLineCount();
            info("Fixed: line " + first + " at " + firstPos + ", lines placed in the world " + fixedBefore + " of " + mod.renderer().lineCount() + " shown");
            sp.getServer().runCommand("setblock " + at0[0] + " " + (at0[1] + 19) + " " + (at0[2] + 30) + " minecraft:stone");
            sp.getServer().runCommand("tp @a " + (at0[0] + 0.5) + " " + (at0[1] + 20) + " " + (at0[2] + 30.5) + " 0 -10");
            ctx.waitTicks(5);
            int waited = 0;
            while (mod.renderer().currentIndex() == first && waited < 300) { ctx.waitTicks(5); waited += 5; }
            ctx.waitTicks(10);
            int next = mod.renderer().currentIndex();
            double[] after2 = ctx.computeOnClient(mc -> {
                net.minecraft.world.phys.Vec3 q = mod.renderer().linePos(next);
                net.minecraft.world.phys.Vec3 eye = mc.gameRenderer.getMainCamera().position();
                net.minecraft.world.phys.Vec3 old = mod.renderer().linePos(first);
                return new double[]{q == null ? Double.NaN : q.z - eye.z, q == null ? Double.NaN : q.distanceTo(eye),
                        old == null ? Double.NaN : old.distanceTo(firstPos)};
            });
            ctx.takeScreenshot("skylyrics-10e-fixed-after-walking");
            info(ctx.computeOnClient(mc -> {
                StringBuilder b = new StringBuilder("Fixed diag: cam " + mc.gameRenderer.getMainCamera().position() + " yaw " + mc.gameRenderer.getMainCamera().yRot()
                        + " pitch " + mc.gameRenderer.getMainCamera().xRot() + " inWater " + mc.player.isInWater() + " fluid " + mc.gameRenderer.getMainCamera().getFluidInCamera()
                        + " time " + mc.level.getDayTime() + " current " + mod.renderer().currentIndex() + " lines:");
                for (int i = 0; i < 12; i++) { var q = mod.renderer().linePos(i); if (q != null) b.append(" ").append(i).append("=").append(q); }
                return b.toString();
            }));
            ctx.waitTicks(40);
            ctx.takeScreenshot("skylyrics-10f-fixed-later");
            info(String.format(java.util.Locale.ROOT, "Fixed after moving 30 blocks: new line %d is %.1f blocks ahead (%.1f away); old line %d moved %.2f blocks",
                    next, after2[0], after2[1], first, after2[2]));
            check(next != first && after2[0] > 10, "Fixed: the line being sung appears in front after walking");
            check(Double.isNaN(after2[2]) || after2[2] < 0.5, "Fixed: an already sung line stays where it was placed");
            ctx.runOnClient(mc -> mod.config().position.follow = SkyConfig.Follow.SMOOTH);
            sp.getServer().runCommand("tp @a " + (at0[0] + 0.5) + " " + at0[1] + " " + (at0[2] + 0.5) + " 0 -10");
            sp.getServer().runCommand("setblock " + at0[0] + " " + (at0[1] + 19) + " " + (at0[2] + 30) + " minecraft:air");
            ctx.waitTicks(10);

            // --- water: the game draws entities before water, so water painted over the see-through lyrics.
            // Two walls: one BEHIND the lyrics (60 blocks) and one IN FRONT of them (25 blocks, the lyrics are at 40).
            if (!org.jackeyy.skylyrics.client.Compat.shaderPackInUse()) {
                String behind = (at0[0] - 40) + " " + at0[1] + " " + (at0[2] + 60) + " " + (at0[0] + 40) + " " + (at0[1] + 60) + " " + (at0[2] + 61);
                String front = (at0[0] - 30) + " " + at0[1] + " " + (at0[2] + 25) + " " + (at0[0] + 30) + " " + (at0[1] + 40) + " " + (at0[2] + 26);
                sp.getServer().runCommand("time set 6000");
                for (String wall : new String[]{behind, front}) {
                    String name = wall == behind ? "behind" : "in-front";
                    sp.getServer().runCommand("fill " + wall + " minecraft:water");
                    ctx.waitTicks(20);
                    sp.getClientWorld().waitForChunksRender();
                    SkyRenderer.ownDrawOn = false;
                    ctx.runOnClient(mc -> { mc.player.setYRot(0); mc.player.setXRot(-10); mod.controller().playDemo(); });
                    ctx.waitTicks(60);
                    ctx.takeScreenshot("skylyrics-10c-water-" + name + "-without-fix");
                    SkyRenderer.ownDrawOn = true;
                    ctx.runOnClient(mc -> mod.controller().playDemo());
                    ctx.waitTicks(60);
                    ctx.takeScreenshot("skylyrics-10d-water-" + name + "-with-fix");
                    int drawn = mod.renderer().textDraw().drawnLastFrame();
                    int[] own = ctx.computeOnClient(mc -> countOwn(mc));
                    info("water " + name + ": text layers drawn after water " + drawn + ", own entities " + own[0] + " for " + mod.renderer().lineCount() + " lines");
                    check(drawn > 0 && !mod.renderer().textDraw().failed(), "lyrics drawn after the water (" + name + ")");
                    if (wall == front) {
                        // "Improved Transparency" (the old Fabulous) draws water into its own layer and mixes it in later
                        ctx.runOnClient(mc -> mc.options.improvedTransparency().set(true));
                        ctx.waitTicks(40);
                        ctx.takeScreenshot("skylyrics-10g-water-in-front-improved-transparency");
                        ctx.runOnClient(mc -> mc.options.improvedTransparency().set(false));
                        ctx.waitTicks(20);
                    }
                    sp.getServer().runCommand("fill " + wall + " minecraft:air");
                }
                sp.getServer().runCommand("time set 18000");
                ctx.waitTicks(10);
            }

            // --- the menu's Reset button: removes the text and draws it fresh, settings untouched
            ctx.runOnClient(mc -> mod.controller().playDemo());
            ctx.waitTicks(40);
            int beforeReset = mod.renderer().lineCount();
            int[] reset = ctx.computeOnClient(mc -> { mod.renderer().resetText(); return new int[]{mod.renderer().lineCount(), countOwn(mc)[0]}; });
            ctx.waitTicks(5);
            int afterReset = mod.renderer().lineCount();
            info("Reset: lines " + beforeReset + " -> " + reset[0] + " (own entities " + reset[1] + ") right after, " + afterReset + " a moment later");
            check(reset[1] == 0 && afterReset > 0, "Reset removes the lyric text and it comes back by itself");

            // --- a lyrics-only song from the library (No audio, silent timer)
            ctx.runOnClient(mc -> mod.library().rescan());
            SongLibrary.Entry words = mod.library().entries().stream().filter(e -> e.title().equals("Night Sky")).findFirst().orElse(null);
            check(words != null && words.noAudio(), "lyrics-only file listed with No audio");
            ctx.runOnClient(mc -> ctl.playFile(words));
            ctx.waitTicks(40);
            check(ctl.session() != null && ctl.session().kind == Session.Kind.FILE && ctl.session().lyrics.size() == 8, "lyrics-only song plays on the silent timer");
            ctx.takeScreenshot("skylyrics-11-sky-lyrics-only");

            // --- a WAV with the real sound device (volume 0, so the test is silent)
            ctx.runOnClient(mc -> mod.config().player.volume = 0);
            SongLibrary.Entry tone = mod.library().entries().stream().filter(e -> e.title().equals("Quiet Tone")).findFirst().orElse(null);
            check(tone != null && tone.playable(), "WAV song listed");
            ctx.runOnClient(mc -> ctl.playFile(tone));
            ctx.waitTicks(30);
            Session s = ctl.session();
            info("WAV: " + (s == null ? "no session" : (s.noAudioReason == null ? "audio device open" : "no audio: " + s.noAudioReason)) + " | " + ctl.debug());
            check(s != null && s.durationMs > 3000, "WAV decoded");
            long a1 = ctl.masterMs();
            ctx.waitTicks(20);
            long a2 = ctl.masterMs();
            info("audio clock advanced " + (a2 - a1) + " ms over 20 ticks");
            check(a2 > a1, "audio master clock advances");
            ctl.stop();
            ctx.waitTicks(5);
            check(mod.renderer().lineCount() == 0, "stop removes the lyrics from the sky");

            // --- Spotify without any login: one real click on "Show Spotify lyrics" (read-only, sends no commands)
            if (org.jackeyy.skylyrics.spotify.LocalMediaSession.spotifyRunning()) {
                ctx.getInput().pressKey(GLFW.GLFW_KEY_APOSTROPHE);
                ctx.waitForScreen(SkyLyricsScreen.class);
                ctx.runOnClient(mc -> { SkyMenu m = ((SkyLyricsScreen) mc.screen).menu(); m.setTab(SkyMenu.Tab.SEARCH); m.setSource(SkyMenu.Source.SPOTIFY); });
                ctx.waitTicks(2);
                ctx.takeScreenshot("skylyrics-13-spotify-panel");
                double[] spBtn = ctx.computeOnClient(mc -> {
                    SkyMenu m = ((SkyLyricsScreen) mc.screen).menu();
                    Widgets.Button b = m.button("♪  Show Spotify lyrics");
                    if (b == null) return null;
                    double[] c = m.reveal(b);
                    double sc = mc.getWindow().getGuiScale();
                    return new double[]{c[0] * sc, c[1] * sc};
                });
                check(spBtn != null, "\"Show Spotify lyrics\" button found");
                ctx.waitTicks(1);
                ctx.getInput().setCursorPos(spBtn[0], spBtn[1]);
                ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
                ctx.waitTicks(2);
                check(mod.config().sources.followSpotify, "one click follows Spotify, no login");
                Session sps = null;
                for (int i = 0; i < 60 && (sps == null || sps.kind != Session.Kind.SPOTIFY || sps.lyricsSource.startsWith("looking")); i++) {
                    ctx.waitTicks(10);
                    sps = ctl.session();
                }
                var np = ctl.lastSpotify();
                info("Spotify app: " + (np == null ? "nothing" : np.kind() + " " + np.artist() + " - " + np.title() + " @" + np.positionMs() + " ms, " + np.message()));
                info("Spotify lyrics: " + (sps == null ? "no session" : sps.kind + " " + sps.lyricsSource + ", " + (sps.lyrics == null ? 0 : sps.lyrics.size()) + " lines"));
                check(np != null && np.hasTrack(), "the Spotify app's song is read inside Minecraft");
                ctx.takeScreenshot("skylyrics-14-spotify-following");
                ctx.getInput().pressKey(GLFW.GLFW_KEY_APOSTROPHE);
                ctx.waitForScreen(null);
                ctx.waitTicks(20);
                ctx.takeScreenshot("skylyrics-15-spotify-sky");
                ctx.runOnClient(mc -> { ctl.setFollowSpotify(false); ctl.stop(); });
                ctx.waitTicks(5);
            } else {
                info("Spotify app not open: in-game Spotify step skipped");
            }

            // --- sync debug overlay
            ctx.runOnClient(mc -> { mod.config().player.syncDebug = true; ctl.playDemo(); });
            ctx.waitTicks(20);
            ctx.takeScreenshot("skylyrics-12-sync-debug");
            ctx.runOnClient(mc -> { mod.config().player.syncDebug = false; });
            check(SafeMode.problems().stream().noneMatch(p -> !p.startsWith("Poppins")), "no problems after all steps: " + SafeMode.problems());
        }
        ctx.waitForScreen(TitleScreen.class);
        ctx.waitTicks(5);
        check(mod.renderer().lineCount() == 0, "leaving the world clears the sky");
        Path errors = mod.dir().resolve("errors.log");
        try {
            info("errors.log: " + (Files.exists(errors) ? Files.readString(errors).strip() : "(none)"));
        } catch (Exception ignored) { }
        writeReport();
    }

    /** [own TextDisplays, other entities] in the client level. */
    private static int[] countOwn(Minecraft mc) {
        int own = 0, other = 0;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof Display.TextDisplay && SkyRenderer.ownsId(e.getId())) own++;
            else other++;
        }
        return new int[]{own, other};
    }

    /** Biggest apparent size of our text (entity scale / distance from the camera). */
    private static double biggestOnScreen(Minecraft mc) {
        var acc = org.jackeyy.skylyrics.client.DisplayAccess.get();
        var eye = mc.gameRenderer.getMainCamera().position();
        double best = 0;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof Display.TextDisplay) || !SkyRenderer.ownsId(e.getId())) continue;
            double d = e.position().distanceTo(eye);
            if (d > 0.5) best = Math.max(best, e.getEntityData().get(acc.scale).x() / d);
        }
        return best;
    }

    /** Test only: replace Compat's EntityCulling class field (null = hook off). Returns the old value. */
    private static Object swapHook(Object v) {
        try {
            java.lang.reflect.Field f = org.jackeyy.skylyrics.client.Compat.class.getDeclaredField("cullable");
            f.setAccessible(true);
            Object old = f.get(null);
            f.set(null, v);
            return old;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** [own entities EntityCulling marked culled, own entities]; culled is 0 without EntityCulling. */
    private static int[] countCulled(Minecraft mc) {
        int culled = 0, own = 0;
        Class<?> c = null;
        try { c = Class.forName("dev.tr7zw.entityculling.access.Cullable"); } catch (Throwable ignored) { }
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof Display.TextDisplay) || !SkyRenderer.ownsId(e.getId())) continue;
            own++;
            if (c != null && c.isInstance(e)) {
                try { if ((boolean) c.getMethod("isCulled").invoke(e)) culled++; } catch (Throwable ignored) { }
            }
        }
        return new int[]{culled, own};
    }

    /** Small helper so the server check uses an id from our range. */
    static final class SkyRendererIds { static int firstId() { return -1_900_000_000; } }

    private void writeReport() {
        try { Files.write(Path.of("skylyrics-gametest.txt"), report, StandardCharsets.UTF_8); } catch (Exception ignored) { }
    }

    private static void prepareSongs(Path songs) {
        try {
            Files.createDirectories(songs);
            StringBuilder b = new StringBuilder();
            String[] lines = {"Night sky over the town", "Every light is calling me", "Floating high above the trees",
                    "Sing it loud and sing it free", "Pink and purple in the dark", "Stars are dancing in my heart",
                    "One more time before the dawn", "Hold the moment carry on"};
            for (int i = 0; i < lines.length; i++) {
                long t = 500 + i * 2500L;
                b.append(String.format("[%02d:%02d.%02d]%s%n", t / 60000, t / 1000 % 60, t / 10 % 100, lines[i]));
            }
            Files.writeString(songs.resolve("Test Artist - Night Sky.lrc"), b.toString());
            writeWav(songs.resolve("Test - Quiet Tone.wav"), 6);
            Files.writeString(songs.resolve("Test - Quiet Tone.lrc"), "[00:00.50]tone one\n[00:02.50]tone two\n[00:04.50]tone three\n");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void writeWav(Path f, int seconds) throws Exception {
        int rate = 44100, frames = rate * seconds;
        ByteBuffer d = ByteBuffer.allocate(44 + frames * 4).order(ByteOrder.LITTLE_ENDIAN);
        d.putInt(0x46464952).putInt(36 + frames * 4).putInt(0x45564157);
        d.putInt(0x20746D66).putInt(16).putShort((short) 1).putShort((short) 2).putInt(rate).putInt(rate * 4).putShort((short) 4).putShort((short) 16);
        d.putInt(0x61746164).putInt(frames * 4);
        for (int i = 0; i < frames; i++) { short v = (short) (Math.sin(2 * Math.PI * 330 * i / rate) * 3000); d.putShort(v).putShort(v); }
        Files.write(f, d.array());
    }
}
