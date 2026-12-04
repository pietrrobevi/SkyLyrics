package org.jackeyy.skylyrics.config;

import org.jackeyy.skylyrics.config.LookStyle.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The 14 built-in looks. */
public final class Presets {
    private Presets() {}

    private static final List<LookStyle> ALL;

    static {
        List<LookStyle> l = new ArrayList<>();
        l.add(cinema());
        l.add(make("Cream Pixel", FontChoice.NORMAL, CaseMode.AS_IS, ColorMode.SOLID,
                0xFFF1D6, 0xC9B79A, 0xFFF1D6, 0xF2C98A, 0x3A2A14, 0xFFC872, Outline.NONE, true, true, Movement.RISE));
        l.add(make("Neon Pink", FontChoice.POPPINS_BOLD, CaseMode.UPPER, ColorMode.GRADIENT,
                0xFFFFFF, 0xFF9AD5, 0xFF4FB8, 0xB45CFF, 0x2A0030, 0xFF3FB0, Outline.THIN, false, true, Movement.ZOOM));
        l.add(make("Aurora", FontChoice.POPPINS_MEDIUM, CaseMode.AS_IS, ColorMode.GRADIENT,
                0xE8FFF6, 0x9ADBC8, 0x5CFFC4, 0x7A8CFF, 0x062A2A, 0x6CFFD0, Outline.THIN, false, true, Movement.FADE));
        l.add(make("Sunset", FontChoice.POPPINS_BOLD, CaseMode.UPPER, ColorMode.GRADIENT,
                0xFFF4E0, 0xFFC7A0, 0xFF8A3C, 0xFF3C78, 0x3A0C10, 0xFF7A3C, Outline.THIN, false, false, Movement.RISE));
        l.add(make("Ocean", FontChoice.POPPINS_MEDIUM, CaseMode.AS_IS, ColorMode.GRADIENT,
                0xE6F7FF, 0x8EC6E6, 0x3CC8FF, 0x2A5CFF, 0x041A30, 0x3CA8FF, Outline.THIN, false, false, Movement.SLIDE));
        l.add(make("Gold", FontChoice.POPPINS_BOLD, CaseMode.UPPER, ColorMode.GRADIENT,
                0xFFF6D0, 0xC9A85A, 0xFFE27A, 0xD99A1E, 0x2A1A00, 0xFFD24A, Outline.THIN, false, true, Movement.ZOOM));
        l.add(make("Ice", FontChoice.POPPINS_LIGHT, CaseMode.UPPER, ColorMode.SOLID,
                0xF2FBFF, 0xA9D4E8, 0xDFF6FF, 0x9FD8FF, 0x0C2436, 0xBDEBFF, Outline.THIN, false, true, Movement.FADE));
        LookStyle inferno = make("Inferno", FontChoice.POPPINS_BOLD, CaseMode.UPPER, ColorMode.PULSE,
                0xFFE9A0, 0xFF8040, 0xFFB000, 0xFF2A00, 0x2A0500, 0xFF5A00, Outline.THICK, false, true, Movement.DROP);
        inferno.particles = Particles.EMBERS; inferno.musicPulse = true;
        l.add(inferno);
        LookStyle rainbow = make("Rainbow", FontChoice.POPPINS_BOLD, CaseMode.UPPER, ColorMode.RAINBOW,
                0xFFFFFF, 0xCCCCCC, 0xFF0000, 0x0000FF, 0x101010, 0xFFFFFF, Outline.THIN, false, false, Movement.ZOOM);
        l.add(rainbow);
        LookStyle retro = make("Retro Wave", FontChoice.GALACTIC, CaseMode.UPPER, ColorMode.GRADIENT,
                0xFFFFFF, 0x9AF2FF, 0xFF2BD6, 0x2BF2FF, 0x1A0033, 0xFF2BD6, Outline.THICK, false, true, Movement.SLIDE);
        retro.font = FontChoice.NORMAL; retro.wide = true; retro.italic = true;
        l.add(retro);
        LookStyle galaxy = make("Galaxy", FontChoice.POPPINS_MEDIUM, CaseMode.AS_IS, ColorMode.GRADIENT,
                0xFFFFFF, 0xB7A6FF, 0x9C7CFF, 0x4FD2FF, 0x0A0420, 0xB59CFF, Outline.THIN, false, true, Movement.FADE);
        galaxy.particles = Particles.MAGIC;
        l.add(galaxy);
        LookStyle karaoke = make("Karaoke", FontChoice.POPPINS_BOLD, CaseMode.AS_IS, ColorMode.SOLID,
                0x4FD8FF, 0xFFFFFF, 0x4FD8FF, 0xFFFFFF, 0x000000, 0x4FD8FF, Outline.THICK, true, false, Movement.TYPEWRITER);
        karaoke.backdrop = Backdrop.SOFT;
        l.add(karaoke);
        l.add(make("Clean White", FontChoice.POPPINS_MEDIUM, CaseMode.AS_IS, ColorMode.SOLID,
                0xFFFFFF, 0xD8D8D8, 0xFFFFFF, 0xFFFFFF, 0x000000, 0xFFFFFF, Outline.NONE, true, false, Movement.FADE));
        ALL = Collections.unmodifiableList(l);
    }

    /** Default look: big clean Poppins Bold capitals, blue-grey coming words, white sung words, thin dark outline, no glow. */
    public static LookStyle cinema() {
        LookStyle s = new LookStyle();
        s.name = "Cinema";
        s.font = FontChoice.POPPINS_BOLD;
        s.bold = false; // Poppins Bold is already bold
        s.caseMode = CaseMode.UPPER;
        s.colorMode = ColorMode.SOLID;
        s.colors = new int[]{0xFFFFFF, 0xB9C6E8, 0xFFFFFF, 0xB9C6E8, 0x0A1230, 0x8FA8FF, 0x000000};
        s.karaoke = true;
        s.outline = Outline.THIN;
        s.shadow = false;
        s.glow = false;
        s.movement = Movement.FADE;
        s.floating = true;
        s.linesBefore = 2;
        s.linesAfter = 2;
        s.sideBrightness = 55;
        return s;
    }

    private static LookStyle make(String name, FontChoice font, CaseMode cm, ColorMode mode, int sung, int upcoming,
                                  int ga, int gb, int outline, int glowColor, Outline ol, boolean shadow, boolean glow, Movement mv) {
        LookStyle s = new LookStyle();
        s.name = name; s.font = font; s.caseMode = cm; s.colorMode = mode;
        s.colors = new int[]{sung, upcoming, ga, gb, outline, glowColor, 0x000000};
        s.outline = ol; s.shadow = shadow; s.glow = glow; s.movement = mv;
        return s;
    }

    public static List<LookStyle> all() { return ALL; }

    public static LookStyle byName(String name) {
        for (LookStyle s : ALL) if (s.name.equalsIgnoreCase(name)) return s.copy();
        return null;
    }
}
