package org.jackeyy.skylyrics.layout;

/**
 * Smoothly follows the camera direction (for the "Smooth" follow mode). Frame-rate independent:
 * exponential smoothing driven by real elapsed nanoseconds, never by ticks.
 */
public final class ViewFollower {
    private double yaw, pitch;
    private long lastNanos;
    private boolean init;
    private final double timeConstantMs;

    public ViewFollower(double timeConstantMs) { this.timeConstantMs = timeConstantMs; }

    public double[] update(double targetYaw, double targetPitch, long nowNanos) {
        if (!init) {
            yaw = targetYaw; pitch = targetPitch; lastNanos = nowNanos; init = true;
            return new double[]{yaw, pitch};
        }
        double dt = Math.max(0, Math.min(250, (nowNanos - lastNanos) / 1e6));
        lastNanos = nowNanos;
        double k = 1 - Math.exp(-dt / timeConstantMs);
        double dy = Projector.wrapDeg(targetYaw - yaw);
        if (Math.abs(dy) > 120) { yaw = targetYaw; } // big turn (e.g. respawn): snap
        else yaw += dy * k;
        pitch += (targetPitch - pitch) * k;
        return new double[]{yaw, pitch};
    }

    public void reset() { init = false; }
}
