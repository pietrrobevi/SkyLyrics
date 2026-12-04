package org.jackeyy.skylyrics.config;

import java.util.Arrays;

/** Everything about how lyrics look. Plain mutable fields so Gson can (de)serialise it. */
public final class LookStyle {
    public enum FontChoice {
        NORMAL("Normal", "minecraft:default"),
        CLEAN("Clean", "minecraft:uniform"),
        GALACTIC("Galactic", "minecraft:alt"),
        ILLAGER("Illager", "minecraft:illageralt"),
        POPPINS_BOLD("Poppins Bold", "skylyrics:poppins_bold"),
        POPPINS_MEDIUM("Poppins Medium", "skylyrics:poppins_medium"),
        POPPINS_LIGHT("Poppins Light", "skylyrics:poppins_light");
        public final String label; public final String fontId;
        FontChoice(String l, String id) { label = l; fontId = id; }
        public boolean poppins() { return this == POPPINS_BOLD || this == POPPINS_MEDIUM || this == POPPINS_LIGHT; }
        /** Poppins Bold is already bold: never embolden it again (that smears the glyphs). */
        public boolean allowsFakeBold() { return this != POPPINS_BOLD; }
    }
    public enum CaseMode { AS_IS("As written"), UPPER("UPPER"), LOWER("lower"); public final String label; CaseMode(String l) { label = l; } }
    public enum ColorMode { SOLID("One colour"), GRADIENT("Gradient"), RAINBOW("Rainbow"), PULSE("Pulse"); public final String label; ColorMode(String l) { label = l; } }
    public enum Outline { NONE("None"), THIN("Thin"), THICK("Thick"); public final String label; Outline(String l) { label = l; } }
    public enum Movement { FADE("Fade"), RISE("Rise"), ZOOM("Zoom"), SLIDE("Slide"), TYPEWRITER("Typewriter"), DROP("Drop"); public final String label; Movement(String l) { label = l; } }
    public enum Backdrop { NONE("None"), SOFT("Soft"), BOX("Box"); public final String label; Backdrop(String l) { label = l; } }
    public enum Particles { NONE("None"), SPARKLES("Sparkles"), NOTES("Notes"), EMBERS("Embers"), SNOW("Snow"), MAGIC("Magic"); public final String label; Particles(String l) { label = l; } }

    /** Colour slot indexes. */
    public static final int SUNG = 0, UPCOMING = 1, GRAD_A = 2, GRAD_B = 3, OUTLINE = 4, GLOW = 5, BACKDROP = 6;
    public static final String[] SLOT_NAMES = {"Sung", "Coming", "Gradient A", "Gradient B", "Outline", "Glow", "Backdrop"};

    public String name = "Cinema";
    public FontChoice font = FontChoice.POPPINS_BOLD;
    public boolean bold = false, italic = false, underline = false, strike = false;
    public CaseMode caseMode = CaseMode.UPPER;
    public boolean wide = false;
    public ColorMode colorMode = ColorMode.SOLID;
    public int[] colors = {0xFFFFFF, 0xB9C6E8, 0xFFFFFF, 0xB9C6E8, 0x0A1230, 0x8FA8FF, 0x000000};
    public boolean karaoke = true;
    public Outline outline = Outline.THIN;
    public boolean shadow = true;
    public boolean glow = false;
    public int glowStrength = 50;      // 0..100
    public Movement movement = Movement.FADE;
    public int movementSpeed = 100;    // 50..200 %
    public boolean musicPulse = false;
    public boolean floating = true;
    public Backdrop backdrop = Backdrop.NONE;
    public Particles particles = Particles.NONE;
    public int linesBefore = 2;        // 0..4
    public int linesAfter = 2;         // 0..4
    public int sideBrightness = 55;    // 10..100 %
    /** Soft dark halo around the letters (Outline colour), so they read on bright sky and water. */
    public boolean softHalo = true;
    /** The word being sung lifts and grows a little. */
    public boolean wordPop = true;
    /** Lines come into focus (from a soft blur) as they appear, and soften as they leave. */
    public boolean blurIn = true;

    public LookStyle copy() {
        LookStyle c = new LookStyle();
        c.name = name; c.font = font; c.bold = bold; c.italic = italic; c.underline = underline; c.strike = strike;
        c.caseMode = caseMode; c.wide = wide; c.colorMode = colorMode; c.colors = Arrays.copyOf(colors, 7);
        c.karaoke = karaoke; c.outline = outline; c.shadow = shadow; c.glow = glow; c.glowStrength = glowStrength;
        c.movement = movement; c.movementSpeed = movementSpeed; c.musicPulse = musicPulse; c.floating = floating;
        c.backdrop = backdrop; c.particles = particles; c.linesBefore = linesBefore; c.linesAfter = linesAfter;
        c.sideBrightness = sideBrightness;
        c.softHalo = softHalo; c.wordPop = wordPop; c.blurIn = blurIn;
        return c;
    }

    /** Fix nulls and out-of-range values after loading a hand-edited or old file. */
    public LookStyle sanitize() {
        LookStyle d = new LookStyle();
        if (name == null || name.isBlank()) name = "Custom";
        if (name.length() > 32) name = name.substring(0, 32);
        if (font == null) font = d.font;
        if (caseMode == null) caseMode = d.caseMode;
        if (colorMode == null) colorMode = d.colorMode;
        if (colors == null) colors = d.colors;
        if (colors.length != 7) { int[] n = Arrays.copyOf(d.colors, 7); System.arraycopy(colors, 0, n, 0, Math.min(7, colors.length)); colors = n; }
        for (int i = 0; i < 7; i++) colors[i] &= 0xFFFFFF;
        if (outline == null) outline = d.outline;
        if (movement == null) movement = d.movement;
        if (backdrop == null) backdrop = d.backdrop;
        if (particles == null) particles = d.particles;
        glowStrength = clamp(glowStrength, 0, 100);
        movementSpeed = clamp(movementSpeed, 50, 200);
        linesBefore = clamp(linesBefore, 0, 4);
        linesAfter = clamp(linesAfter, 0, 4);
        sideBrightness = clamp(sideBrightness, 10, 100);
        return this;
    }

    /** Whether the renderer should apply fake bold to this style. */
    public boolean effectiveBold() { return bold && font.allowsFakeBold(); }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    public static String hex(int rgb) { return String.format("%06X", rgb & 0xFFFFFF); }

    public static int parseHex(String s, int fallback) {
        if (s == null) return fallback;
        String t = s.strip();
        if (t.startsWith("#")) t = t.substring(1);
        if (t.length() == 3) t = "" + t.charAt(0) + t.charAt(0) + t.charAt(1) + t.charAt(1) + t.charAt(2) + t.charAt(2);
        if (t.length() != 6) return fallback;
        try { return Integer.parseInt(t, 16); } catch (NumberFormatException e) { return fallback; }
    }
}
