package org.jackeyy.skylyrics.lyrics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tolerant LRC parser.
 * <ul>
 *   <li>[ti:] [ar:] [offset:+/-ms] and other ID tags</li>
 *   <li>several timestamps per line ([00:12.00][01:02.50]text)</li>
 *   <li>enhanced word timing (&lt;mm:ss.xx&gt;word)</li>
 *   <li>bad input: broken timestamps are skipped, never thrown</li>
 *   <li>no timestamps at all: plain text spread over the song by character count (approximate)</li>
 * </ul>
 */
public final class LrcParser {
    private LrcParser() {}

    /** Default time a final line stays when the song length is unknown. */
    static final long LAST_LINE_DEFAULT_MS = 4000;

    private static final Pattern TIME_TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern WORD_TAG = Pattern.compile("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>");
    private static final Pattern ID_TAG = Pattern.compile("^\\[([a-zA-Z#]+):(.*)\\]\\s*$");

    private record Raw(long t, String text) {}

    /** Parse LRC (or plain) text. durationMs may be 0 when unknown. */
    public static Lyrics parse(String content, long durationMs) {
        if (content == null) return Lyrics.empty();
        String title = "", artist = "";
        long offset = 0;
        List<Raw> raws = new ArrayList<>();
        List<String> plain = new ArrayList<>();
        boolean anyTimestamp = false;

        String[] rows = content.replace("﻿", "").split("\\r?\\n|\\r");
        for (String row0 : rows) {
            String row = row0.strip();
            if (row.isEmpty()) continue;
            Matcher idm = ID_TAG.matcher(row);
            if (idm.matches() && !TIME_TAG.matcher(row).lookingAt()) {
                String key = idm.group(1).toLowerCase(Locale.ROOT);
                String val = idm.group(2).strip();
                switch (key) {
                    case "ti" -> title = val;
                    case "ar" -> artist = val;
                    case "offset" -> offset = parseLongSafe(val.replace("+", ""));
                    default -> { }
                }
                continue;
            }
            Matcher tm = TIME_TAG.matcher(row);
            List<Long> times = new ArrayList<>();
            int pos = 0;
            while (tm.find(pos) && tm.start() == pos) {
                long t = toMs(tm.group(1), tm.group(2), tm.group(3));
                if (t >= 0) times.add(t);
                pos = tm.end();
                // allow whitespace between stacked timestamps
                while (pos < row.length() && row.charAt(pos) == ' ' && pos + 1 < row.length() && row.charAt(pos + 1) == '[') pos++;
            }
            if (times.isEmpty()) {
                if (row.startsWith("[") && row.indexOf(']') > 0 && TIME_TAG.matcher(row).find()) continue; // malformed
                plain.add(stripTags(row));
                continue;
            }
            anyTimestamp = true;
            String text = row.substring(pos);
            for (long t : times) raws.add(new Raw(t, text));
        }

        if (!anyTimestamp) {
            return PlainSpreader.spread(plain, durationMs, title, artist);
        }

        // apply offset: positive offset = lyrics appear sooner
        final long off = offset;
        raws.replaceAll(r -> new Raw(Math.max(0, r.t - off), r.text));
        raws.sort((a, b) -> Long.compare(a.t, b.t));

        List<Lyrics.Line> lines = new ArrayList<>();
        for (int i = 0; i < raws.size(); i++) {
            Raw r = raws.get(i);
            String visible = stripTags(r.text).strip();
            if (visible.isEmpty()) continue; // blank timestamp = gap marker, only ends the previous line
            long next = -1;
            for (int j = i + 1; j < raws.size(); j++) {
                if (raws.get(j).t > r.t) { next = raws.get(j).t; break; }
            }
            long end;
            if (next > 0) end = next;
            else if (durationMs > r.t) end = Math.min(durationMs, r.t + Math.max(LAST_LINE_DEFAULT_MS, estimateSingMs(visible) + 1500));
            else end = r.t + Math.max(LAST_LINE_DEFAULT_MS, estimateSingMs(visible) + 1500);
            List<Lyrics.Word> words = parseWordTiming(r.text, r.t, end, off);
            boolean wordTimed = words != null;
            if (words == null) words = spreadWords(visible, r.t, end);
            lines.add(new Lyrics.Line(lines.size(), r.t, end, visible, words, wordTimed));
        }
        return new Lyrics(lines, Lyrics.Timing.SYNCED, title, artist, offset);
    }

    /** Returns null if the text has no usable enhanced word tags. */
    static List<Lyrics.Word> parseWordTiming(String text, long lineStart, long lineEnd, long offset) {
        Matcher m = WORD_TAG.matcher(text);
        List<long[]> tags = new ArrayList<>(); // [time, tagStart, tagEnd]
        while (m.find()) {
            long t = toMs(m.group(1), m.group(2), m.group(3));
            if (t < 0) continue;
            tags.add(new long[]{Math.max(0, t - offset), m.start(), m.end()});
        }
        if (tags.isEmpty()) return null;
        List<Lyrics.Word> out = new ArrayList<>();
        // text before first tag is sung at line start
        String lead = text.substring(0, (int) tags.get(0)[1]).strip();
        if (!lead.isEmpty()) out.add(new Lyrics.Word(lead, lineStart, Math.max(lineStart + 1, tags.get(0)[0])));
        for (int i = 0; i < tags.size(); i++) {
            long[] tag = tags.get(i);
            int from = (int) tag[2];
            int to = i + 1 < tags.size() ? (int) tags.get(i + 1)[1] : text.length();
            String w = text.substring(from, to).strip();
            long s = Math.max(lineStart, tag[0]);
            long e = i + 1 < tags.size() ? Math.max(s + 1, tags.get(i + 1)[0]) : Math.max(s + 1, Math.min(lineEnd, s + estimateSingMs(w) + 300));
            if (w.isEmpty()) continue; // a trailing tag only marks the end of the previous word
            for (String piece : w.split("\\s+")) {
                if (!piece.isEmpty()) out.add(new Lyrics.Word(piece, s, e));
            }
        }
        // stretch each word's end to the next word's start when the tag only marked starts
        for (int i = 0; i + 1 < out.size(); i++) {
            Lyrics.Word a = out.get(i), b = out.get(i + 1);
            if (a.endMs() < b.startMs() && a.startMs() == a.endMs() - 1) out.set(i, new Lyrics.Word(a.text(), a.startMs(), b.startMs()));
        }
        return out.isEmpty() ? null : out;
    }

    /**
     * Spread the words of a line over the time it is sung, weighted by syllables.
     * The sing window is shorter than the whole line slot, so an instrumental gap after a line
     * does not make the karaoke sweep crawl.
     */
    public static List<Lyrics.Word> spreadWords(String text, long start, long end) {
        String[] parts = text.strip().split("\\s+");
        List<Lyrics.Word> out = new ArrayList<>();
        if (parts.length == 0 || (parts.length == 1 && parts[0].isEmpty())) return out;
        long slot = Math.max(1, end - start);
        long window = Math.min((long) (slot * 0.92), Math.max(700, estimateSingMs(text)));
        double total = 0;
        double[] w = new double[parts.length];
        for (int i = 0; i < parts.length; i++) { w[i] = syllables(parts[i]) + 0.35 * parts[i].length() / 4.0; total += w[i]; }
        double acc = 0;
        for (int i = 0; i < parts.length; i++) {
            long s = start + Math.round(window * acc / total);
            acc += w[i];
            long e = start + Math.round(window * acc / total);
            out.add(new Lyrics.Word(parts[i], s, Math.max(s + 1, e)));
        }
        return out;
    }

    /** Rough time needed to sing a text: ~260 ms per syllable. */
    public static long estimateSingMs(String text) {
        int syl = 0;
        for (String p : text.strip().split("\\s+")) if (!p.isEmpty()) syl += syllables(p);
        return Math.max(400, syl * 260L);
    }

    static int syllables(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        int count = 0;
        boolean prevVowel = false;
        for (int i = 0; i < w.length(); i++) {
            boolean v = "aeiouyåäöéèêáàíóúüæø".indexOf(w.charAt(i)) >= 0;
            if (v && !prevVowel) count++;
            prevVowel = v;
        }
        if (count > 1 && w.endsWith("e") && !w.endsWith("le")) count--;
        return Math.max(1, count);
    }

    static String stripTags(String s) {
        return WORD_TAG.matcher(s).replaceAll("").replaceAll("\\s{2,}", " ");
    }

    static long toMs(String mm, String ss, String frac) {
        try {
            long m = Long.parseLong(mm);
            long s = Long.parseLong(ss);
            if (s >= 60) return -1;
            long f = 0;
            if (frac != null && !frac.isEmpty()) {
                f = Long.parseLong(frac);
                if (frac.length() == 1) f *= 100;
                else if (frac.length() == 2) f *= 10;
            }
            return (m * 60 + s) * 1000 + f;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long parseLongSafe(String s) {
        try { return Long.parseLong(s.strip()); } catch (Exception e) { return 0; }
    }
}
