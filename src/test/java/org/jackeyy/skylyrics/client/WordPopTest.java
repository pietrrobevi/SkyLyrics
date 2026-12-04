package org.jackeyy.skylyrics.client;

import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.config.Presets;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Word pop picks the word being sung, across wrapped rows; karaoke colour slides smoothly. */
class WordPopTest {
    @Test
    void wordAtCountsLettersAcrossRows() {
        List<String> rows = List.of("I SEE THE", "LIGHTS ABOVE");
        // letters: I(0) SEE(1-3) THE(4-6) LIGHTS(7-12) ABOVE(13-17)
        assertEquals(0, SkyRenderer.wordAt(rows, 0));
        assertEquals(1, SkyRenderer.wordAt(rows, 3));
        assertEquals(2, SkyRenderer.wordAt(rows, 6));
        assertEquals(3, SkyRenderer.wordAt(rows, 7), "first word of the second row");
        assertEquals(4, SkyRenderer.wordAt(rows, 17));
        assertEquals(-1, SkyRenderer.wordAt(rows, 18));
        assertArrayEquals(new int[]{1, 4}, SkyRenderer.wordRange(rows, 1));
        assertArrayEquals(new int[]{4, 7}, SkyRenderer.wordRange(rows, 2), "word at the end of a row");
        assertArrayEquals(new int[]{7, 13}, SkyRenderer.wordRange(rows, 3));
        assertArrayEquals(new int[]{13, 18}, SkyRenderer.wordRange(rows, 4));
        assertNull(SkyRenderer.wordRange(rows, 5));
    }

    @Test
    void newLookOptionsAreOnAndCopied() {
        LookStyle c = Presets.cinema();
        assertTrue(c.softHalo && c.wordPop && c.blurIn);
        c.softHalo = false; c.wordPop = false; c.blurIn = false;
        LookStyle k = c.copy();
        assertFalse(k.softHalo || k.wordPop || k.blurIn);
    }
}
