package org.jackeyy.skylyrics.lyrics;

import java.util.ArrayList;
import java.util.List;

/** Spreads unsynced lyrics over a song by character count. The result is labelled APPROXIMATE. */
public final class PlainSpreader {
    private PlainSpreader() {}

    /** Average time per line when the song length is unknown. */
    static final long UNKNOWN_PER_LINE_MS = 3200;

    public static Lyrics spread(List<String> rawLines, long durationMs, String title, String artist) {
        List<String> lines = new ArrayList<>();
        for (String s : rawLines) {
            String t = s == null ? "" : s.strip();
            if (!t.isEmpty()) lines.add(t);
        }
        if (lines.isEmpty()) return Lyrics.empty();
        long begin, span;
        if (durationMs > 0) {
            begin = Math.round(durationMs * 0.05);
            span = Math.max(1, Math.round(durationMs * 0.92) - begin);
        } else {
            begin = 1000;
            span = UNKNOWN_PER_LINE_MS * lines.size();
        }
        double total = 0;
        double[] w = new double[lines.size()];
        for (int i = 0; i < w.length; i++) { w[i] = lines.get(i).length() + 6; total += w[i]; }
        List<Lyrics.Line> out = new ArrayList<>();
        double acc = 0;
        for (int i = 0; i < w.length; i++) {
            long s = begin + Math.round(span * acc / total);
            acc += w[i];
            long e = begin + Math.round(span * acc / total);
            String text = lines.get(i);
            out.add(new Lyrics.Line(i, s, e, text, LrcParser.spreadWords(text, s, e), false));
        }
        return new Lyrics(out, Lyrics.Timing.APPROXIMATE, title, artist, 0);
    }

    public static Lyrics spread(String text, long durationMs) {
        return spread(List.of(text.split("\\r?\\n")), durationMs, "", "");
    }
}
