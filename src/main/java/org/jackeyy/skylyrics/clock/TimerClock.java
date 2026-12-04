package org.jackeyy.skylyrics.clock;

/**
 * Silent timer for lyrics without audio. Position = base + (now - startNanos) while running.
 * Purely nanoTime-based, so game ticks, TPS lag or frame hitches cannot slow it down.
 */
public final class TimerClock {
    private long baseMs;
    private long startNanos;
    private boolean running;

    public synchronized long positionMs(long nowNanos) {
        return running ? baseMs + (nowNanos - startNanos) / 1_000_000L : baseMs;
    }

    public synchronized void start(long nowNanos) {
        if (running) return;
        startNanos = nowNanos;
        running = true;
    }

    public synchronized void pause(long nowNanos) {
        if (!running) return;
        baseMs = positionMs(nowNanos);
        running = false;
    }

    public synchronized void seek(long posMs, long nowNanos) {
        baseMs = Math.max(0, posMs);
        startNanos = nowNanos;
    }

    public synchronized boolean running() { return running; }
}
