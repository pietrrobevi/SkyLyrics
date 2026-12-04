package org.jackeyy.skylyrics.client;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.layout.ColorEngine;

import java.util.List;

/** Builds the styled Component for one lyric line (karaoke colours per character). */
public final class LineText {
    private LineText() {}

    /** Set false when Poppins could not be loaded: we fall back to the normal font. */
    public static volatile boolean poppinsOk = true;

    public static Style baseStyle(LookStyle look) {
        Style s = Style.EMPTY;
        LookStyle.FontChoice f = look.font;
        if (f.poppins() && !poppinsOk) f = LookStyle.FontChoice.NORMAL;
        if (f != LookStyle.FontChoice.NORMAL) s = s.withFont(new FontDescription.Resource(Identifier.parse(f.fontId)));
        if (look.effectiveBold()) s = s.withBold(true);
        if (look.italic) s = s.withItalic(true);
        if (look.underline) s = s.withUnderlined(true);
        if (look.strike) s = s.withStrikethrough(true);
        return s;
    }

    /** Letters (not spaces) in the rows: karaoke and typewriter count these. */
    public static int letters(List<String> rows) {
        int n = 0;
        for (String r : rows) for (int i = 0; i < r.length(); i++) if (r.charAt(i) != ' ') n++;
        return n;
    }

    /**
     * @param sung       fraction of letters already sung (0..1)
     * @param visible    fraction of letters shown (typewriter), 1 = all
     */
    public static Component build(List<String> rows, LookStyle look, double sung, double visible, long tMs, double level) {
        return build(rows, look, sung, visible, tMs, level, 0, 1);
    }

    /**
     * @param fadeTo colour the text fades toward, used instead of transparency (shader packs)
     * @param keep   how much of the real colour is left, 1 = all
     */
    public static Component build(List<String> rows, LookStyle look, double sung, double visible, long tMs, double level, int fadeTo, double keep) {
        Style base = baseStyle(look);
        int letters = letters(rows);
        double sungX = sung * letters; // exact: the letter being sung is part-way between the two colours
        int visN = visible >= 1 ? Integer.MAX_VALUE : (int) Math.ceil(visible * letters);
        MutableComponent root = Component.empty();
        int li = 0;
        StringBuilder run = new StringBuilder();
        int runColor = -1;
        boolean stop = false;
        for (int r = 0; r < rows.size() && !stop; r++) {
            if (r > 0) { run.append('\n'); }
            String row = rows.get(r);
            for (int i = 0; i < row.length(); i++) {
                char c = row.charAt(i);
                if (c != ' ') {
                    if (li >= visN) { stop = true; break; }
                    double part = Math.max(0, Math.min(1, sungX - li));
                    int col = part >= 1 ? ColorEngine.color(look, li, letters, true, tMs, level)
                            : part <= 0 ? ColorEngine.color(look, li, letters, false, tMs, level)
                            : ColorEngine.lerp(ColorEngine.color(look, li, letters, false, tMs, level),
                                               ColorEngine.color(look, li, letters, true, tMs, level), Math.round(part * 4) / 4.0);
                    if (keep < 1) col = ColorEngine.lerp(fadeTo, col, keep);
                    if (col != runColor && run.length() > 0) {
                        root.append(Component.literal(run.toString()).withStyle(base.withColor(runColor < 0 ? col : runColor)));
                        run.setLength(0);
                    }
                    runColor = col;
                    li++;
                }
                run.append(c);
            }
        }
        if (run.length() > 0) root.append(Component.literal(run.toString()).withStyle(base.withColor(runColor < 0 ? look.colors[0] : runColor)));
        return root;
    }

    /** Single-colour copy (outline / glow layers). */
    public static Component solid(List<String> rows, LookStyle look, int rgb, double visible) {
        String all = String.join("\n", rows);
        if (visible < 1) {
            int letters = 0;
            for (char c : all.toCharArray()) if (c != ' ' && c != '\n') letters++;
            int vis = (int) Math.ceil(visible * letters);
            StringBuilder b = new StringBuilder();
            int n = 0;
            for (char c : all.toCharArray()) {
                if (c != ' ' && c != '\n') { if (n >= vis) break; n++; }
                b.append(c);
            }
            all = b.toString();
        }
        return Component.literal(all).withStyle(baseStyle(look).withColor(rgb));
    }
}
