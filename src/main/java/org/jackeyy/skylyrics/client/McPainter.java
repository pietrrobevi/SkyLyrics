package org.jackeyy.skylyrics.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.layout.SkyScene;
import org.jackeyy.skylyrics.ui.Painter;

import java.util.List;

/** Painter backed by GuiGraphics (1.21.9+: pose() is a Matrix3x2fStack). */
public final class McPainter implements Painter {
    private final GuiGraphics g;
    private final Font font;

    public McPainter(GuiGraphics g, Font font) { this.g = g; this.font = font; }

    @Override public void fill(int x0, int y0, int x1, int y1, int argb) { g.fill(x0, y0, x1, y1, argb); }
    @Override public void text(String s, int x, int y, int argb) { if (s != null && !s.isEmpty()) g.drawString(font, s, x, y, argb, false); }
    @Override public int textWidth(String s) { return s == null ? 0 : font.width(s); }
    @Override public int lineHeight() { return font.lineHeight; }
    @Override public void pushClip(int x0, int y0, int x1, int y1) { g.enableScissor(x0, y0, x1, y1); }
    @Override public void popClip() { g.disableScissor(); }

    @Override
    public void preview(String text, int cx, int cy, LookStyle look, double sung, long timeMs, float scale, float alpha, float tiltDeg) {
        List<String> rows = List.of(SkyScene.applyCase(text, look));
        if (look.wide) rows = List.of(SkyScene.widen(rows.get(0)));
        Component main = LineText.build(rows, look, look.karaoke ? sung : 1, 1, timeMs, 0);
        int w = font.width(main);
        int a = Math.max(26, Math.min(255, Math.round(alpha * 255)));
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(cx, cy);
        pose.rotate((float) Math.toRadians(tiltDeg));
        pose.scale(scale, scale);
        int x = -w / 2, y = -4;
        if (look.backdrop != LookStyle.Backdrop.NONE) {
            int ba = look.backdrop == LookStyle.Backdrop.SOFT ? (int) (a * 0.32) : (int) (a * 0.68);
            g.fill(x - 2, y - 2, x + w + 2, y + 10, (ba << 24) | (look.colors[LookStyle.BACKDROP] & 0xFFFFFF));
        }
        if (look.glow) {
            int ga = (int) (a * look.glowStrength / 100.0 * 0.35);
            Component c = LineText.solid(rows, look, look.colors[LookStyle.GLOW], 1);
            for (int[] d : new int[][]{{-1, -1}, {1, -1}, {-1, 1}, {1, 1}}) g.drawString(font, c, x + d[0] * 2, y + d[1], (ga << 24) | 0xFFFFFF, false);
        }
        if (look.outline != LookStyle.Outline.NONE) {
            Component c = LineText.solid(rows, look, look.colors[LookStyle.OUTLINE], 1);
            int o = look.outline == LookStyle.Outline.THICK ? 1 : 1;
            int[][] dirs = look.outline == LookStyle.Outline.THICK
                    ? new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}, {-1, -1}, {1, -1}, {-1, 1}, {1, 1}}
                    : new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
            for (int[] d : dirs) g.drawString(font, c, x + d[0] * o, y + d[1] * o, (a << 24) | 0xFFFFFF, false);
        }
        g.drawString(font, main, x, y, (a << 24) | 0xFFFFFF, look.shadow);
        pose.popMatrix();
    }
}
