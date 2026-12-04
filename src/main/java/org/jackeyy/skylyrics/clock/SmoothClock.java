package org.jackeyy.skylyrics.clock;

/**
 * A song clock that follows one master time source (the audio device's played position,
 * or Spotify's reported progress) and interpolates between readings with System.nanoTime.
 *
 * <p>It never accumulates tick or frame deltas: the estimate is always
 * {@code anchorPos + (now - anchorNanos) * rate}. When a new master reading disagrees with the
 * estimate it is corrected smoothly by adjusting the rate (at most {@code maxRate}, e.g. 2%),
 * and only snaps when the error is larger than {@code snapMs} (a real seek or stall).
 *
 * <p>All methods take explicit nanoTime values so the clock can be tested under simulated
 * frame rates, TPS and pauses. Thread-safe.
 */
public final class SmoothClock {
    public static final class Params {
        public final double deadbandMs;     // errors below this are ignored
        public final double maxRate;        // max |rate - 1|, e.g. 0.02
        public final double horizonMs;      // try to remove the error over roughly this long
        public final double snapMs;         // errors above this snap (seek / discontinuity)

        public Params(double deadbandMs, double maxRate, double horizonMs, double snapMs) {
            this.deadbandMs = deadbandMs; this.maxRate = maxRate; this.horizonMs = horizonMs; this.snapMs = snapMs;
        }

        /** Local audio: tiny deadband, 2% slew, snap above 40 ms (seek / underrun). */
        public static Params audio() { return new Params(3, 0.02, 800, 40); }
        /** Spotify: re-sync only above ~200 ms drift, glide, a jump above 1.5 s is a real seek. */
        public static Params spotify() { return new Params(200, 0.06, 2500, 1500); }
    }

    private final Params p;
    private double anchorPos;
    private long anchorNanos;
    private double rate = 1.0;
    private boolean playing;
    private boolean initialized;
    private double lastError;
    private long snapCount;

    public SmoothClock(Params p) { this.p = p; }

    public synchronized long positionMs(long nowNanos) { return Math.round(estimate(nowNanos)); }

    public synchronized double estimate(long nowNanos) {
        if (!initialized) return 0;
        if (!playing) return anchorPos;
        return anchorPos + (nowNanos - anchorNanos) / 1_000_000.0 * rate;
    }

    /**
     * Feed one master reading: the true position {@code posMs} at time {@code sampleNanos}.
     * @return the error (master - estimate) before correction, in ms
     */
    public synchronized double sample(double posMs, long sampleNanos) {
        if (!initialized || !playing) {
            hardSet(posMs, sampleNanos);
            initialized = true;
            lastError = 0;
            return 0;
        }
        double predicted = estimate(sampleNanos);
        double err = posMs - predicted;
        lastError = err;
        if (Math.abs(err) > p.snapMs) {
            hardSet(posMs, sampleNanos);
            snapCount++;
            return err;
        }
        // re-anchor on the current estimate so the output stays continuous
        anchorPos = predicted;
        anchorNanos = sampleNanos;
        if (Math.abs(err) <= p.deadbandMs) {
            // ease the rate back to 1
            rate = 1.0 + (rate - 1.0) * 0.5;
            if (Math.abs(rate - 1.0) < 1e-4) rate = 1.0;
        } else {
            double want = err / p.horizonMs;
            rate = 1.0 + Math.max(-p.maxRate, Math.min(p.maxRate, want));
        }
        return err;
    }

    /** Explicit seek (user action): snap immediately. */
    public synchronized void seek(double posMs, long nowNanos) {
        hardSet(posMs, nowNanos);
        initialized = true;
    }

    public synchronized void setPlaying(boolean play, long nowNanos) {
        if (play == playing) return;
        if (initialized) {
            anchorPos = estimate(nowNanos);
        }
        anchorNanos = nowNanos;
        playing = play;
        rate = 1.0;
    }

    public synchronized void reset() {
        initialized = false; playing = false; rate = 1; anchorPos = 0; lastError = 0;
    }

    private void hardSet(double posMs, long nanos) {
        anchorPos = posMs;
        anchorNanos = nanos;
        rate = 1.0;
    }

    public synchronized boolean playing() { return playing; }
    public synchronized boolean initialized() { return initialized; }
    public synchronized double rate() { return rate; }
    public synchronized double lastErrorMs() { return lastError; }
    public synchronized long snapCount() { return snapCount; }
}
