package org.jackeyy.skylyrics.audio;

/** A soft three-note chime (generated, 0.9 s) for the "Test sound" button. */
public final class Chime implements PcmSource {
    private final int rate;
    private final int total;
    private int pos;
    private static final double[] NOTES = {659.25, 783.99, 1046.5};

    public Chime(int rate) { this.rate = rate; this.total = rate * 9 / 10; }

    @Override public int sampleRate() { return rate; }
    @Override public int channels() { return 2; }
    @Override public long durationMs() { return 900; }

    @Override
    public int read(short[] dst) {
        if (pos >= total) return -1;
        int frames = Math.min(dst.length / 2, total - pos);
        for (int f = 0; f < frames; f++) {
            double t = (pos + f) / (double) rate;
            double v = 0;
            for (int k = 0; k < NOTES.length; k++) {
                double start = k * 0.15;
                if (t < start) continue;
                double tt = t - start;
                double env = Math.min(1, tt * 200) * Math.exp(-tt * 5);
                v += Math.sin(2 * Math.PI * NOTES[k] * tt) * env * 0.28;
            }
            short s = (short) Math.round(Math.max(-1, Math.min(1, v)) * 32767);
            dst[2 * f] = s;
            dst[2 * f + 1] = s;
        }
        pos += frames;
        return frames * 2;
    }

    @Override public void seekMs(long ms) { pos = (int) Math.min(total, ms * rate / 1000); }
    @Override public void close() { }
}
