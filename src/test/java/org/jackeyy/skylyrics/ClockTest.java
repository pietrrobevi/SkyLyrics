package org.jackeyy.skylyrics;

import org.jackeyy.skylyrics.clock.SmoothClock;
import org.jackeyy.skylyrics.clock.TimerClock;
import org.jackeyy.skylyrics.lyrics.LrcParser;
import org.jackeyy.skylyrics.lyrics.Lyrics;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Timing under simulated frame rates and TPS. The "true" song position is a pure function of
 * simulated real time; the device reports it in 20 ms chunks with jitter. Frames arrive at 5 FPS,
 * 144 FPS or with random hitches; "ticks" arrive at a lagging TPS. The lyric line chosen from the
 * clock must match the LRC within 50 ms at every frame.
 */
class ClockTest {
    static final long MS = 1_000_000L;
    static final Lyrics LYRICS;
    static {
        StringBuilder b = new StringBuilder();
        long t = 1000;
        Random r = new Random(1);
        for (int i = 0; i < 80; i++) {
            b.append(String.format("[%02d:%02d.%02d]line %d%n", t / 60000, t / 1000 % 60, t / 10 % 100, i));
            t += 600 + r.nextInt(3500);
        }
        LYRICS = LrcParser.parse(b.toString(), 0);
    }

    /** Simulated audio device: true position advances with real time while playing; reported in 20 ms steps. */
    static final class FakeDevice {
        double base; long startNanos; boolean playing; final Random rng = new Random(7);
        double truePos(long now) { return playing ? base + (now - startNanos) / 1e6 : base; }
        double reported(long now) { double p = truePos(now); return Math.floor(p / 20.0) * 20.0 - rng.nextInt(3); }
        void play(long now) { if (!playing) { startNanos = now; playing = true; } }
        void pause(long now) { if (playing) { base = truePos(now); playing = false; } }
        void seek(double ms, long now) { base = ms; startNanos = now; }
    }

    interface FrameGap { long next(Random r); }

    void run(FrameGap gaps, long tickGapMs, String name) {
        FakeDevice dev = new FakeDevice();
        SmoothClock clock = new SmoothClock(SmoothClock.Params.audio());
        Random r = new Random(name.hashCode());
        long now = 1_000_000_000L;
        dev.play(now);
        clock.seek(0, now);
        clock.setPlaying(true, now);
        long end = now + 240_000 * MS;
        long nextTick = now;
        long nextPause = now + 37_000 * MS, nextSeek = now + 81_000 * MS;
        double maxErr = 0;
        int frames = 0;
        while (now < end) {
            now += gaps.next(r) * MS;
            // "ticks" (low TPS): the clock must not depend on them at all; we only feed device samples here too
            while (nextTick <= now) { nextTick += tickGapMs * MS; clock.sample(dev.reported(nextTick), nextTick); }
            if (now >= nextPause) { // pause 3 s
                dev.pause(now); clock.setPlaying(false, now); clock.sample(dev.reported(now), now);
                now += 3000 * MS;
                dev.play(now); clock.setPlaying(true, now);
                nextPause += 61_000 * MS;
            }
            if (now >= nextSeek) { // user seek
                double target = (nextSeek / MS) % 150_000;
                dev.seek(target, now); clock.seek(target, now);
                nextSeek += 53_000 * MS;
            }
            clock.sample(dev.reported(now), now); // audio thread publishes a reading each write
            double est = clock.estimate(now);
            double truth = dev.truePos(now);
            double err = Math.abs(est - truth);
            maxErr = Math.max(maxErr, err);
            int a = LYRICS.indexAt(Math.round(est));
            int b = LYRICS.indexAt(Math.round(truth));
            if (a != b) {
                // only allowed right at a boundary
                long boundary = LYRICS.line(Math.max(a, b)).startMs();
                assertTrue(Math.abs(truth - boundary) <= 50, name + ": wrong line at " + truth + " (est " + est + ")");
            }
            frames++;
        }
        assertTrue(maxErr <= 50, name + ": max error " + maxErr + " ms");
        assertTrue(frames > 100);
    }

    @Test void fiveFps() { run(r -> 200, 50, "5fps"); }
    @Test void highFps() { run(r -> 7, 50, "144fps"); }
    @Test void hitchesAndLowTps() { run(r -> r.nextInt(10) == 0 ? 400 + r.nextInt(600) : 16, 250, "hitches+4tps"); }
    @Test void randomFrames() { run(r -> 1 + r.nextInt(120), 120, "random"); }

    @Test
    void noVisibleJumpsWhenSmallDrift() {
        SmoothClock c = new SmoothClock(SmoothClock.Params.audio());
        long now = 0;
        c.seek(0, now); c.setPlaying(true, now);
        double prev = 0;
        // device clock running 1.5% fast: corrected by rate, never jumps backwards or forward by more than a frame
        for (int i = 0; i < 2000; i++) {
            now += 16 * MS;
            c.sample(now / 1e6 * 1.015, now);
            double e = c.estimate(now);
            assertTrue(e - prev >= 0, "never runs backwards");
            assertTrue(e - prev < 16 * 1.03 + 0.5 || c.snapCount() > 0, "no jump > frame");
            prev = e;
        }
        assertTrue(Math.abs(c.rate() - 1) <= 0.02 + 1e-9, "rate correction capped at 2%");
    }

    @Test
    void spotifyClockSlewsAndDetectsSeeks() {
        SmoothClock c = new SmoothClock(SmoothClock.Params.spotify());
        long now = 0;
        c.seek(10_000, now); c.setPlaying(true, now);
        now += 2500 * MS;
        double err = c.sample(12_500 + 120, now); // 120 ms drift: below threshold, ignored
        assertEquals(120, err, 1);
        assertEquals(1.0, c.rate(), 1e-9);
        now += 2500 * MS;
        c.sample(15_000 + 400, now); // 400 ms drift: slew, no jump
        assertTrue(c.rate() > 1.0 && c.rate() <= 1.06 + 1e-9);
        assertEquals(0, c.snapCount());
        double before = c.estimate(now);
        assertEquals(15_000, before, 5);
        now += 2500 * MS;
        c.sample(60_000, now); // real seek (> 1.5 s)
        assertEquals(1, c.snapCount());
        assertEquals(60_000, c.estimate(now), 1);
    }

    @Test
    void timerIsWallClockBased() {
        TimerClock t = new TimerClock();
        t.seek(0, 0); t.start(0);
        assertEquals(1000, t.positionMs(1000 * MS));
        t.pause(1000 * MS);
        assertEquals(1000, t.positionMs(5000 * MS));
        t.start(5000 * MS);
        assertEquals(1500, t.positionMs(5500 * MS));
        t.seek(30_000, 6000 * MS);
        assertEquals(30_250, t.positionMs(6250 * MS));
    }
}
