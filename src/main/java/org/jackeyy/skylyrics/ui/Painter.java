package org.jackeyy.skylyrics.ui;

import org.jackeyy.skylyrics.config.LookStyle;

/** Drawing surface for the menu. Minecraft implements it with GuiGraphics; tests use a recording fake. */
public interface Painter {
    void fill(int x0, int y0, int x1, int y1, int argb);
    void text(String s, int x, int y, int argb);
    int textWidth(String s);
    default int lineHeight() { return 9; }
    void pushClip(int x0, int y0, int x1, int y1);
    void popClip();

    /** Draws a lyric line in the real look (font, colours, karaoke) for the live preview. */
    void preview(String text, int cx, int cy, LookStyle look, double sung, long timeMs, float scale, float alpha, float tiltDeg);

    default void outline(int x0, int y0, int x1, int y1, int argb) {
        fill(x0, y0, x1, y0 + 1, argb);
        fill(x0, y1 - 1, x1, y1, argb);
        fill(x0, y0, x0 + 1, y1, argb);
        fill(x1 - 1, y0, x1, y1, argb);
    }

    default void centered(String s, int cx, int y, int argb) { text(s, cx - textWidth(s) / 2, y, argb); }

    /** Cuts text to fit a width, adding "..." when needed. */
    default String ellipsize(String s, int maxW) {
        if (s == null) return "";
        if (textWidth(s) <= maxW) return s;
        String dots = "...";
        int lo = 0, hi = s.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (textWidth(s.substring(0, mid) + dots) <= maxW) lo = mid; else hi = mid - 1;
        }
        return s.substring(0, lo) + dots;
    }
}
