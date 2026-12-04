package org.jackeyy.skylyrics;

import org.jackeyy.skylyrics.lyrics.LineWrapper;
import org.jackeyy.skylyrics.lyrics.LrcParser;
import org.jackeyy.skylyrics.lyrics.Lyrics;
import org.jackeyy.skylyrics.lyrics.PlainSpreader;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LrcParserTest {
    @Test
    void basicTagsAndLines() {
        Lyrics l = LrcParser.parse("""
                [ti:Song]
                [ar:Artist]
                [00:01.00]Hello there
                [00:03.50]Second line
                [00:07.25]Third
                """, 10_000);
        assertEquals("Song", l.title());
        assertEquals("Artist", l.artist());
        assertEquals(3, l.size());
        assertEquals(1000, l.line(0).startMs());
        assertEquals(3500, l.line(0).endMs());
        assertEquals(7250, l.line(2).startMs());
        assertFalse(l.approximate());
    }

    @Test
    void offsetTagMovesLinesSooner() {
        Lyrics l = LrcParser.parse("[offset:+500]\n[00:02.00]A\n[00:04.00]B", 0);
        assertEquals(1500, l.line(0).startMs());
        assertEquals(3500, l.line(1).startMs());
        Lyrics m = LrcParser.parse("[offset:-250]\n[00:02.00]A", 0);
        assertEquals(2250, m.line(0).startMs());
    }

    @Test
    void severalTimestampsPerLine() {
        Lyrics l = LrcParser.parse("[00:10.00][00:30.00]Chorus\n[00:20.00]Verse", 0);
        assertEquals(3, l.size());
        assertEquals("Chorus", l.line(0).text());
        assertEquals("Verse", l.line(1).text());
        assertEquals("Chorus", l.line(2).text());
        assertEquals(30_000, l.line(2).startMs());
    }

    @Test
    void enhancedWordTiming() {
        Lyrics l = LrcParser.parse("[00:01.00]<00:01.00>Hel <00:01.50>lo <00:02.00>world <00:03.00>\n[00:04.00]next", 0);
        Lyrics.Line a = l.line(0);
        assertTrue(a.wordTimed());
        assertEquals("Hel lo world", a.text());
        assertEquals(3, a.words().size());
        assertEquals(1500, a.words().get(1).startMs());
        assertEquals(2000, a.words().get(2).startMs());
        assertEquals(3000, a.words().get(2).endMs());
        assertEquals(0.0, a.sungFraction(1000), 1e-9);
        assertEquals(1.0, a.sungFraction(3000), 1e-9);
        assertTrue(a.sungFraction(1750) > 0.2 && a.sungFraction(1750) < 0.7);
    }

    @Test
    void badInputNeverThrows() {
        String junk = "[xx:yy]broken\n[00:99.00]bad seconds\n[00:05.00]ok\n[00:06.00\nnot a tag\n\u0000\u0001";
        Lyrics l = assertDoesNotThrow(() -> LrcParser.parse(junk, 0));
        assertEquals(1, l.size());
        assertEquals("ok", l.line(0).text());
        assertTrue(LrcParser.parse(null, 0).isEmpty());
        assertTrue(LrcParser.parse("", 0).isEmpty());
    }

    @Test
    void blankTimestampEndsPreviousLine() {
        Lyrics l = LrcParser.parse("[00:01.00]Sing\n[00:03.00]\n[00:20.00]Again", 0);
        assertEquals(2, l.size());
        assertEquals(3000, l.line(0).endMs());
    }

    @Test
    void wordsSpreadBySyllablesWhenOnlyLineTimes() {
        Lyrics l = LrcParser.parse("[00:00.00]beautiful day\n[00:03.00]x", 0);
        List<Lyrics.Word> w = l.line(0).words();
        assertEquals(2, w.size());
        long beautiful = w.get(0).endMs() - w.get(0).startMs();
        long day = w.get(1).endMs() - w.get(1).startMs();
        assertTrue(beautiful > day, "3 syllables should take longer than 1");
        assertTrue(w.get(1).endMs() <= 3000);
    }

    @Test
    void longGapDoesNotStretchSweep() {
        Lyrics l = LrcParser.parse("[00:00.00]short line\n[00:30.00]next", 0);
        long lastWordEnd = l.line(0).words().get(l.line(0).words().size() - 1).endMs();
        assertTrue(lastWordEnd < 3000, "karaoke sweep must not crawl over a 30 s instrumental: " + lastWordEnd);
    }

    @Test
    void plainTextIsApproximate() {
        Lyrics l = LrcParser.parse("first line\nsecond line is longer\nthird", 60_000);
        assertTrue(l.approximate());
        assertEquals(3, l.size());
        long d0 = l.line(0).durationMs(), d1 = l.line(1).durationMs();
        assertTrue(d1 > d0, "longer lines get more time");
        assertTrue(l.line(2).endMs() <= 60_000);
        Lyrics u = PlainSpreader.spread("a\nb", 0);
        assertEquals(2, u.size());
    }

    @Test
    void binarySearchMatchesLinearScan() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 500; i++) b.append(String.format("[%02d:%02d.%02d]line %d%n", (i * 1370) / 60000, (i * 1370) / 1000 % 60, (i * 1370) / 10 % 100, i));
        Lyrics l = LrcParser.parse(b.toString(), 0);
        for (long t = -500; t < 700_000; t += 333) {
            int lin = -1;
            for (int i = 0; i < l.size(); i++) if (l.line(i).startMs() <= t) lin = i;
            assertEquals(lin, l.indexAt(t), "t=" + t);
        }
    }

    @Test
    void wrapAt16Chars() {
        List<String> rows = LineWrapper.wrap("PINK AND PURPLE IN THE NIGHT", 16);
        assertEquals(2, rows.size());
        for (String r : rows) assertTrue(r.length() <= 16, r);
        assertEquals(List.of("ABCDEFGH", "IJ"), LineWrapper.wrap("ABCDEFGHIJ", 8));
    }
}
