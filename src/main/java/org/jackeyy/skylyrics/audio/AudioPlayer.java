package org.jackeyy.skylyrics.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Plays one PcmSource through a Java Sound SourceDataLine on its own thread.
 *
 * <p>Master clock: the device's played frame position ({@link SourceDataLine#getLongFramePosition()})
 * minus the estimated output latency. The buffer is small (about 120 ms) so pause and seek react fast.
 * After every write the thread publishes (position, nanoTime) which the lyric clock follows.
 */
public final class AudioPlayer {
    public static final int BUFFER_MS = 120;
    public static final int CHUNK_MS = 20;

    public interface Listener {
        void onEnd();
        void onError(String message, Throwable t);
    }

    public record ClockSample(double positionMs, long nanos, boolean valid) {}

    private final PcmSource src;
    private final Listener listener;
    private final Thread thread;
    private volatile boolean stopRequested;
    private volatile boolean paused;
    private final AtomicLong seekRequest = new AtomicLong(-1);
    private volatile float targetGain = 1f;
    private volatile ClockSample clock = new ClockSample(0, System.nanoTime(), false);
    private volatile double level;            // smoothed RMS 0..1 (music pulse)
    private volatile double latencyMs;        // estimated output latency
    private volatile double manualLatencyMs;
    private volatile String deviceInfo = "";
    private volatile boolean opened;

    public AudioPlayer(PcmSource src, float gain, Listener listener) {
        this.src = src;
        this.listener = listener;
        this.targetGain = gain;
        this.thread = new Thread(this::runSafe, "SkyLyrics-Audio");
        this.thread.setDaemon(true);
        this.thread.setPriority(Thread.MAX_PRIORITY - 1);
    }

    public void start() { thread.start(); }

    public void setGain(float g) { targetGain = Math.max(0f, Math.min(1f, g)); }
    public void setPaused(boolean p) { paused = p; }
    public boolean paused() { return paused; }
    public void seek(long ms) { seekRequest.set(Math.max(0, ms)); }
    public void stop() { stopRequested = true; thread.interrupt(); }
    public void setManualLatency(double ms) { manualLatencyMs = ms; }

    public ClockSample clock() { return clock; }
    public double level() { return level; }
    public double latencyMs() { return latencyMs + manualLatencyMs; }
    public String deviceInfo() { return deviceInfo; }
    public boolean opened() { return opened; }
    public long durationMs() { return src.durationMs(); }
    public boolean alive() { return thread.isAlive(); }

    private void runSafe() {
        try {
            run();
        } catch (LineUnavailableException e) {
            listener.onError("Could not open the audio device: " + e.getMessage(), e);
        } catch (Throwable t) {
            if (!stopRequested) listener.onError("Audio stopped: " + t.getMessage(), t);
        } finally {
            src.close();
        }
    }

    private void run() throws Exception {
        int rate = src.sampleRate(), ch = src.channels();
        AudioFormat fmt = new AudioFormat(rate, 16, ch, true, false);
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
        if (!AudioSystem.isLineSupported(info)) throw new LineUnavailableException("format " + fmt + " not supported");
        SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info);
        int frameBytes = 2 * ch;
        int bufBytes = Math.max(frameBytes * 256, rate * BUFFER_MS / 1000 * frameBytes);
        line.open(fmt, bufBytes);
        opened = true;
        int realBuf = line.getBufferSize();
        deviceInfo = rate + " Hz, " + ch + " ch, buffer " + (realBuf / frameBytes * 1000 / rate) + " ms";
        try {
            line.start();
            int chunkFrames = Math.max(64, rate * CHUNK_MS / 1000);
            short[] pcm = new short[chunkFrames * ch];
            byte[] out = new byte[pcm.length * 2];
            float gain = targetGain;
            double posBaseMs = 0;
            long frameBase = line.getLongFramePosition();
            long framesWritten = 0;
            boolean lineRunning = true;
            int lagSamples = 0;
            double lagSum = 0;
            while (!stopRequested) {
                long seek = seekRequest.getAndSet(-1);
                if (seek >= 0) {
                    line.stop();
                    line.flush();
                    src.seekMs(seek);
                    posBaseMs = seek;
                    frameBase = line.getLongFramePosition();
                    framesWritten = 0;
                    clock = new ClockSample(seek, System.nanoTime(), true);
                    if (!paused) line.start();
                    lineRunning = !paused;
                }
                if (paused) {
                    if (lineRunning) { line.stop(); lineRunning = false; }
                    publish(line, frameBase, posBaseMs, rate);
                    try { Thread.sleep(10); } catch (InterruptedException ie) { if (stopRequested) break; }
                    continue;
                }
                if (!lineRunning) { line.start(); lineRunning = true; }
                int n = src.read(pcm);
                if (n < 0) {
                    line.drain();
                    publish(line, frameBase, posBaseMs, rate);
                    if (!stopRequested) listener.onEnd();
                    break;
                }
                // volume: smooth gain change per chunk (no clicks), perceptual curve applied by caller
                float g0 = gain, g1 = targetGain;
                double sumSq = 0;
                int frames = n / ch;
                for (int f = 0; f < frames; f++) {
                    float g = g0 + (g1 - g0) * f / Math.max(1, frames);
                    for (int c = 0; c < ch; c++) {
                        int i = f * ch + c;
                        int v = Math.round(pcm[i] * g);
                        if (v > 32767) v = 32767; else if (v < -32768) v = -32768;
                        out[2 * i] = (byte) v;
                        out[2 * i + 1] = (byte) (v >> 8);
                        double s = pcm[i] / 32768.0;
                        sumSq += s * s;
                    }
                }
                gain = g1;
                double rms = Math.sqrt(sumSq / Math.max(1, n));
                level = level * 0.7 + Math.min(1, rms * 2.2) * 0.3;
                line.write(out, 0, n * 2);
                framesWritten += frames;
                // latency estimate: if the reported position runs right behind what we wrote, the mixer counts
                // frames it accepted rather than frames played, so the real delay is about half the buffer
                if (lagSamples < 50) {
                    long played = line.getLongFramePosition() - frameBase;
                    lagSum += (framesWritten - played) * 1000.0 / rate;
                    lagSamples++;
                    if (lagSamples == 50) {
                        double avgLag = lagSum / lagSamples;
                        double bufMs = realBuf / (double) frameBytes * 1000.0 / rate;
                        latencyMs = avgLag < bufMs * 0.2 ? bufMs * 0.5 : 0;
                    }
                }
                publish(line, frameBase, posBaseMs, rate);
            }
        } finally {
            try { line.stop(); line.flush(); } catch (Exception ignored) { }
            line.close();
        }
    }

    private void publish(SourceDataLine line, long frameBase, double posBaseMs, int rate) {
        long played = line.getLongFramePosition() - frameBase;
        double pos = posBaseMs + played * 1000.0 / rate - latencyMs - manualLatencyMs;
        clock = new ClockSample(Math.max(0, pos), System.nanoTime(), true);
    }

    /** Perceptual volume: slider 0..100 -> linear gain. */
    public static float gainFor(int volumePercent, double extraFactor) {
        double v = Math.max(0, Math.min(100, volumePercent)) / 100.0;
        return (float) (v * v * Math.max(0, Math.min(1, extraFactor)));
    }

    /** Plays a short chime through the same output path. Calls back with null on success or a message. */
    public static void testChime(float gain, Consumer<String> result) {
        if (gain <= 0.0001f) { result.accept("Volume is 0 (check the Sky Lyrics volume slider" + ")"); return; }
        AudioPlayer p = new AudioPlayer(new Chime(44100), gain, new Listener() {
            @Override public void onEnd() { result.accept(null); }
            @Override public void onError(String message, Throwable t) { result.accept(message); }
        });
        p.start();
    }
}
