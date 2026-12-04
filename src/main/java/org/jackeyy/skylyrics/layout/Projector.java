package org.jackeyy.skylyrics.layout;

/**
 * Screen-space &lt;-&gt; world-space math using the real camera (eye, yaw, pitch, vertical FOV, aspect).
 * Minecraft conventions: yaw 0 looks toward +Z, yaw 90 toward -X; pitch positive looks down.
 * Screen coordinates are fractions: x 0 = left edge, 1 = right; y 0 = top edge, 1 = bottom.
 */
public final class Projector {
    private Projector() {}

    public record Vec(double x, double y, double z) {
        public Vec add(Vec o) { return new Vec(x + o.x, y + o.y, z + o.z); }
        public Vec sub(Vec o) { return new Vec(x - o.x, y - o.y, z - o.z); }
        public Vec mul(double s) { return new Vec(x * s, y * s, z * s); }
        public double dot(Vec o) { return x * o.x + y * o.y + z * o.z; }
        public Vec cross(Vec o) { return new Vec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }
        public double length() { return Math.sqrt(dot(this)); }
        public Vec normalize() { double l = length(); return l < 1e-12 ? this : mul(1 / l); }
        public Vec lerp(Vec o, double t) { return new Vec(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t); }
    }

    /** Camera snapshot. fovDeg is Minecraft's (vertical) field of view; aspect = width / height. */
    public record Camera(Vec eye, double yawDeg, double pitchDeg, double fovDeg, double aspect) {
        public Camera withAngles(double yaw, double pitch) { return new Camera(eye, yaw, pitch, fovDeg, aspect); }
    }

    public record Basis(Vec forward, Vec right, Vec up) {}

    public static Basis basis(double yawDeg, double pitchDeg) {
        double yaw = Math.toRadians(yawDeg), pitch = Math.toRadians(pitchDeg);
        Vec f = new Vec(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
        Vec r = new Vec(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vec u = r.cross(f).normalize();
        return new Basis(f.normalize(), r, u);
    }

    /** World position at distance {@code dist} along the ray through screen point (sx, sy). */
    public static Vec screenToWorld(double sx, double sy, double dist, Camera cam) {
        Basis b = basis(cam.yawDeg(), cam.pitchDeg());
        double tv = Math.tan(Math.toRadians(cam.fovDeg()) / 2);
        double th = tv * cam.aspect();
        double nx = sx * 2 - 1, ny = 1 - sy * 2;
        Vec dir = b.forward().add(b.right().mul(nx * th)).add(b.up().mul(ny * tv)).normalize();
        return cam.eye().add(dir.mul(dist));
    }

    /** Inverse of {@link #screenToWorld}; returns {sx, sy, depth} or null when behind the camera. */
    public static double[] worldToScreen(Vec p, Camera cam) {
        Basis b = basis(cam.yawDeg(), cam.pitchDeg());
        Vec d = p.sub(cam.eye());
        double z = d.dot(b.forward());
        if (z <= 1e-6) return null;
        double tv = Math.tan(Math.toRadians(cam.fovDeg()) / 2);
        double th = tv * cam.aspect();
        double nx = d.dot(b.right()) / (z * th);
        double ny = d.dot(b.up()) / (z * tv);
        return new double[]{(nx + 1) / 2, (1 - ny) / 2, z};
    }

    /**
     * Text display scale that makes one 9px text row cover {@code rowFrac} of the screen height
     * at the given distance. Minecraft draws text displays at 0.025 blocks per font pixel.
     */
    public static double scaleForRowFraction(double rowFrac, double dist, double fovDeg) {
        double visibleHeight = 2 * dist * Math.tan(Math.toRadians(fovDeg) / 2);
        double rowBlocks = rowFrac * visibleHeight;
        return rowBlocks / (9 * 0.025);
    }

    /** Wraps an angle difference into -180..180. */
    public static double wrapDeg(double d) {
        d %= 360;
        if (d >= 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }
}
