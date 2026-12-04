package org.jackeyy.skylyrics.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Display;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws the lyric text displays ourselves, with exactly the maths of the game's own text display renderer, but at a
 * better moment, and with effects the game can't do:
 * <ul>
 *   <li><b>See-through text</b> is drawn after water and other see-through blocks. The game draws entities before
 *   water, and see-through text can't block anything, so water used to paint over the lyrics (bluish, dull).</li>
 *   <li>It uses the camera of the frame being drawn. The game takes the entities' state for a frame before Sky
 *   Lyrics can move them, so text locked to the view trailed one frame behind the camera and looked jittery.</li>
 *   <li>Effects ({@link Fx}): a soft halo, a real soft glow, a blur-in as lines appear, and the word being sung
 *   lifting a little ("word pop").</li>
 * </ul>
 * The text display entities still exist in the world (carrying no text while this runs). If drawing here ever
 * fails, it switches itself off and the game draws the entities as before.
 */
public final class TextDraw {
    private static final int FULL_BRIGHT = 0xF000F0;
    /** Improved Transparency: everything drawn at 1/16 of its distance (40 blocks becomes 2.5), same size on screen. */
    private static final float NEAR = 1 / 16f;
    /** The text shader throws away anything fainter than 0.1, so soft effects are built from many 0.1 copies. */
    private static final int MIN_ALPHA = 26;
    /** Word pop: how much bigger (fraction) and how far up (font pixels) the sung word goes. */
    private static final float POP_GROW = 0.08f, POP_LIFT = 1.4f;
    private static final float[][] RING = new float[16][];
    static {
        for (int i = 0; i < 16; i++) {
            double a = Math.PI * 2 * i / 16;
            RING[i] = new float[]{(float) Math.cos(a), (float) Math.sin(a)};
        }
    }

    /** Effects of one lyric line, shared by its layers. */
    public static final class Fx {
        Component haloText, glowText;
        float haloA, glowA, blur;
        int pops;
        final int[] popStart = new int[2], popEnd = new int[2];
        final float[] popAmt = new float[2];

        void reset() { haloText = null; glowText = null; haloA = 0; glowA = 0; blur = 0; pops = 0; }

        void addPop(int start, int end, float amount) {
            if (pops >= 2 || end <= start) return;
            popStart[pops] = start; popEnd[pops] = end; popAmt[pops] = amount; pops++;
        }

        /** How much the letter at this index pops (0 = not at all). */
        float popOf(int letter) {
            for (int i = 0; i < pops; i++) if (letter >= popStart[i] && letter < popEnd[i]) return popAmt[i];
            return 0;
        }
    }

    private static final class Layer {
        Component text;
        double x, y, z;
        float scale, tx, ty;
        final Quaternionf rot = new Quaternionf();
        int alpha, bg;
        byte flags;
        boolean main;
        Fx fx;
    }

    /** Rows of a text, their widths, and the letter index each row starts at (spaces not counted). */
    private record Lines(List<FormattedCharSequence> lines, int[] widths, int[] letterStart, int maxW) { }

    private final List<Layer> queue = new ArrayList<>();
    private final List<Layer> pool = new ArrayList<>();
    private final Map<Component, Lines> lineCache = new IdentityHashMap<>();
    private double camX, camY, camZ;
    private final Quaternionf billboard = new Quaternionf();
    private volatile boolean failed;
    private int drawnLast;
    private final Matrix4f m = new Matrix4f(), m2 = new Matrix4f();

    public boolean failed() { return failed; }

    private long costNanos, costFrames;
    /** Average time spent drawing the text per frame since the last reset, in microseconds. */
    public double avgMicros() { return costFrames == 0 ? 0 : costNanos / 1000.0 / costFrames; }
    public void resetCost() { costNanos = 0; costFrames = 0; }

    /** Layers drawn in the last frame (for the in-game test). */
    public int drawnLastFrame() { return drawnLast; }

    void clear() {
        pool.addAll(queue);
        queue.clear();
    }

    /** Called once per frame before {@link #add}: the camera this frame is drawn with. */
    void begin(Vec3 cam, float yaw, float pitch) {
        clear();
        camX = cam.x; camY = cam.y; camZ = cam.z;
        // the CENTER billboard of the game's display renderer
        billboard.rotationYXZ((float) (-Math.PI / 180.0) * (yaw - 180f), (float) (Math.PI / 180.0) * -pitch, 0f);
    }

    void add(Component text, double x, double y, double z, float scale, float tx, float ty, Quaternionf rot, int alpha, byte flags, int bg,
             boolean main, Fx fx) {
        if (text == null) return;
        Layer l = pool.isEmpty() ? new Layer() : pool.remove(pool.size() - 1);
        l.text = text; l.x = x; l.y = y; l.z = z; l.scale = scale; l.tx = tx; l.ty = ty; l.rot.set(rot);
        l.alpha = Math.max(MIN_ALPHA, Math.min(255, alpha)); l.flags = flags; l.bg = bg; l.main = main; l.fx = fx;
        queue.add(l);
    }

    /**
     * Draws the queued layers whose see-through flag matches: see-through ones after water (end of the main pass),
     * normal ones before water (so they hide behind terrain and water like any object).
     */
    public void draw(Matrix4fc base, boolean seeThrough) {
        if (failed || queue.isEmpty()) { if (seeThrough) drawnLast = 0; return; }
        long t0 = System.nanoTime();
        try {
            Minecraft mc = Minecraft.getInstance();
            Font font = mc.font;
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            int n = 0;
            // "Improved Transparency" mixes water in later by depth, ignoring draw order. There the text is drawn
            // scaled toward the camera (looks identical on screen) as normal depth-writing text, so it is always
            // the nearest thing and nothing is mixed over it.
            boolean near = seeThrough && Minecraft.useShaderTransparency();
            // near mode: copies and soft effects first without depth, then the main text with depth (no depth fights)
            for (int pass = near ? 0 : 1; pass < 2; pass++) {
                boolean copiesOnly = near && pass == 0;
                for (Layer l : queue) {
                    boolean st = (l.flags & Display.TextDisplay.FLAG_SEE_THROUGH) != 0;
                    if (st != seeThrough) continue;
                    Font.DisplayMode mode = st ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.POLYGON_OFFSET;
                    // soft effects of a main layer, always without depth and behind everything of the line
                    if (l.main && l.fx != null && (!near || copiesOnly)) effects(font, buffers, base, l, near, mode);
                    if (near && l.main == copiesOnly) continue;
                    Font.DisplayMode own = near && l.main ? Font.DisplayMode.POLYGON_OFFSET : mode;
                    Lines lines = lines(font, l.text);
                    if (lines.maxW == 0 && l.bg == 0) continue;
                    place(m, base, l, lines, near, 0);
                    if (l.bg != 0) {
                        int h = lines.lines.size() * 10 - 1;
                        VertexConsumer vc = buffers.getBuffer(own == Font.DisplayMode.SEE_THROUGH ? RenderTypes.textBackgroundSeeThrough() : RenderTypes.textBackground());
                        vc.addVertex(m, -1f, -1f, 0f).setColor(l.bg).setLight(FULL_BRIGHT);
                        vc.addVertex(m, -1f, h, 0f).setColor(l.bg).setLight(FULL_BRIGHT);
                        vc.addVertex(m, lines.maxW, h, 0f).setColor(l.bg).setLight(FULL_BRIGHT);
                        vc.addVertex(m, lines.maxW, -1f, 0f).setColor(l.bg).setLight(FULL_BRIGHT);
                    }
                    text(font, buffers, l, lines, l.alpha, (l.flags & Display.TextDisplay.FLAG_SHADOW) != 0, own, 0, 0);
                    n++;
                }
                buffers.endBatch();
            }
            if (seeThrough || n > 0) drawnLast = n;
            if (lineCache.size() > 512) lineCache.clear();
            costNanos += System.nanoTime() - t0;
            if (seeThrough) costFrames++;
        } catch (Throwable t) {
            failed = true; // the game draws the entities from the next frame on
            org.jackeyy.skylyrics.core.SafeMode.problem("Sky text drawing switched to the game's own: " + t);
        }
    }

    /**
     * Soft glow, soft halo and blur-in for one line: rings of faint copies around the letters. Each ring sits a bit
     * further away along the view ray (same size on screen), so see-through sorting always puts it behind the text.
     */
    private void effects(Font font, MultiBufferSource buffers, Matrix4fc base, Layer l, boolean near, Font.DisplayMode mode) {
        Fx fx = l.fx;
        double dist = Math.max(1, Math.sqrt(sq(l.x - camX) + sq(l.y - camY) + sq(l.z - camZ)));
        double px = 0.025 * l.scale; // one font pixel in blocks
        if (fx.glowText != null && fx.glowA > 0.02f) {
            Lines g = lines(font, fx.glowText);
            // two tight rings of 16 faint copies: dense near the letters, thinning out (each copy is at the 10% floor)
            float behind = (float) (0.012 + 3.0 * (2.6 + 2.6) * px / dist);
            place(m, base, l, g, near, behind);
            ring(font, buffers, l, g, MIN_ALPHA, mode, 1.3f, fx.glowA > 0.2f ? 16 : 8);
            if (fx.glowA > 0.35f) ring(font, buffers, l, g, MIN_ALPHA, mode, 2.6f, 16);
        }
        if (fx.haloText != null && fx.haloA > 0.12f) {
            Lines h = lines(font, fx.haloText);
            float behind = (float) (0.006 + 3.0 * (2.6 + 2.2) * px / dist);
            place(m, base, l, h, near, behind);
            ring(font, buffers, l, h, MIN_ALPHA, mode, 1.1f, 8);
            if (fx.haloA > 0.7f) ring(font, buffers, l, h, MIN_ALPHA, mode, 2.2f, 8);
        }
        // blur-in: a small soft bloom of the text's own colours that shrinks away as the line comes into focus
        // (kept tight: wider rings of separate copies look like a double image, not a blur)
        if (fx.blur > 0.04f && l.alpha >= 60) {
            Lines t = lines(font, l.text);
            float behind = (float) (0.004 + 3.0 * (2.6 + 1.6) * px / dist);
            place(m, base, l, t, near, behind);
            ring(font, buffers, l, t, MIN_ALPHA, mode, 1.6f * fx.blur, l.alpha >= 150 ? 8 : 4);
        }
    }

    private void ring(Font font, MultiBufferSource buffers, Layer l, Lines lines, int alpha, Font.DisplayMode mode, float r, int count) {
        int step = 16 / count;
        Fx fx = l.fx;
        boolean left = (l.flags & Display.TextDisplay.FLAG_ALIGN_LEFT) != 0;
        boolean right = (l.flags & Display.TextDisplay.FLAG_ALIGN_RIGHT) != 0;
        float y = 0;
        for (int row = 0; row < lines.lines.size(); row++, y += 10) {
            if (fx != null && fx.pops > 0 && popsIn(fx, lines, row)) {
                // rows with a popped word: the slow path, piece by piece
                for (int i = 0; i < 16; i += step) {
                    int w = lines.widths[row];
                    float x = (left ? 0 : right ? lines.maxW - w : lines.maxW / 2f - w / 2f) + RING[i][0] * r;
                    popped(font, buffers, lines.lines.get(row), lines.letterStart[row], fx, x, y + RING[i][1] * r, alpha << 24 | 0xFFFFFF, false, mode);
                }
                continue;
            }
            // lay the row out once, then only move it for each copy
            int w = lines.widths[row];
            float x = left ? 0 : right ? lines.maxW - w : lines.maxW / 2f - w / 2f;
            Font.PreparedText pt = font.prepareText(lines.lines.get(row), x, y, alpha << 24 | 0xFFFFFF, false, false, 0);
            for (int i = 0; i < 16; i += step) {
                m2.set(m).translate(RING[i][0] * r, RING[i][1] * r, 0f);
                pt.visit(Font.GlyphVisitor.forMultiBufferSource(buffers, m2, mode, FULL_BRIGHT));
            }
        }
    }

    /** The matrix of the game's text display renderer, optionally pushed {@code behind} further along the view ray. */
    private void place(Matrix4f out, Matrix4fc base, Layer l, Lines lines, boolean near, float behind) {
        float k = 1 + behind;
        int h = lines.lines.size() * 10 - 1;
        out.set(base);
        if (near) out.scale(NEAR);
        out.translate((float) (l.x - camX) * k, (float) (l.y - camY) * k, (float) (l.z - camZ) * k)
                .rotate(billboard)
                .translate(l.tx * k, l.ty * k, 0f).rotate(l.rot).scale(l.scale * k)
                .rotate((float) Math.PI, 0f, 1f, 0f)
                .scale(-0.025f, -0.025f, -0.025f)
                .translate(1f - lines.maxW / 2f, -h, 0f);
    }

    /** All rows of a layer with matrix {@link #m}, shifted by (dx, dy) font pixels, with the word pop applied. */
    private void text(Font font, MultiBufferSource buffers, Layer l, Lines lines, int alpha, boolean shadow, Font.DisplayMode mode, float dx, float dy) {
        boolean left = (l.flags & Display.TextDisplay.FLAG_ALIGN_LEFT) != 0;
        boolean right = (l.flags & Display.TextDisplay.FLAG_ALIGN_RIGHT) != 0;
        int color = alpha << 24 | 0xFFFFFF;
        Fx fx = l.fx;
        float y = dy;
        for (int i = 0; i < lines.lines.size(); i++) {
            int w = lines.widths[i];
            float x = (left ? 0 : right ? lines.maxW - w : lines.maxW / 2f - w / 2f) + dx;
            FormattedCharSequence row = lines.lines.get(i);
            if (fx == null || fx.pops == 0 || !popsIn(fx, lines, i)) {
                font.drawInBatch(row, x, y, color, shadow, m, buffers, mode, 0, FULL_BRIGHT);
            } else {
                popped(font, buffers, row, lines.letterStart[i], fx, x, y, color, shadow, mode);
            }
            y += 10;
        }
    }

    private static boolean popsIn(Fx fx, Lines lines, int row) {
        int from = lines.letterStart[row];
        int to = row + 1 < lines.letterStart.length ? lines.letterStart[row + 1] : Integer.MAX_VALUE;
        for (int p = 0; p < fx.pops; p++) if (fx.popStart[p] < to && fx.popEnd[p] > from) return true;
        return false;
    }

    /** One row in pieces: popped words are drawn lifted and a little bigger around their own centre. */
    private void popped(Font font, MultiBufferSource buffers, FormattedCharSequence row, int letter0, Fx fx,
                        float x, float y, int color, boolean shadow, Font.DisplayMode mode) {
        List<int[]> cps = new ArrayList<>();       // codepoint, letter index or -1 for spaces
        List<Style> styles = new ArrayList<>();
        int[] li = {letter0};
        row.accept((index, style, cp) -> {
            cps.add(new int[]{cp, cp == ' ' ? -1 : li[0]++});
            styles.add(style);
            return true;
        });
        // split into pieces of equal pop
        List<FormattedCharSequence> pieces = new ArrayList<>();
        List<float[]> info = new ArrayList<>(); // pop amount, width
        float extra = 0;
        int i = 0;
        while (i < cps.size()) {
            float amt = cps.get(i)[1] < 0 ? 0 : fx.popOf(cps.get(i)[1]);
            int j = i;
            List<FormattedCharSequence> parts = new ArrayList<>();
            while (j < cps.size()) {
                float a = cps.get(j)[1] < 0 ? 0 : fx.popOf(cps.get(j)[1]);
                if (a != amt) break;
                parts.add(FormattedCharSequence.codepoint(cps.get(j)[0], styles.get(j)));
                j++;
            }
            FormattedCharSequence piece = FormattedCharSequence.composite(parts);
            float w = font.width(piece);
            pieces.add(piece);
            info.add(new float[]{amt, w});
            extra += w * POP_GROW * amt;
            i = j;
        }
        // a bigger word pushes the rest of the row aside; the row stays centred
        float cx = x - extra / 2;
        for (int k = 0; k < pieces.size(); k++) {
            float amt = info.get(k)[0], w = info.get(k)[1];
            if (amt <= 0) {
                font.drawInBatch(pieces.get(k), cx, y, color, shadow, m, buffers, mode, 0, FULL_BRIGHT);
                cx += w;
            } else {
                float sc = 1 + POP_GROW * amt;
                float my = y + 4.5f;
                // scale around the piece's left-middle, then it takes w * sc of room
                m2.set(m).translate(cx, my - POP_LIFT * amt, 0f).scale(sc, sc, 1f).translate(-cx, -my, 0f);
                font.drawInBatch(pieces.get(k), cx, y, color, shadow, m2, buffers, mode, 0, FULL_BRIGHT);
                cx += w * sc;
            }
        }
    }

    private static double sq(double v) { return v * v; }

    private Lines lines(Font font, Component text) {
        Lines c = lineCache.get(text);
        if (c != null) return c;
        List<FormattedCharSequence> ls = font.split(text, 4000);
        int[] ws = new int[ls.size()];
        int[] starts = new int[ls.size()];
        int max = 0, letters = 0;
        for (int i = 0; i < ls.size(); i++) {
            ws[i] = font.width(ls.get(i));
            max = Math.max(max, ws[i]);
            starts[i] = letters;
            int[] count = {0};
            ls.get(i).accept((index, style, cp) -> { if (cp != ' ') count[0]++; return true; });
            letters += count[0];
        }
        c = new Lines(ls, ws, starts, max);
        lineCache.put(text, c);
        return c;
    }
}
