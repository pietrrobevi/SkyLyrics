package org.jackeyy.skylyrics;

import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.layout.Projector;
import org.jackeyy.skylyrics.layout.ScatterLayout;
import org.jackeyy.skylyrics.layout.SkyScene;
import org.jackeyy.skylyrics.lyrics.LrcParser;
import org.jackeyy.skylyrics.lyrics.Lyrics;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class LayoutTest {
    static final SkyScene.TextMeasure MEASURE = row -> row.length() * 7.0; // Poppins Bold caps are ~7 px wide

    static ScatterLayout layout(long seed, double aspect, int sizePercent, Lyrics lyr) {
        double rowFrac = 0.03 * sizePercent / 100.0;
        return new ScatterLayout(seed, 0, 0, 6, i -> {
            List<String> rows = SkyScene.rowsFor(lyr.line(i).text(), new LookStyle(), 16);
            return new ScatterLayout.Box(SkyScene.boxWidth(rows, MEASURE, rowFrac, aspect), SkyScene.boxHeight(rows.size(), rowFrac, 100));
        });
    }

    static Lyrics randomLyrics(long seed, int n) {
        Random r = new Random(seed);
        String[] words = {"love", "night", "sky", "pink", "purple", "floating", "high", "where", "nobody", "goes", "sing", "it", "with", "me", "one", "more", "time", "lights", "town"};
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            int wc = 1 + r.nextInt(7);
            StringBuilder line = new StringBuilder();
            for (int k = 0; k < wc; k++) line.append(k == 0 ? "" : " ").append(words[r.nextInt(words.length)]);
            long t = 1000 + i * 2500L;
            b.append(String.format("[%02d:%02d.00]%s%n", t / 60000, t / 1000 % 60, line));
        }
        return LrcParser.parse(b.toString(), 0);
    }

    @Test
    void scatterInsideZoneNoSameThirdNoOverlap() {
        for (double aspect : new double[]{16 / 9.0, 4 / 3.0, 21 / 9.0, 1.0}) {
            for (int size : new int[]{100, 200, 300}) {
                for (long seed = 1; seed <= 30; seed++) {
                    Lyrics lyr = randomLyrics(seed, 60);
                    ScatterLayout s = layout(seed, aspect, size, lyr);
                    for (int i = 0; i < lyr.size(); i++) {
                        ScatterLayout.Spot p = s.spot(i);
                        String ctx = "aspect " + aspect + " size " + size + " seed " + seed + " line " + i;
                        assertTrue(p.cx() - p.w() / 2 >= ScatterLayout.X_MIN - 1e-9 && p.cx() + p.w() / 2 <= ScatterLayout.X_MAX + 1e-9, ctx + " x out of range " + p);
                        assertTrue(p.cy() - p.h() / 2 >= ScatterLayout.Y_MIN - 1e-9 && p.cy() + p.h() / 2 <= ScatterLayout.Y_MAX + 1e-9, ctx + " y out of range " + p);
                        assertTrue(Math.abs(p.tiltDeg()) <= 6 + 1e-9);
                        if (i > 0) {
                            assertNotEquals(s.spot(i - 1).third(), p.third(), ctx + " same third twice");
                            assertEquals(p.third(), ScatterLayout.thirdOf(p.cx(), ScatterLayout.X_MIN, ScatterLayout.X_MAX), ctx + " third matches centre");
                        }

                    }
                }
            }
        }
    }

    /** What the player sees: at any moment, the lines on screen (at their real size) do not overlap. */
    @Test
    void visibleLinesNeverOverlap() {
        int overlaps = 0, frames = 0; String firstHit = null;
        for (double aspect : new double[]{16 / 9.0, 16 / 10.0, 21 / 9.0}) {
            for (int size : new int[]{100, 150, 200}) {
                for (long seed = 1; seed <= 12; seed++) {
                    Lyrics lyr = randomLyrics(seed, 40);
                    SkyConfig c = cfg();
                    c.position.sizePercent = size;
                    c.position.lean = 0; // tilt allowance is extra padding; test the plain boxes
                    SkyScene scene = new SkyScene();
                    for (long t = 0; t < 100_000; t += 97) {
                        List<SkyScene.Placement> ps = scene.compose(lyr, t, seed, c, MEASURE, aspect, 0);
                        for (int a = 0; a < ps.size(); a++) for (int b = a + 1; b < ps.size(); b++) {
                            SkyScene.Placement x = ps.get(a), y = ps.get(b);
                            if (x.alpha() < 0.08 || y.alpha() < 0.08) continue; // fading in/out
                            double xw = SkyScene.boxWidth(x.rows(), MEASURE, x.rowFrac(), aspect) * x.scale(), yw = SkyScene.boxWidth(y.rows(), MEASURE, y.rowFrac(), aspect) * y.scale();
                            double xh = SkyScene.boxHeight(x.rows().size(), x.rowFrac(), 100) * x.scale(), yh = SkyScene.boxHeight(y.rows().size(), y.rowFrac(), 100) * y.scale();
                            boolean hit = Math.abs(x.cx() - y.cx()) * 2 < xw + yw && Math.abs(x.cy() - y.cy()) * 2 < xh + yh;
                            if (hit) { overlaps++; if (firstHit == null) firstHit = "aspect " + aspect + " size " + size + " seed " + seed + " t " + t + ": lines " + x.index() + " and " + y.index(); }
                            frames++;
                        }
                    }
                }
            }
        }
        System.out.println("OVERLAP-STATS " + overlaps + " / " + frames + " first: " + firstHit);
        assertEquals(0, overlaps, "visible lines overlap: " + firstHit);
    }

    @Test
    void scatterIsDeterministic() {
        Lyrics lyr = randomLyrics(3, 40);
        ScatterLayout a = layout(42, 16 / 9.0, 200, lyr);
        ScatterLayout b = layout(42, 16 / 9.0, 200, lyr);
        // b computed starting from the end (like a seek), a from the start
        ScatterLayout.Spot late = b.spot(35);
        for (int i = 0; i < 40; i++) assertEquals(a.spot(i), b.spot(i));
        assertEquals(a.spot(35), late);
        b.invalidate();
        assertEquals(a.spot(20), b.spot(20), "replay shows the same layout");
        ScatterLayout c = layout(43, 16 / 9.0, 200, lyr);
        boolean differs = false;
        for (int i = 0; i < 10; i++) differs |= !a.spot(i).equals(c.spot(i));
        assertTrue(differs, "another song gets another layout");
    }

    @Test
    void scatterUsesTheWholeWidth() {
        Lyrics lyr = randomLyrics(9, 60);
        ScatterLayout s = layout(9, 16 / 9.0, 200, lyr);
        int[] count = new int[3];
        for (int i = 0; i < 60; i++) count[s.spot(i).third()]++;
        for (int c : count) assertTrue(c >= 10, "every third is used: " + java.util.Arrays.toString(count));
    }

    @Test
    void projectorRoundTrip() {
        Random r = new Random(5);
        for (int k = 0; k < 500; k++) {
            Projector.Camera cam = new Projector.Camera(new Projector.Vec(r.nextDouble() * 100, 64 + r.nextDouble() * 50, r.nextDouble() * 100),
                    r.nextDouble() * 720 - 360, r.nextDouble() * 170 - 85, 30 + r.nextDouble() * 80, 0.8 + r.nextDouble() * 1.6);
            double sx = 0.08 + r.nextDouble() * 0.84, sy = 0.08 + r.nextDouble() * 0.47;
            Projector.Vec w = Projector.screenToWorld(sx, sy, 40, cam);
            double[] back = Projector.worldToScreen(w, cam);
            assertNotNull(back);
            assertEquals(sx, back[0], 1e-9);
            assertEquals(sy, back[1], 1e-9);
            assertEquals(40, w.sub(cam.eye()).length(), 1e-9);
        }
    }

    @Test
    void minecraftDirectionConventions() {
        Projector.Camera south = new Projector.Camera(new Projector.Vec(0, 0, 0), 0, 0, 70, 16 / 9.0);
        Projector.Vec ahead = Projector.screenToWorld(0.5, 0.5, 10, south);
        assertEquals(10, ahead.z(), 1e-9); // yaw 0 looks toward +Z
        Projector.Vec right = Projector.screenToWorld(0.9, 0.5, 10, south);
        assertTrue(right.x() < 0, "screen right is -X when facing south");
        Projector.Vec up = Projector.screenToWorld(0.5, 0.1, 10, south);
        assertTrue(up.y() > 0, "top of the screen is up");
        Projector.Camera west = new Projector.Camera(new Projector.Vec(0, 0, 0), 90, 0, 70, 16 / 9.0);
        assertEquals(-10, Projector.screenToWorld(0.5, 0.5, 10, west).x(), 1e-9); // yaw 90 looks toward -X
        Projector.Camera down = new Projector.Camera(new Projector.Vec(0, 0, 0), 0, 45, 70, 16 / 9.0);
        assertTrue(Projector.screenToWorld(0.5, 0.5, 10, down).y() < 0, "positive pitch looks down");
    }

    @Test
    void scaleKeepsApparentSize() {
        double near = Projector.scaleForRowFraction(0.06, 10, 70);
        double far = Projector.scaleForRowFraction(0.06, 40, 70);
        assertEquals(4.0, far / near, 1e-9);
    }

    // ------------------------------------------------------------------ scene (renderer logic)
    static SkyConfig cfg() { return new SkyConfig().sanitize(); }

    @Test
    void sceneKeepsFourToFiveLinesAndCurrentIsBiggest() {
        Lyrics lyr = randomLyrics(11, 30);
        SkyScene scene = new SkyScene();
        SkyConfig c = cfg();
        for (long t = 12_000; t < 60_000; t += 137) {
            List<SkyScene.Placement> ps = scene.compose(lyr, t, 1, c, MEASURE, 16 / 9.0, 0);
            long visible = ps.stream().filter(p -> p.alpha() > 0.05).count();
            assertTrue(visible <= 6, "t=" + t + " too many lines " + visible);
            SkyScene.Placement cur = ps.stream().filter(SkyScene.Placement::current).findFirst().orElse(null);
            if (cur == null) continue;
            for (SkyScene.Placement p : ps) if (!p.current() && Math.abs(p.role()) >= 1) {
                double shrunk = scene.scatter().spot(cur.index()).scale();
                assertTrue(p.scale() < cur.scale() || shrunk < 1, "current line is the biggest");
                assertTrue(p.alpha() <= cur.alpha() + 1e-9 || cur.alpha() < 0.99, "and the brightest");
            }
            // every placement inside the lyrics zone (upper half)
            for (SkyScene.Placement p : ps) assertTrue(p.cy() <= 0.56, "line in the upper half: " + p.cy());
        }
        // mid-song there are 4-5 lines on screen
        List<SkyScene.Placement> ps = scene.compose(lyr, 30_000, 1, c, MEASURE, 16 / 9.0, 0);
        long n = ps.stream().filter(p -> p.alpha() > 0.05).count();
        assertTrue(n >= 4 && n <= 5, "lines on screen: " + n);
    }

    @Test
    void distanceChangesSizeOnlyWhenSameSizeIsOff() {
        Lyrics lyr = randomLyrics(5, 20);
        SkyConfig c = cfg();
        java.util.function.IntFunction<Double> rowAt = d -> {
            c.position.distance = d;
            return find(new SkyScene().compose(lyr, 20_000, 3, c, MEASURE, 16 / 9.0, 0), lyr.indexAt(20_000 + c.player.leadInMs)).rowFrac();
        };
        assertTrue(c.position.constantSize, "spec default: same size at any distance");
        assertEquals(rowAt.apply(10), rowAt.apply(80), 1e-12, "same size on: distance keeps the size on screen");
        c.position.constantSize = false;
        double near = rowAt.apply(20), ref = rowAt.apply(40), far = rowAt.apply(80);
        assertEquals(2.0, near / ref, 1e-9, "half as far looks twice as big");
        assertEquals(0.5, far / ref, 1e-9, "twice as far looks half as big");
        assertEquals(3.0, rowAt.apply(3) / ref, 1e-9, "never more than 3x (stays readable)");
        // the same scene object picks up a distance change right away (layout cache key)
        SkyScene one = new SkyScene();
        c.position.distance = 40;
        double a = one.compose(lyr, 20_000, 3, c, MEASURE, 16 / 9.0, 0).get(0).rowFrac();
        c.position.distance = 20;
        double b = one.compose(lyr, 20_000, 3, c, MEASURE, 16 / 9.0, 0).get(0).rowFrac();
        assertEquals(2.0, b / a, 1e-9);
    }

    @Test
    void leadInRevealAndPastLinesStayInPlace() {
        Lyrics lyr = LrcParser.parse("[00:01.00]one two three\n[00:04.00]four five six\n[00:07.00]seven\n[00:10.00]eight", 0);
        SkyConfig c = cfg();
        SkyScene scene = new SkyScene();
        // 220 ms lead-in: line 1 is "current" visually just before 4.000
        SkyScene.Placement early = find(scene.compose(lyr, 3_800, 9, c, MEASURE, 1.77, 0), 1);
        assertTrue(early.current(), "line appears before it is sung (lead-in)");
        assertEquals(0, early.sung(), 1e-9, "but nothing is sung yet");
        SkyScene.Placement a = find(scene.compose(lyr, 4_500, 9, c, MEASURE, 1.77, 0), 1);
        SkyScene.Placement b = find(scene.compose(lyr, 8_000, 9, c, MEASURE, 1.77, 0), 1);
        assertEquals(a.cx(), b.cx(), 0.01, "scatter: older lines stay where they appeared");
        assertTrue(b.alpha() < a.alpha());
    }

    @Test
    void revealDurationsFollowLineLength() {
        LookStyle look = new LookStyle();
        assertEquals(180, SkyScene.reveal(new Lyrics.Line(0, 0, 300, "x", List.of(), false), look));
        assertEquals(700, SkyScene.reveal(new Lyrics.Line(0, 0, 10_000, "x", List.of(), false), look));
        assertEquals(350, SkyScene.reveal(new Lyrics.Line(0, 0, 1000, "x", List.of(), false), look));
    }

    @Test
    void shortLinesDoNotFlashAndGapsHide() {
        Lyrics lyr = LrcParser.parse("[00:01.00]quick\n[00:01.20]lines\n[00:01.40]here\n[00:01.60]now\n[00:30.00]after gap", 0);
        SkyConfig c = cfg();
        c.look.linesBefore = 0;
        c.look.linesAfter = 0; // no "coming" pre-roll: the line first appears when it starts
        SkyScene scene = new SkyScene();
        // line 0 is current for only 200 ms but still visible ~600 ms after it appeared
        SkyScene.Placement p = find(scene.compose(lyr, 1_500, 1, c, MEASURE, 1.77, 0), 0);
        assertNotNull(p, "short line must not vanish instantly");
        // in the instrumental gap everything is hidden after the max hold
        List<SkyScene.Placement> gap = scene.compose(lyr, 15_000, 1, c, MEASURE, 1.77, 0);
        assertTrue(gap.stream().allMatch(x -> x.alpha() < 0.05 || x.index() == 4), "gap hides lyrics: " + gap);
        // and the next line comes back before it is sung
        assertNotNull(find(scene.compose(lyr, 29_900, 1, c, MEASURE, 1.77, 0), 4));
    }

    @Test
    void sceneIsPureFunctionOfTime() {
        Lyrics lyr = randomLyrics(21, 30);
        SkyConfig c = cfg();
        SkyScene a = new SkyScene(), b = new SkyScene();
        // b "plays" with many frames; a jumps straight to t (seek): same result
        for (long t = 0; t < 40_000; t += 16) b.compose(lyr, t, 5, c, MEASURE, 1.77, 0);
        assertEquals(a.compose(lyr, 40_000, 5, c, MEASURE, 1.77, 0), b.compose(lyr, 40_000, 5, c, MEASURE, 1.77, 0));
    }

    @Test
    void trailAndStraightArrangements() {
        Lyrics lyr = randomLyrics(4, 20);
        SkyConfig c = cfg();
        c.position.arrangement = SkyConfig.Arrangement.STRAIGHT;
        List<SkyScene.Placement> ps = new SkyScene().compose(lyr, 20_000, 1, c, MEASURE, 1.77, 0);
        double x0 = ps.get(0).cx();
        for (SkyScene.Placement p : ps) assertEquals(x0, p.cx(), 0.01, "single column");
        c.position.arrangement = SkyConfig.Arrangement.TRAIL;
        ps = new SkyScene().compose(lyr, 20_000, 1, c, MEASURE, 1.77, 0);
        for (int i = 1; i < ps.size(); i++) assertTrue(ps.get(i).cx() > ps.get(i - 1).cx(), "stepped arc");
    }

    @Test
    void hideLyricsHidesAll() {
        SkyConfig c = cfg();
        c.player.hideLyrics = true;
        assertTrue(new SkyScene().compose(randomLyrics(1, 5), 3000, 1, c, MEASURE, 1.77, 0).isEmpty());
    }

    static SkyScene.Placement find(List<SkyScene.Placement> ps, int idx) {
        for (SkyScene.Placement p : ps) if (p.index() == idx) return p;
        return null;
    }
}
