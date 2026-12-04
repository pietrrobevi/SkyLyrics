package org.jackeyy.skylyrics.lyrics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable, time-sorted lyrics. All times are milliseconds on the song clock.
 */
public final class Lyrics {
    /** A single word (or syllable group) with its own timing, used for the karaoke sweep. */
    public record Word(String text, long startMs, long endMs) {}

    /** One lyric line. {@code endMs} is when the line stops being "current". */
    public record Line(int index, long startMs, long endMs, String text, List<Word> words, boolean wordTimed) {
        public long durationMs() { return Math.max(1, endMs - startMs); }

        /** Fraction (0..1) of characters that are sung at time t, following word timing. */
        public double sungFraction(long t) {
            if (t <= startMs) return 0;
            if (t >= endMs) return 1;
            int total = 0;
            for (Word w : words) total += w.text().length();
            if (total == 0) return (double) (t - startMs) / durationMs();
            double sung = 0;
            for (Word w : words) {
                int len = w.text().length();
                if (t >= w.endMs()) sung += len;
                else if (t > w.startMs()) sung += len * (double) (t - w.startMs()) / Math.max(1, w.endMs() - w.startMs());
            }
            return Math.min(1, sung / total);
        }

        /** Number of whole words already reached at time t. */
        public int wordsReached(long t) {
            int n = 0;
            for (Word w : words) if (t >= w.startMs()) n++;
            return n;
        }
    }

    public enum Timing { SYNCED, APPROXIMATE }

    private final List<Line> lines;
    private final Timing timing;
    private final String title;
    private final String artist;
    private final long fileOffsetMs;
    private final long[] starts;

    public Lyrics(List<Line> lines, Timing timing, String title, String artist, long fileOffsetMs) {
        List<Line> sorted = new ArrayList<>(lines);
        sorted.sort((a, b) -> Long.compare(a.startMs(), b.startMs()));
        // re-index after sorting so index == position
        List<Line> reindexed = new ArrayList<>(sorted.size());
        for (int i = 0; i < sorted.size(); i++) {
            Line l = sorted.get(i);
            reindexed.add(new Line(i, l.startMs(), l.endMs(), l.text(), l.words(), l.wordTimed()));
        }
        this.lines = Collections.unmodifiableList(reindexed);
        this.timing = timing;
        this.title = title == null ? "" : title;
        this.artist = artist == null ? "" : artist;
        this.fileOffsetMs = fileOffsetMs;
        this.starts = new long[reindexed.size()];
        for (int i = 0; i < starts.length; i++) starts[i] = reindexed.get(i).startMs();
    }

    public static Lyrics empty() { return new Lyrics(List.of(), Timing.APPROXIMATE, "", "", 0); }

    public List<Line> lines() { return lines; }
    public int size() { return lines.size(); }
    public boolean isEmpty() { return lines.isEmpty(); }
    public Line line(int i) { return (i < 0 || i >= lines.size()) ? null : lines.get(i); }
    public Timing timing() { return timing; }
    public boolean approximate() { return timing == Timing.APPROXIMATE; }
    public String title() { return title; }
    public String artist() { return artist; }
    /** The [offset:] tag value, already applied to all line times. Informational only. */
    public long fileOffsetMs() { return fileOffsetMs; }

    /**
     * Binary search: index of the last line whose start is &lt;= t, or -1 if t is before the first line.
     * O(log n), independent of how often it is called (no counting, no per-frame state).
     */
    public int indexAt(long t) {
        int lo = 0, hi = starts.length - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (starts[mid] <= t) { ans = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return ans;
    }

    public long lastEndMs() { return lines.isEmpty() ? 0 : lines.get(lines.size() - 1).endMs(); }
}
