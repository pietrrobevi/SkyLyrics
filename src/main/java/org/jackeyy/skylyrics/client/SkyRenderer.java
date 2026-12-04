package org.jackeyy.skylyrics.client;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.core.SafeMode;
import org.jackeyy.skylyrics.layout.ColorEngine;
import org.jackeyy.skylyrics.layout.Projector;
import org.jackeyy.skylyrics.layout.SkyScene;
import org.jackeyy.skylyrics.layout.ViewFollower;
import org.jackeyy.skylyrics.lyrics.Lyrics;
import org.jackeyy.skylyrics.player.PlayerController;
import org.jackeyy.skylyrics.player.Session;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Turns {@link SkyScene} placements into client-side Display.TextDisplay entities, local only
 * (never sent to the server, removed when you leave the world). Outline and glow are extra copies.
 * Updated once per rendered frame; all motion is computed from real time, not ticks.
 */
public final class SkyRenderer {
    /** Our own entity id range (negative, far away from server ids). */
    static final int ID_BASE = -1_900_000_000;
    static final int ID_SPAN = 2_000_000;

    private final PlayerController ctl;
    private final SkyConfig cfg;
    private final SkyScene scene = new SkyScene();
    private final ViewFollower follower = new ViewFollower(380);
    private final Map<Integer, LineEntities> lines = new HashMap<>();
    private final Map<Integer, Projector.Camera> fixedCams = new HashMap<>();
    private final Map<String, Integer> widthCache = new HashMap<>();
    private String widthKey = "";
    private ClientLevel boundLevel;
    private Object boundSession;
    private Lyrics boundLyrics;
    private int nextId = 0;
    private volatile String warning;
    private long lastParticleNanos;
    private final Random rng = new Random();

    /** One lyric line = main text entity + outline / glow copies. */
    private static final class LineEntities {
        final List<Display.TextDisplay> copies = new ArrayList<>(); // drawn first
        Display.TextDisplay main;
        int layoutKey;
        // last texts handed to the entities: rebuilt only when what they show changes, so the game does not
        // re-layout the text every frame (same instance = cheap equality check in the entity data)
        TextKey mainKey, glowKey, outlineKey, haloKey, fxGlowKey;
        Component mainText, glowText, outlineText, haloText, fxGlowText;
        // effects for our own drawing (soft halo, glow, word pop, blur-in)
        final TextDraw.Fx fx = new TextDraw.Fx();
        int popWord = -1, prevWord = -1;
        long popSince, prevSince;
    }

    /** Everything a line's text depends on. */
    private record TextKey(List<String> rows, int look, int sung, int visible, long anim, int color, long fade) { }

    /** Hash of the look fields that change how text is built (fonts, styles, colours). */
    private static int lookKey(LookStyle l) {
        int h = java.util.Arrays.hashCode(l.colors);
        h = h * 31 + l.font.ordinal();
        h = h * 31 + l.colorMode.ordinal();
        h = h * 31 + (l.karaoke ? 1 : 0) + (l.effectiveBold() ? 2 : 0) + (l.italic ? 4 : 0) + (l.underline ? 8 : 0) + (l.strike ? 16 : 0)
                + (LineText.poppinsOk ? 32 : 0);
        return h;
    }

    public SkyRenderer(PlayerController ctl, SkyConfig cfg) { this.ctl = ctl; this.cfg = cfg; }

    public String warning() { return warning; }

    /** Lines currently in the sky (for the in-game test). */
    public int lineCount() { return lines.size(); }

    /** Entity ids this renderer owns: ID_BASE counting down, ID_SPAN of them. */
    public static boolean ownsId(int id) { return id <= ID_BASE && id > ID_BASE - ID_SPAN; }

    // cost of frame(), for the sync debug overlay and the in-game test
    private long costFrames, costNanos, costMax;

    /** Average and worst time spent in {@link #frame()} since the last reset, in microseconds. */
    public double avgFrameMicros() { return costFrames == 0 ? 0 : costNanos / 1000.0 / costFrames; }
    public double maxFrameMicros() { return costMax / 1000.0; }
    public long measuredFrames() { return costFrames; }
    public void resetCost() { costFrames = 0; costNanos = 0; costMax = 0; }

    /** Called every frame from the world render event. */
    public void frame() {
        long t0 = System.nanoTime();
        try { frameInner(); }
        finally {
            long d = System.nanoTime() - t0;
            if (costFrames > 1_000_000) resetCost();
            costFrames++; costNanos += d; if (d > costMax) costMax = d;
        }
    }

    private void frameInner() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level != boundLevel) { forgetAll(); boundLevel = level; }
        textDraw.clear();
        if (level == null) return;
        ctl.frame();
        Session s = ctl.session();
        if (s != boundSession || (s != null && s.lyrics != boundLyrics)) {
            removeAll();
            fixedCams.clear();
            follower.reset();
            boundSession = s;
            boundLyrics = s == null ? null : s.lyrics;
        }
        if (s == null || s.hidden || cfg.player.hideLyrics || s.lyrics.isEmpty()) { removeAll(); textDraw.clear(); return; }

        Camera cam = mc.gameRenderer.getMainCamera();
        if (!cam.isInitialized()) return;
        int ww = Math.max(1, mc.getWindow().getWidth()), wh = Math.max(1, mc.getWindow().getHeight());
        double aspect = ww / (double) wh;
        double fov = mc.options.fov().get();
        Vec3 eyeV = cam.position();
        Projector.Vec eye = new Projector.Vec(eyeV.x, eyeV.y, eyeV.z);
        long now = System.nanoTime();
        Projector.Camera live = new Projector.Camera(eye, cam.yRot(), cam.xRot(), fov, aspect);
        if (cfg.position.hasAnchor) live = live.withAngles(cfg.position.anchorYaw, cfg.position.anchorPitch);
        Projector.Camera smooth = live;
        if (cfg.position.follow == SkyConfig.Follow.SMOOTH) {
            double[] a = follower.update(live.yawDeg(), live.pitchDeg(), now);
            smooth = live.withAngles(a[0], a[1]);
        }

        checkWidthCache();
        List<SkyScene.Placement> placements = scene.compose(s.lyrics, ctl.lyricMs(), s.seed, cfg, this::measure, aspect, ctl.audioLevel());
        alive.clear();
        int blocked = 0;
        LookStyle look = cfg.look;
        frameLookKey = lookKey(look);
        frameOpaque = Compat.shaderPackInUse();
        frameSeeThrough = cfg.position.throughTerrain && !frameOpaque;
        frameSky = frameOpaque ? skyColor(level, eyeV) : 0;
        // Shader packs draw entities in their own pipeline: leave the text to the game there.
        frameOwnDraw = ownDrawOn && !frameOpaque && !textDraw.failed();
        textDraw.begin(eyeV, cam.yRot(), cam.xRot());
        DisplayAccess acc = DisplayAccess.get();
        currentIndex = -1;
        for (SkyScene.Placement p : placements) {
            alive.add(p.index());
            if (p.current()) currentIndex = p.index();
            Projector.Camera camUsed = switch (cfg.position.follow) {
                case FIXED -> fixedCamera(p, live);
                case SMOOTH -> smooth;
                case AHEAD -> live;
            };
            double dist = cfg.position.distance;
            Projector.Vec pos = Projector.screenToWorld(p.cx(), p.cy(), dist, camUsed);
            // the layout already chose the size on screen (distance included, see SkyScene.distanceSizeFactor)
            double scale = Projector.scaleForRowFraction(p.rowFrac() * p.scale(), pos.sub(eye).length(), fov);
            // a line inside a chunk section the game won't draw: pull it closer along the same ray (same apparent size)
            double[] fixedPos = visibleSpot(level, eye, pos, scale);
            if (fixedPos == null) blocked++;
            else { pos = new Projector.Vec(fixedPos[0], fixedPos[1], fixedPos[2]); scale = fixedPos[3]; }
            draw(level, acc, p, look, pos, eye, scale);
        }
        // remove lines that are gone
        Iterator<Map.Entry<Integer, LineEntities>> it = lines.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, LineEntities> e = it.next();
            if (!alive.contains(e.getKey())) { discard(level, e.getValue()); it.remove(); fixedCams.remove(e.getKey()); }
        }
        warning = blocked > 0 ? "Some lyric lines are hidden by the world here (unloaded or culled chunks). Try a shorter distance." : null;
        if (look.particles != LookStyle.Particles.NONE) SafeMode.run(SafeMode.Part.PARTICLES, () -> particles(level, placements, look, now));
    }

    private static final double[][] DIRS_8 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {0.7, 0.7}, {-0.7, 0.7}, {0.7, -0.7}, {-0.7, -0.7}};
    private static final double[][] DIRS_4 = {{0.7, 0.7}, {-0.7, 0.7}, {0.7, -0.7}, {-0.7, -0.7}};
    private int frameLookKey;
    /**
     * Draw the text ourselves, right after the world (see {@link TextDraw}), instead of letting the game draw the
     * entities. Switched off for the in-game before/after test, and by itself if drawing ever fails.
     */
    public static volatile boolean ownDrawOn = true;
    /** This frame: the text is drawn by {@link TextDraw}, the entities carry no text. */
    private boolean frameOwnDraw;
    private final TextDraw textDraw = new TextDraw();
    public TextDraw textDraw() { return textDraw; }
    private boolean frameSeeThrough;
    /** Shader pack on: no partly transparent text (packs draw clouds over it); fade toward the sky colour instead. */
    private boolean frameOpaque;
    private int frameSky;

    /** How much of a colour is left at this alpha, in 1/16 steps, and the key part for the text cache. */
    private static double keep(double alpha) { return Math.round(Math.max(0, Math.min(1, alpha)) * 16) / 16.0; }
    private long fadeKey(double alpha) { return frameOpaque ? ((long) frameSky << 8) | Math.round(keep(alpha) * 16) : -1; }

    /** Why "Visible through terrain" is not used right now (null when it is used or switched off). */
    public String seeThroughNote() {
        return cfg.position.throughTerrain && Compat.shaderPackInUse()
                ? "Shader pack on: lyrics don't show through terrain (shader packs would draw clouds over them)" : null;
    }
    private final java.util.Set<Integer> alive = new java.util.HashSet<>();

    /** The game's sky colour here, rounded (so the text cache isn't rebuilt for tiny changes). */
    private static int skyColor(ClientLevel level, Vec3 at) {
        try {
            Integer c = level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_COLOR, at);
            return c == null ? 0x101830 : c & 0xF8F8F8;
        } catch (Throwable t) {
            return 0x101830;
        }
    }

    /**
     * Fixed follow: a line that is not sung yet travels with you (in front of your view), and is dropped into the
     * world where you are at the moment it starts. So walking never leaves the coming lines behind you, and the line
     * being sung always appears in front of you. Uses the live camera (with "Place here" angles when set).
     */
    private Projector.Camera fixedCamera(SkyScene.Placement p, Projector.Camera live) {
        Projector.Camera frozen = fixedCams.get(p.index());
        if (frozen != null) return frozen;
        if (!p.current() && p.role() > 0) return live; // coming line: not placed yet
        fixedCams.put(p.index(), live);
        return live;
    }

    private int currentIndex = -1;

    /** The line being sung right now, or -1 (for the in-game test). */
    public int currentIndex() { return currentIndex; }

    /** Where a line's main text is in the world, or null (for the in-game test). */
    public Vec3 linePos(int index) {
        LineEntities le = lines.get(index);
        return le == null || le.main == null ? null : le.main.position();
    }

    /** Fixed follow: lines already dropped into the world (for the in-game test). */
    public int fixedLineCount() { return fixedCams.size(); }

    private double[] visibleSpot(ClientLevel level, Projector.Vec eye, Projector.Vec pos, double scale) {
        Minecraft mc = Minecraft.getInstance();
        double[] factors = {1.0, 0.75, 0.55, 0.4, 0.28, 0.2};
        for (double f : factors) {
            Projector.Vec q = eye.add(pos.sub(eye).mul(f));
            BlockPos bp = BlockPos.containing(q.x(), q.y(), q.z());
            if (level.isOutsideBuildHeight(bp.getY()) || mc.levelRenderer.isSectionCompiledAndVisible(bp)) {
                return new double[]{q.x(), q.y(), q.z(), scale * f}; // closer and smaller: looks the same
            }
        }
        return null;
    }

    private void draw(ClientLevel level, DisplayAccess acc, SkyScene.Placement p, LookStyle look, Projector.Vec pos, Projector.Vec eye, double scale) {
        int outlineCopies = switch (look.outline) { case NONE -> 0; case THIN -> 4; case THICK -> 8; };
        int glowCopies = look.glow ? 2 : 0;
        int key = outlineCopies * 10 + glowCopies;
        LineEntities le = lines.get(p.index());
        if (le == null || le.layoutKey != key || le.main == null || le.main.isRemoved()) {
            if (le != null) discard(level, le);
            le = new LineEntities();
            le.layoutKey = key;
            for (int i = 0; i < glowCopies + outlineCopies; i++) le.copies.add(spawn(level, acc));
            le.main = spawn(level, acc);
            lines.put(p.index(), le);
        }
        long t = ctl.lyricMs();
        double alpha = p.alpha();
        float roll = (float) Math.toRadians(-p.tiltDeg());
        Quaternionf rot = new Quaternionf().rotationZ(roll);
        int rows = p.rows().size();
        // TextDisplay draws text with its bottom centre at the origin: shift so the line turns around its centre
        double blockH = (rows * 9 + 1) * 0.025;
        Vector3f centre = rot.transform(new Vector3f(0, (float) (scale * blockH / 2), 0)).negate();

        boolean empty = alpha < 0.1;
        int lk = frameLookKey;
        int letters = LineText.letters(p.rows());
        int visN = empty ? -1 : p.visibleFrac() >= 1 ? letters : (int) Math.ceil(p.visibleFrac() * letters);
        // quarter-letter steps: the karaoke colour slides smoothly across the letter being sung
        int sungN = (int) Math.round((look.karaoke ? p.sung() : 1) * letters * 4);
        // animated colour modes change with time / music level: rebuild at most 20 times a second
        long anim = switch (look.colorMode) {
            case RAINBOW -> t / 50;
            case PULSE -> t / 50 * 32 + (int) Math.round(ctl.audioLevel() * 20);
            default -> 0;
        };
        TextKey mk = new TextKey(p.rows(), lk, sungN, visN, anim, 0, fadeKey(alpha));
        if (!mk.equals(le.mainKey)) {
            le.mainKey = mk;
            le.mainText = empty ? Component.empty() : LineText.build(p.rows(), look, look.karaoke ? p.sung() : 1, p.visibleFrac(), t, ctl.audioLevel(),
                    frameSky, frameOpaque ? keep(alpha) : 1);
        }
        Component main = le.mainText;
        byte flags = 0;
        if (look.shadow) flags |= Display.TextDisplay.FLAG_SHADOW;
        if (frameSeeThrough) flags |= Display.TextDisplay.FLAG_SEE_THROUGH;
        if (cfg.position.align == SkyConfig.Align.LEFT) flags |= Display.TextDisplay.FLAG_ALIGN_LEFT;
        if (cfg.position.align == SkyConfig.Align.RIGHT) flags |= Display.TextDisplay.FLAG_ALIGN_RIGHT;
        int bg = 0;
        if (look.backdrop != LookStyle.Backdrop.NONE && !empty) {
            double ba = look.backdrop == LookStyle.Backdrop.SOFT ? 0.32 : 0.68;
            bg = ((int) Math.round(ba * alpha * 255) << 24) | (look.colors[LookStyle.BACKDROP] & 0xFFFFFF);
        }
        // main text is queued after its copies (below), so it is drawn on top of them
        int ci = 0;
        double px = 0.025 * scale; // one font pixel in blocks
        // See-through text is sorted glyph by glyph by distance, so a copy must sit far enough behind the main text
        // that its sideways offset (outline) or bigger size (glow) can never make one of its glyphs count as nearer.
        // Measured in game: 0.2% alone let outlines cover big or off-centre lines. Still < 1% of the distance.
        double dist = Math.max(1, pos.sub(eye).length());
        double halfW = 0;
        for (String row : p.rows()) halfW = Math.max(halfW, measure(row));
        halfW = Math.max(halfW * px / 2, scale * blockH / 2);
        // glow layers: bigger, faint, glow colour
        for (int g = 0; g < glowCopies; g++) {
            double grow = 1.0 + 0.05 * (g + 1);
            double ga = alpha * (look.glowStrength / 100.0) * (g == 0 ? 0.45 : 0.25);
            boolean none = ga < 0.1 || empty;
            TextKey gk = new TextKey(p.rows(), lk, 0, none ? -1 : visN, 0, look.colors[LookStyle.GLOW], fadeKey(ga));
            if (!gk.equals(le.glowKey)) {
                le.glowKey = gk;
                le.glowText = none ? Component.empty() : LineText.solid(p.rows(), look,
                        frameOpaque ? ColorEngine.lerp(frameSky, look.colors[LookStyle.GLOW], keep(ga)) : look.colors[LookStyle.GLOW], p.visibleFrac());
            }
            Component c = le.glowText;
            Vector3f gc = rot.transform(new Vector3f(0, (float) (scale * grow * blockH / 2), 0)).negate();
            double glowBehind = 0.004 * (g + 2) + 1.5 * (grow - 1) * halfW / dist;
            curFx = null; queueThis = false; // our own drawing makes a real soft glow instead of bigger copies
            apply(le.copies.get(ci++), acc, pos, eye, glowBehind, scale * grow, rot, gc, 0, 0, c, frameOpaque ? 1 : ga, (byte) (flags & ~Display.TextDisplay.FLAG_SHADOW), 0);
            queueThis = true;
        }
        // outline copies: offset in the text plane, slightly behind the main line
        double off = (look.outline == LookStyle.Outline.THICK ? 1.1 : 0.6) * px;
        double outlineBehind = 0.002 + 2.5 * off / dist;
        double[][] dirs = outlineCopies == 8 ? DIRS_8 : DIRS_4;
        if (outlineCopies > 0) {
            TextKey ok = new TextKey(p.rows(), lk, 0, visN, 0, look.colors[LookStyle.OUTLINE], fadeKey(alpha));
            if (!ok.equals(le.outlineKey)) {
                le.outlineKey = ok;
                le.outlineText = empty ? Component.empty() : LineText.solid(p.rows(), look,
                        frameOpaque ? ColorEngine.lerp(frameSky, look.colors[LookStyle.OUTLINE], keep(alpha)) : look.colors[LookStyle.OUTLINE], p.visibleFrac());
            }
        }
        curFx = frameOwnDraw ? effects(le, p, look, alpha, visN, lk, empty) : null;
        for (int o = 0; o < outlineCopies; o++) {
            Component c = le.outlineText;
            Vector3f d = rot.transform(new Vector3f((float) (dirs[o][0] * off), (float) (dirs[o][1] * off), 0));
            apply(le.copies.get(ci++), acc, pos, eye, outlineBehind, scale, rot, centre, d.x, d.y, c, frameOpaque ? 1 : alpha, (byte) (flags & ~Display.TextDisplay.FLAG_SHADOW), 0);
        }
        apply(le.main, acc, pos, eye, 0, scale, rot, centre, 0, 0, main, frameOpaque ? 1 : alpha, flags, bg);
        curFx = null;
    }

    /** Effects of this line for the layers queued next (null = none). */
    private TextDraw.Fx curFx;
    private boolean queueThis = true;

    /** Soft halo, real glow, blur-in and word pop for our own drawing. */
    private TextDraw.Fx effects(LineEntities le, SkyScene.Placement p, LookStyle look, double alpha, int visN, int lk, boolean empty) {
        TextDraw.Fx fx = le.fx;
        fx.reset();
        if (empty) return fx;
        if (look.softHalo) {
            TextKey hk = new TextKey(p.rows(), lk, 0, visN, 0, look.colors[LookStyle.OUTLINE], -1);
            if (!hk.equals(le.haloKey)) { le.haloKey = hk; le.haloText = LineText.solid(p.rows(), look, look.colors[LookStyle.OUTLINE], p.visibleFrac()); }
            fx.haloText = le.haloText;
            fx.haloA = (float) alpha;
        }
        if (look.glow && look.glowStrength > 0) {
            TextKey gk = new TextKey(p.rows(), lk, 0, visN, 0, look.colors[LookStyle.GLOW], -1);
            if (!gk.equals(le.fxGlowKey)) { le.fxGlowKey = gk; le.fxGlowText = LineText.solid(p.rows(), look, look.colors[LookStyle.GLOW], p.visibleFrac()); }
            fx.glowText = le.fxGlowText;
            fx.glowA = (float) (alpha * look.glowStrength / 100.0);
        }
        if (look.blurIn) fx.blur = (float) Math.max(0, Math.min(1, 1 - p.appear()));
        // word pop: the word holding the letter being sung, eased in; the previous one eases back down
        long now = System.nanoTime();
        int word = -1;
        int letters = LineText.letters(p.rows());
        if (look.wordPop && p.current() && p.sung() > 0 && p.sung() < 1 && letters > 0) {
            word = wordAt(p.rows(), (int) Math.floor(p.sung() * letters));
        }
        if (word != le.popWord) {
            if (le.popWord >= 0) { le.prevWord = le.popWord; le.prevSince = now; }
            le.popWord = word; le.popSince = now;
        }
        if (le.popWord >= 0) {
            double in = Math.min(1, (now - le.popSince) / 120e6);
            addPop(fx, p.rows(), le.popWord, (float) (1 - (1 - in) * (1 - in) * (1 - in)));
        }
        if (le.prevWord >= 0) {
            double out = Math.min(1, (now - le.prevSince) / 220e6);
            if (out >= 1) le.prevWord = -1;
            else addPop(fx, p.rows(), le.prevWord, (float) (1 - out * out * (3 - 2 * out)));
        }
        return fx;
    }

    /** Index of the word (counted over all rows) that holds letter {@code letter} (spaces not counted). */
    static int wordAt(List<String> rows, int letter) {
        int li = 0, w = -1;
        for (String row : rows) {
            boolean inWord = false;
            for (int i = 0; i < row.length(); i++) {
                if (row.charAt(i) == ' ') { inWord = false; continue; }
                if (!inWord) { w++; inWord = true; }
                if (li == letter) return w;
                li++;
            }
        }
        return -1;
    }

    /** Letter range [start, end) of word {@code word}. */
    static int[] wordRange(List<String> rows, int word) {
        int li = 0, w = -1, start = -1;
        for (String row : rows) {
            boolean inWord = false;
            for (int i = 0; i <= row.length(); i++) {
                boolean letter = i < row.length() && row.charAt(i) != ' ';
                if (letter && !inWord) { w++; inWord = true; if (w == word) start = li; }
                if (!letter && inWord) { inWord = false; if (w == word) return new int[]{start, li}; }
                if (letter) li++;
            }
        }
        return null;
    }

    private static void addPop(TextDraw.Fx fx, List<String> rows, int word, float amount) {
        if (amount < 0.01f) return;
        int[] r = wordRange(rows, word);
        if (r != null) fx.addPop(r[0], r[1], amount);
    }

    /**
     * @param behind fraction to push the copy further away along the view ray (keeps apparent size)
     */
    private void apply(Display.TextDisplay e, DisplayAccess acc, Projector.Vec pos, Projector.Vec eye, double behind, double scale,
                       Quaternionf rot, Vector3f centre, double dx, double dy, Component text, double alpha, byte flags, int bg) {
        Projector.Vec p = behind == 0 ? pos : eye.add(pos.sub(eye).mul(1 + behind));
        double s = scale * (1 + behind);
        var data = e.getEntityData();
        if (frameOwnDraw && queueThis) {
            float a = (float) Math.max(26 / 255.0, Math.min(1, alpha));
            textDraw.add(text, p.x(), p.y(), p.z(), (float) s, centre.x * (float) (1 + behind) + (float) dx,
                    centre.y * (float) (1 + behind) + (float) dy, rot, (int) Math.round(a * 255), flags, bg,
                    behind == 0 && dx == 0 && dy == 0, curFx);
        }
        if (frameOwnDraw) {
            text = EMPTY; // the game draws nothing for this entity, we do
            bg = 0;
        }
        data.set(acc.text, text);
        data.set(acc.scale, new Vector3f((float) s, (float) s, (float) s));
        data.set(acc.translation, new Vector3f(centre.x * (float) (1 + behind) + (float) dx, centre.y * (float) (1 + behind) + (float) dy, 0));
        data.set(acc.leftRotation, new Quaternionf(rot));
        int a = (int) Math.round(Math.max(0, Math.min(1, alpha)) * 255);
        data.set(acc.textOpacity, (byte) Math.max(26, a));
        data.set(acc.styleFlags, flags);
        data.set(acc.background, bg);
        float range = (float) Math.max(1.0, (cfg.position.distance + 24) / 64.0 * 1.5);
        data.set(acc.viewRange, range);
        e.setPos(p.x(), p.y(), p.z());
        e.setOldPosAndRot();
        e.tick(); // refresh the render state now instead of on the next game tick
        if (frameSeeThrough) Compat.keepVisible(e);
    }

    private static final Component EMPTY = Component.empty();

    private Display.TextDisplay spawn(ClientLevel level, DisplayAccess acc) {
        Display.TextDisplay e = new Display.TextDisplay(EntityType.TEXT_DISPLAY, level);
        e.setId(ID_BASE - (nextId++ % ID_SPAN));
        e.setNoGravity(true);
        var data = e.getEntityData();
        data.set(acc.billboard, (byte) Display.BillboardConstraints.CENTER.ordinal());
        data.set(acc.brightness, Brightness.FULL_BRIGHT.pack());
        data.set(acc.interpDuration, 0);
        data.set(acc.posRotDuration, 0);
        data.set(acc.lineWidth, 4000);
        data.set(acc.background, 0);
        data.set(acc.rightRotation, new Quaternionf());
        Minecraft mc = Minecraft.getInstance();
        Vec3 c = mc.gameRenderer.getMainCamera().position();
        e.setPos(c.x, c.y + 30, c.z);
        e.setOldPosAndRot();
        level.addEntity(e);
        if (level.getEntity(e.getId()) != e) {
            warning = "This world did not accept Sky Lyrics' local text displays, so lyrics can't be shown here.";
        }
        return e;
    }

    private void discard(ClientLevel level, LineEntities le) {
        for (Display.TextDisplay d : le.copies) remove(level, d);
        if (le.main != null) remove(level, le.main);
    }

    private static void remove(ClientLevel level, Entity e) {
        try {
            if (level != null && level.getEntity(e.getId()) == e) level.removeEntity(e.getId(), Entity.RemovalReason.DISCARDED);
            else e.discard();
        } catch (Throwable ignored) { }
    }

    public void removeAll() {
        ClientLevel level = boundLevel;
        for (LineEntities le : lines.values()) discard(level, le);
        lines.clear();
    }

    /**
     * The menu's Reset button: removes every lyric text entity and forgets all cached text, sizes and Fixed
     * placements, so the next frame builds the lyrics from scratch. Settings and the playing song are not touched.
     */
    public void resetText() {
        removeAll();
        fixedCams.clear();
        follower.reset();
        widthCache.clear();
        widthKey = "";
        scene.clearCaches();
        warning = null;
    }

    /** Leaving the world: the entities die with the level, just forget them. */
    public void forgetAll() {
        lines.clear();
        fixedCams.clear();
        follower.reset();
        boundSession = null;
    }

    // ------------------------------------------------------------------ measuring
    private void checkWidthCache() {
        String k = cfg.look.font + "|" + cfg.look.bold + "|" + LineText.poppinsOk + "|" + cfg.look.italic;
        if (!k.equals(widthKey) || widthCache.size() > 4000) { widthCache.clear(); widthKey = k; }
    }

    private double measure(String row) {
        return widthCache.computeIfAbsent(row, r -> {
            Style st = LineText.baseStyle(cfg.look);
            return Minecraft.getInstance().font.width(Component.literal(r).withStyle(st));
        });
    }

    // ------------------------------------------------------------------ particles
    private void particles(ClientLevel level, List<SkyScene.Placement> placements, LookStyle look, long now) {
        if (now - lastParticleNanos < 90_000_000L) return;
        lastParticleNanos = now;
        SkyScene.Placement cur = null;
        for (SkyScene.Placement p : placements) if (p.current()) cur = p;
        if (cur == null) return;
        LineEntities le = lines.get(cur.index());
        if (le == null || le.main == null) return;
        Vec3 c = le.main.position();
        double spread = cfg.position.distance * 0.12 * cfg.position.sizePercent / 200.0;
        ParticleOptions type = switch (look.particles) {
            case SPARKLES -> ParticleTypes.END_ROD;
            case NOTES -> ParticleTypes.NOTE;
            case EMBERS -> ParticleTypes.SMALL_FLAME;
            case SNOW -> ParticleTypes.SNOWFLAKE;
            default -> ParticleTypes.WITCH;
        };
        for (int i = 0; i < 2; i++) {
            double x = c.x + (rng.nextDouble() - 0.5) * spread * 2;
            double y = c.y + (rng.nextDouble() - 0.3) * spread * 0.6;
            double z = c.z + (rng.nextDouble() - 0.5) * spread * 2;
            double vy = look.particles == LookStyle.Particles.SNOW ? -0.03 : 0.02;
            level.addParticle(type, true, true, x, y, z, look.particles == LookStyle.Particles.NOTES ? rng.nextDouble() : 0, vy, 0);
        }
    }

    /** Used by the menu preview colours too. */
    static int tint(int rgb, double a) { return ColorEngine.scale(rgb, a); }
}
