package org.jackeyy.skylyrics.layout;

import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.lyrics.LineWrapper;
import org.jackeyy.skylyrics.lyrics.Lyrics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Decides what is on screen at song time t: which lines, where (screen fractions), how big,
 * how bright, tilt and karaoke progress. Pure function of (lyrics, t, settings) so a seek,
 * a pause or a frame hitch can never leave it in a wrong state. All durations are in ms and
 * derived from each line's real start and end.
 */
public final class SkyScene {
    /** Width of a text row in font pixels (9 px line height). */
    public interface TextMeasure { double width(String row); }

    public record Placement(int index, List<String> rows, double cx, double cy, double scale, double alpha,
                            double tiltDeg, double sung, double visibleFrac, double role, boolean current,
                            double rowFrac, double appear) {
        /** Without the appear value (1 = fully there). */
        public Placement(int index, List<String> rows, double cx, double cy, double scale, double alpha, double tiltDeg,
                         double sung, double visibleFrac, double role, boolean current, double rowFrac) {
            this(index, rows, cx, cy, scale, alpha, tiltDeg, sung, visibleFrac, role, current, rowFrac, 1);
        }
    }

    // timing constants (ms)
    public static final long REVEAL_MIN = 180, REVEAL_MAX = 700;
    public static final double REVEAL_SHARE = 0.35;
    public static final double TYPEWRITER_SHARE = 0.60;
    public static final long FADE_OUT = 350;
    public static final long MIN_DISPLAY = 600;
    public static final long MAX_HOLD = 4000;
    public static final long PREROLL = 2500;
    public static final double ROW_SPACING = 1.15;

    private ScatterLayout scatter;
    // what the scatter layout was built for; compared every frame without building strings
    private Lyrics scatterLyrics;
    private final long[] scatterKey = new long[15];
    private final long[] keyScratch = new long[15];
    // wrapped rows per lyric text, for the current case / wide / wrap settings
    private final java.util.Map<String, List<String>> rowsCache = new java.util.HashMap<>();
    private long rowsCacheKey = Long.MIN_VALUE;

    /** Forget cached placements and wrapped rows (the menu's Reset button). */
    public void clearCaches() { scatter = null; scatterLyrics = null; rowsCache.clear(); rowsCacheKey = Long.MIN_VALUE; }

    public List<Placement> compose(Lyrics lyrics, long t, long songSeed, SkyConfig cfg, TextMeasure measure,
                                   double aspect, double audioLevel) {
        List<Placement> out = new ArrayList<>();
        if (lyrics == null || lyrics.isEmpty() || cfg.player.hideLyrics) return out;
        LookStyle look = cfg.look;
        SkyConfig.Position pos = cfg.position;
        int n = lyrics.size();
        int before = look.linesBefore, after = look.linesAfter;
        long lead = cfg.player.leadInMs;
        long tv = t + lead; // visual time: lines show a little before they are sung
        int vc = lyrics.indexAt(tv);
        double p = vc < 0 ? 1 : ease(clamp01((tv - lyrics.line(vc).startMs()) / (double) reveal(lyrics.line(vc), look)));
        double rowFrac = 0.03 * pos.sizePercent / 100.0 * distanceSizeFactor(pos);
        double side = look.sideBrightness / 100.0;

        if (pos.arrangement == SkyConfig.Arrangement.SCATTER) ensureScatter(lyrics, songSeed, cfg, measure, aspect, rowFrac);

        int from = Math.max(0, vc - before - 4), to = Math.min(n - 1, Math.max(vc, -1) + after);
        if (vc < 0) to = Math.min(n - 1, after); // pre-roll: first lines as "coming"
        for (int j = from; j <= to; j++) {
            Lyrics.Line line = lyrics.line(j);
            long rv = reveal(line, look);
            long enterV = (j - after >= 0) ? lyrics.line(j - after).startMs() : lyrics.line(0).startMs() - PREROLL;
            if (tv < enterV) continue;
            double a = ease(clamp01((tv - enterV) / (double) rv));
            long exitBase = (j + before + 1 < n) ? lyrics.line(j + before + 1).startMs() : line.endMs() + 3000;
            long exitV = Math.max(exitBase, enterV + MIN_DISPLAY + rv);
            double f = clamp01((tv - exitV) / (double) FADE_OUT);
            if (f >= 1) continue;

            // instrumental gaps: hide lines after a maximum hold
            double gap = 1;
            if (vc >= 0) {
                if (j < vc) {
                    for (int k = j; k < vc; k++) if (holdUntil(lyrics.line(k)) < lyrics.line(k + 1).startMs() - lead) { gap = 0; break; }
                } else {
                    long hold = holdUntil(lyrics.line(vc));
                    double fadeOut = clamp01((t - hold) / (double) FADE_OUT);
                    if (j == vc) gap = 1 - fadeOut;
                    else {
                        gap = 1 - fadeOut;
                        if (vc + 1 < n) {
                            long back = lyrics.line(vc + 1).startMs() - 1500;
                            gap = Math.max(gap, clamp01((tv - back) / 400.0));
                        }
                    }
                }
            }
            if (gap <= 0) continue;

            // role: 0 = current, <0 earlier, >0 coming. Blend from the previous role over the reveal.
            double role = j - (vc - 1 + p);
            if (vc < 0) role = j + 1;
            double scale = roleScale(role);
            double alpha = roleAlpha(role, side) * a * (1 - f) * gap;

            List<String> rows = cachedRows(line.text(), look, pos.wrapChars);
            double cx, cy, tilt;
            switch (pos.arrangement) {
                case SCATTER -> {
                    ScatterLayout.Spot s = scatter.spot(j);
                    cx = s.cx(); cy = s.cy(); tilt = s.tiltDeg(); scale *= s.scale();
                }
                case TRAIL -> {
                    double step = rowFrac * ROW_SPACING * 2.6 * pos.lineSpacing / 100.0;
                    double[] anchor = anchor(pos, rows, measure, rowFrac, aspect);
                    cx = anchor[0] + role * 0.07;
                    cy = anchor[1] + role * step;
                    tilt = pos.lean;
                }
                default -> { // STRAIGHT
                    double step = rowFrac * ROW_SPACING * 2.6 * pos.lineSpacing / 100.0;
                    double[] anchor = anchor(pos, rows, measure, rowFrac, aspect);
                    cx = anchor[0];
                    cy = anchor[1] + role * step;
                    tilt = 0;
                }
            }

            // movement (appear animation)
            switch (look.movement) {
                case RISE -> cy += (1 - a) * 0.05;
                case DROP -> cy -= (1 - a) * 0.07;
                case ZOOM -> scale *= 0.55 + 0.45 * a;
                case SLIDE -> cx += (1 - a) * 0.06 * ((j & 1) == 0 ? 1 : -1);
                default -> { }
            }
            if (look.floating) {
                double ph = t / 1000.0 * 1.3 + j * 1.7;
                cy += Math.sin(ph) * 0.004;
                cx += Math.cos(ph * 0.7) * 0.002;
            }
            boolean current = j == vc;
            if (look.musicPulse && current) scale *= 1 + 0.06 * clamp01(audioLevel);

            double sung = j < vc ? 1 : (j == vc ? line.sungFraction(t) : 0);
            double visible = 1;
            if (look.movement == LookStyle.Movement.TYPEWRITER) {
                if (j > vc) visible = 0;
                else if (j == vc) visible = clamp01((t - (line.startMs() - lead)) / (TYPEWRITER_SHARE * line.durationMs()));
            }
            if (alpha > 0.01 && visible > 0) {
                out.add(new Placement(j, rows, cx, cy, scale, alpha, tilt, sung, visible, role, current, rowFrac, Math.min(a, 1 - f) * gap));
            }
        }
        if (pos.arrangement == SkyConfig.Arrangement.SCATTER && out.size() > 1) out = resolveOverlaps(out, measure, aspect, pos.lineSpacing);
        return out;
    }

    /** Padding around each box, and the depth over which a crowded line fades (fractions of the screen). */
    static final double GUARD_PAD = 0.008, GUARD_FADE = 2 * GUARD_PAD;

    /**
     * Last-resort guard for very crowded layouts (big size, narrow screen): the more important line
     * wins (current, then coming lines, then the newest earlier lines) and a line that would touch it
     * fades out smoothly before the two boxes meet. Continuous in time, so nothing pops.
     */
    static List<Placement> resolveOverlaps(List<Placement> in, TextMeasure m, double aspect, int spacing) {
        List<Placement> order = new ArrayList<>(in);
        order.sort((a, b) -> Double.compare(priority(a), priority(b)));
        List<Placement> kept = new ArrayList<>();
        List<double[]> boxes = new ArrayList<>();
        for (Placement p : order) {
            double w = boxWidth(p.rows(), m, p.rowFrac(), aspect) * p.scale() + 2 * GUARD_PAD;
            double h = boxHeight(p.rows().size(), p.rowFrac(), spacing) * p.scale() + 2 * GUARD_PAD;
            double fade = 1;
            for (double[] o : boxes) {
                double ox = (w + o[2]) / 2 - Math.abs(p.cx() - o[0]);
                double oy = (h + o[3]) / 2 - Math.abs(p.cy() - o[1]);
                if (ox > 0 && oy > 0) fade = Math.min(fade, clamp01(1 - Math.min(ox, oy) / GUARD_FADE));
            }
            if (fade <= 0) continue;
            Placement q = fade >= 1 ? p : new Placement(p.index(), p.rows(), p.cx(), p.cy(), p.scale(), p.alpha() * fade, p.tiltDeg(),
                    p.sung(), p.visibleFrac(), p.role(), p.current(), p.rowFrac(), p.appear() * fade);
            if (q.alpha() <= 0.01) continue;
            kept.add(q);
            boxes.add(new double[]{p.cx(), p.cy(), w, h});
        }
        kept.sort((a, b) -> Integer.compare(a.index(), b.index()));
        return kept;
    }

    private static double priority(Placement p) {
        if (p.current()) return -1;
        return p.role() > 0 ? p.role() : 10 - p.role();
    }

    /** Reveal time: about 35% of the line, clamped to 180-700 ms, scaled by the movement speed setting. */
    public static long reveal(Lyrics.Line line, LookStyle look) {
        long r = Math.max(REVEAL_MIN, Math.min(REVEAL_MAX, Math.round(line.durationMs() * REVEAL_SHARE)));
        return Math.max(60, Math.round(r * 100.0 / look.movementSpeed));
    }

    /** When a line is "sung out" and should be hidden during an instrumental gap. */
    public static long holdUntil(Lyrics.Line line) {
        long lastWord = line.startMs();
        for (Lyrics.Word w : line.words()) lastWord = Math.max(lastWord, w.endMs());
        return Math.max(lastWord, line.startMs() + MIN_DISPLAY) + MAX_HOLD;
    }

    static double roleScale(double role) {
        if (role >= 0 && role <= 1) return lerp(1.0, 0.66, role);
        if (role < 0 && role >= -1) return lerp(1.0, 0.62, -role);
        if (role > 1) return 0.66 * Math.pow(0.88, role - 1);
        return 0.62 * Math.pow(0.88, -role - 1);
    }

    static double roleAlpha(double role, double side) {
        if (role >= 0 && role <= 1) return lerp(1.0, side * 0.85, role);
        if (role < 0 && role >= -1) return lerp(1.0, side, -role);
        if (role > 1) return side * 0.85 * Math.max(0.2, 1 - 0.22 * (role - 1));
        return side * Math.max(0.2, 1 - 0.22 * (-role - 1));
    }

    private static double[] anchor(SkyConfig.Position pos, List<String> rows, TextMeasure m, double rowFrac, double aspect) {
        double ax = 0.5 + pos.horizontal / 100.0;
        double w = boxWidth(rows, m, rowFrac, aspect);
        if (pos.align == SkyConfig.Align.LEFT) ax = 0.12 + pos.horizontal / 100.0 + w / 2;
        else if (pos.align == SkyConfig.Align.RIGHT) ax = 0.88 + pos.horizontal / 100.0 - w / 2;
        double ay = 0.27 - pos.height / 100.0;
        return new double[]{ax, ay};
    }

    public static double boxWidth(List<String> rows, TextMeasure m, double rowFrac, double aspect) {
        double px = 0;
        for (String r : rows) px = Math.max(px, m.width(r));
        return px * rowFrac / 9.0 / aspect;
    }

    /** Distance where the Size setting is exact when "Same size at any distance" is off. */
    public static final double REFERENCE_DISTANCE = 40;

    /**
     * How much bigger lines look because of the distance: 1 with "Same size at any distance" on,
     * otherwise like real objects (half as far = twice as big), kept between 0.5x and 3x so text stays readable.
     */
    public static double distanceSizeFactor(SkyConfig.Position pos) {
        if (pos.constantSize) return 1;
        return Math.max(0.5, Math.min(3.0, REFERENCE_DISTANCE / Math.max(1, pos.distance)));
    }

    public static double boxHeight(int rows, double rowFrac, int spacingPercent) {
        return rows * rowFrac * ROW_SPACING * spacingPercent / 100.0;
    }

    private void ensureScatter(Lyrics lyrics, long seed, SkyConfig cfg, TextMeasure m, double aspect, double rowFrac) {
        SkyConfig.Position pos = cfg.position;
        long[] k = keyScratch;
        k[0] = seed; k[1] = Math.round(aspect * 100); k[2] = pos.sizePercent; k[3] = Math.round(distanceSizeFactor(pos) * 1000);
        k[4] = pos.wrapChars; k[5] = pos.lean; k[6] = pos.height; k[7] = pos.horizontal; k[8] = pos.lineSpacing;
        k[9] = cfg.look.font.ordinal(); k[10] = cfg.look.caseMode.ordinal(); k[11] = cfg.look.wide ? 1 : 0;
        k[12] = cfg.look.linesBefore; k[13] = cfg.look.linesAfter; k[14] = cfg.look.effectiveBold() ? 1 : 0;
        if (scatter != null && lyrics == scatterLyrics && java.util.Arrays.equals(k, scatterKey)) return;
        scatterLyrics = lyrics;
        System.arraycopy(k, 0, scatterKey, 0, k.length);
        LookStyle look = cfg.look;
        scatter = new ScatterLayout(seed, pos.horizontal / 100.0, pos.height / 100.0, pos.lean, look.linesBefore, look.linesAfter, idx -> {
            Lyrics.Line l = lyrics.line(idx);
            List<String> rows = rowsFor(l == null ? "" : l.text(), look, pos.wrapChars);
            double w = boxWidth(rows, m, rowFrac, aspect);
            double h = boxHeight(rows.size(), rowFrac, pos.lineSpacing);
            // allowance for the tilt
            double tiltPad = Math.abs(Math.sin(Math.toRadians(pos.lean))) * (w * aspect) / 2;
            return new ScatterLayout.Box(w, h + tiltPad);
        });
    }

    public ScatterLayout scatter() { return scatter; }

    /** Case, wrap, then letter-spacing: the rows exactly as they are drawn. */
    /** {@link #rowsFor} with a cache: the same lyric gives the same (unchangeable) list every frame. */
    List<String> cachedRows(String text, LookStyle look, int wrapChars) {
        long key = ((long) look.caseMode.ordinal() << 40) | ((look.wide ? 1L : 0L) << 32) | wrapChars;
        if (key != rowsCacheKey || rowsCache.size() > 2000) { rowsCache.clear(); rowsCacheKey = key; }
        List<String> r = rowsCache.get(text);
        if (r == null) { r = List.copyOf(rowsFor(text, look, wrapChars)); rowsCache.put(text, r); }
        return r;
    }

    public static List<String> rowsFor(String text, LookStyle look, int wrapChars) {
        List<String> rows = LineWrapper.wrap(applyCase(text, look), wrapChars);
        if (look.wide) rows.replaceAll(SkyScene::widen);
        return rows;
    }

    public static String applyCase(String s, LookStyle look) {
        return switch (look.caseMode) {
            case UPPER -> s.toUpperCase(Locale.ROOT);
            case LOWER -> s.toLowerCase(Locale.ROOT);
            default -> s;
        };
    }

    public static String widen(String r) {
        {
            // letter spacing with plain spaces (every font has them); word gaps become wider
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < r.length(); i++) {
                char ch = r.charAt(i);
                if (ch == ' ') { b.append("   "); continue; }
                b.append(ch);
                if (i + 1 < r.length() && r.charAt(i + 1) != ' ') b.append(' ');
            }
            return b.toString();
        }
    }

    static double ease(double x) { double u = 1 - x; return 1 - u * u * u; }
    static double clamp01(double v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }
    static double lerp(double a, double b, double t) { return a + (b - a) * t; }
}
