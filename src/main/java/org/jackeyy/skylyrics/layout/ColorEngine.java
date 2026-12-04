package org.jackeyy.skylyrics.layout;

import org.jackeyy.skylyrics.config.LookStyle;

/** Per-character colour for one colour mode. Pure, so the GUI preview and the sky use the same maths. */
public final class ColorEngine {
    private ColorEngine() {}

    /**
     * @param i      character index in the line
     * @param total  total characters
     * @param sung   whether this character is already sung (karaoke)
     * @param tMs    song time, for animated modes
     * @param level  music level 0..1 (pulse)
     */
    public static int color(LookStyle s, int i, int total, boolean sung, long tMs, double level) {
        int[] c = s.colors;
        double pos = total <= 1 ? 0 : i / (double) (total - 1);
        int base = switch (s.colorMode) {
            case SOLID -> c[LookStyle.SUNG];
            case GRADIENT -> lerp(c[LookStyle.GRAD_A], c[LookStyle.GRAD_B], pos);
            case RAINBOW -> hsv((pos * 0.8 + tMs / 5000.0) % 1.0, 0.65, 1.0);
            case PULSE -> lerp(c[LookStyle.GRAD_A], c[LookStyle.GRAD_B], 0.5 + 0.5 * Math.sin(tMs / 380.0 + level * 2));
        };
        if (!s.karaoke || sung) return base;
        if (s.colorMode == LookStyle.ColorMode.SOLID) return c[LookStyle.UPCOMING];
        return lerp(base, c[LookStyle.UPCOMING], 0.6);
    }

    public static int lerp(int a, int b, double t) {
        t = Math.max(0, Math.min(1, t));
        int r = (int) Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = (int) Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = (int) Math.round((a & 255) + ((b & 255) - (a & 255)) * t);
        return (r << 16) | (g << 8) | bl;
    }

    public static int scale(int rgb, double f) {
        f = Math.max(0, Math.min(1, f));
        return ((int) (((rgb >> 16) & 255) * f) << 16) | ((int) (((rgb >> 8) & 255) * f) << 8) | (int) ((rgb & 255) * f);
    }

    public static int hsv(double h, double s, double v) {
        double hh = (h % 1.0 + 1.0) % 1.0 * 6;
        int i = (int) Math.floor(hh);
        double f = hh - i, p = v * (1 - s), q = v * (1 - s * f), t = v * (1 - s * (1 - f));
        double r, g, b;
        switch (i) {
            case 0 -> { r = v; g = t; b = p; }
            case 1 -> { r = q; g = v; b = p; }
            case 2 -> { r = p; g = v; b = t; }
            case 3 -> { r = p; g = q; b = v; }
            case 4 -> { r = t; g = p; b = v; }
            default -> { r = v; g = p; b = q; }
        }
        return ((int) Math.round(r * 255) << 16) | ((int) Math.round(g * 255) << 8) | (int) Math.round(b * 255);
    }
}
