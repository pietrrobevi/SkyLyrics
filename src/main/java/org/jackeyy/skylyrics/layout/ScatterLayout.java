package org.jackeyy.skylyrics.layout;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * "Scatter" arrangement: each new line appears at a different place in the upper half of the view.
 * <ul>
 *   <li>never two consecutive lines in the same third of the screen</li>
 *   <li>deterministic: seeded by song and line index, so a seek or replay shows the same layout</li>
 *   <li>boxes stay fully inside the zone (x 8%-92%, y 8%-55% from the top) and avoid
 *       the boxes of the lines that can be on screen at the same time</li>
 * </ul>
 * Positions are computed in order and memoised, so line n always depends only on lines before it.
 */
public final class ScatterLayout {
    /** Size of a line's box as a fraction of screen width / height (at its biggest, "current" size). */
    public record Box(double w, double h) {}

    /** Result for one line: centre of the box, a size factor (&lt;=1 if it had to shrink to fit), tilt. */
    public record Spot(int index, double cx, double cy, double w, double h, double scale, double tiltDeg, int third) {
        public boolean overlaps(Spot o, double pad) {
            return Math.abs(cx - o.cx) * 2 < (w + o.w) + pad * 2 && Math.abs(cy - o.cy) * 2 < (h + o.h) + pad * 2;
        }
        public double overlapArea(Spot o) {
            double ox = Math.max(0, Math.min(cx + w / 2, o.cx + o.w / 2) - Math.max(cx - w / 2, o.cx - o.w / 2));
            double oy = Math.max(0, Math.min(cy + h / 2, o.cy + o.h / 2) - Math.max(cy - h / 2, o.cy - o.h / 2));
            return ox * oy;
        }
    }

    public interface BoxSource { Box box(int lineIndex); }

    public static final double X_MIN = 0.08, X_MAX = 0.92, Y_MIN = 0.08, Y_MAX = 0.55;
    /** Earlier lines checked by the test of the old fixed window. */
    public static final int WINDOW = 4;
    static final double PAD = 0.012;
    static final int ATTEMPTS = 40;

    private final long seed;
    private final double xMin, xMax, yMin, yMax;
    private final double leanDeg;
    private final BoxSource boxes;
    private final int before, after;
    private final List<Spot> memo = new ArrayList<>();

    /**
     * @param shiftX  horizontal shift of the zone (fraction of screen, + = right)
     * @param shiftY  vertical shift (fraction of screen, + = higher)
     */
    public ScatterLayout(long seed, double shiftX, double shiftY, double leanDeg, BoxSource boxes) {
        this(seed, shiftX, shiftY, leanDeg, 2, 2, boxes);
    }

    /** @param before / after how many earlier / coming lines the scene shows (decides which lines share the screen) */
    public ScatterLayout(long seed, double shiftX, double shiftY, double leanDeg, int before, int after, BoxSource boxes) {
        this.seed = seed;
        this.before = Math.max(0, before);
        this.after = Math.max(0, after);
        this.xMin = clamp(X_MIN + shiftX, 0.02, 0.6);
        this.xMax = clamp(X_MAX + shiftX, 0.4, 0.98);
        this.yMin = clamp(Y_MIN - shiftY, 0.02, 0.4);
        this.yMax = clamp(Y_MAX - shiftY, 0.25, 0.75);
        this.leanDeg = leanDeg;
        this.boxes = boxes;
    }

    public double xMin() { return xMin; }
    public double xMax() { return xMax; }
    public double yMin() { return yMin; }
    public double yMax() { return yMax; }

    public synchronized Spot spot(int index) {
        if (index < 0) return null;
        while (memo.size() <= index) memo.add(compute(memo.size()));
        return memo.get(index);
    }

    public synchronized void invalidate() { memo.clear(); }

    private Spot compute(int i) {
        SplittableRandom rng = new SplittableRandom(seed * 0x9E3779B97F4A7C15L + i * 0xC2B2AE3D27D4EB4FL + 17);
        Box b = boxes.box(i);
        int prevThird = i > 0 ? spot(i - 1).third() : -1;
        int first, second;
        if (prevThird < 0) { first = rng.nextInt(3); second = (first + 1 + rng.nextInt(2)) % 3; }
        else {
            int[] others = new int[2];
            int k = 0;
            for (int t = 0; t < 3; t++) if (t != prevThird) others[k++] = t;
            int pick = rng.nextInt(2);
            first = others[pick];
            second = others[1 - pick];
        }
        double tilt = (rng.nextBoolean() ? 1 : -1) * Math.abs(leanDeg) * (0.65 + 0.35 * rng.nextDouble());
        if (leanDeg == 0) tilt = 0;

        Spot best = null;
        double bestOverlap = Double.MAX_VALUE;
        // chosen third, then the other allowed third, then both again a little smaller
        double[] shrink = {1, 1, 0.88, 0.88, 0.76, 0.76, 0.64, 0.64};
        for (int pass = 0; pass < shrink.length; pass++) {
            int third = (pass & 1) == 0 ? first : second;
            for (int a = 0; a < ATTEMPTS / 2; a++) {
                Spot cand = candidate(i, b, third, shrink[pass], tilt, rng);
                double ov = overlap(cand, i);
                if (ov == 0) return cand;
                if (ov < bestOverlap) { bestOverlap = ov; best = cand; }
            }
        }
        return best; // very crowded (huge size on a narrow screen): least-overlapping spot
    }

    private Spot candidate(int i, Box b, int third, double extraShrink, double tilt, SplittableRandom rng) {
        double zoneW = xMax - xMin, zoneH = yMax - yMin;
        double thirdW = zoneW / 3;
        // shrink the line if its centre could not stay inside the chosen third, or if it is taller than the zone
        double scale = 1.0;
        double maxW = (third == 1) ? zoneW * 0.98 : 2 * (thirdW - 0.001);
        if (b.w() > maxW) scale = Math.min(scale, maxW / b.w());
        if (b.h() > zoneH * 0.9) scale = Math.min(scale, zoneH * 0.9 / b.h());
        scale *= extraShrink;
        double w = b.w() * scale, h = b.h() * scale;
        double tMin = xMin + third * thirdW, tMax = tMin + thirdW;
        double cxLo = Math.max(tMin, xMin + w / 2), cxHi = Math.min(tMax - 1e-4, xMax - w / 2);
        if (cxLo > cxHi) { double c = clamp((tMin + tMax) / 2, xMin + w / 2, xMax - w / 2); cxLo = cxHi = c; }
        double cyLo = yMin + h / 2, cyHi = yMax - h / 2;
        if (cyLo > cyHi) cyLo = cyHi = (yMin + yMax) / 2;
        double cx = cxLo + (cxHi - cxLo) * rng.nextDouble();
        double cy = cyLo + (cyHi - cyLo) * rng.nextDouble();
        return new Spot(i, cx, cy, w, h, scale, tilt, third);
    }

    /**
     * Overlap with the earlier lines that share the screen, at the sizes they really have together:
     * while the new line is "coming" (role 1) and while it is current (role 0). Scale changes
     * linearly between the two, so checking both ends covers the whole transition.
     */
    private double overlap(Spot cand, int i) {
        double ov = 0;
        int window = before + after + 3;
        for (int j = Math.max(0, i - window); j < i; j++) {
            Spot o = memo.get(j);
            int d = i - j;
            // every integer role the new line has while line j is still on screen (j fades after role -(before+1))
            for (int ri = after + 1; ri - d >= -(before + 1); ri--) { // a coming line enters at role after+1
                ov += pairOverlap(cand, SkyScene.roleScale(ri), o, SkyScene.roleScale(ri - d));
            }
        }
        return ov;
    }

    private static double pairOverlap(Spot a, double sa, Spot b, double sb) {
        Spot x = scaled(a, sa), y = scaled(b, sb);
        return x.overlaps(y, PAD) ? x.overlapArea(y) + 1e-6 : 0;
    }

    /** The spot's box at a display scale (same centre). */
    public static Spot scaled(Spot s, double f) {
        return new Spot(s.index(), s.cx(), s.cy(), s.w() * f, s.h() * f, s.scale(), s.tiltDeg(), s.third());
    }

    public static int thirdOf(double cx, double xMin, double xMax) {
        double t = (cx - xMin) / ((xMax - xMin) / 3);
        return (int) Math.max(0, Math.min(2, Math.floor(t)));
    }

    static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
