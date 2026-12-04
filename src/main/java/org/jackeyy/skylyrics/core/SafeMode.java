package org.jackeyy.skylyrics.core;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Every entry point (ticks, rendering, input, screens, network, audio threads) runs through here.
 * An exception is logged with its full stack trace to config/skylyrics/errors.log, shown as a red
 * "Problem: ..." line in the menu, and only the failing part is switched off. The game keeps running.
 */
public final class SafeMode {
    public enum Part {
        TICK("Ticking"), SKY("Sky lyrics display"), HUD("Sync debug overlay"), INPUT("Keys"), MENU("Menu"),
        AUDIO("Audio"), NETWORK("Online lookups"), SPOTIFY("Spotify"), LOCAL_MEDIA("Local media session"),
        PARTICLES("Particles"), LIBRARY("Song library"), CONFIG("Settings");
        public final String label;
        Part(String l) { label = l; }
    }

    private static volatile Path logFile;
    private static final Map<Part, String> disabled = Collections.synchronizedMap(new LinkedHashMap<>());
    private static final List<String> problems = Collections.synchronizedList(new ArrayList<>());
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private SafeMode() {}

    public static void init(Path configDir) { logFile = configDir.resolve("errors.log"); }

    public static boolean enabled(Part p) { return !disabled.containsKey(p); }

    public static void run(Part p, Runnable r) {
        if (!enabled(p)) return;
        try {
            r.run();
        } catch (Throwable t) {
            fail(p, t);
        }
    }

    public static <T> T call(Part p, Callable<T> c, T fallback) {
        if (!enabled(p)) return fallback;
        try {
            return c.call();
        } catch (Throwable t) {
            fail(p, t);
            return fallback;
        }
    }

    /** Disables a part and records the problem. */
    public static void fail(Part p, Throwable t) {
        if (t instanceof VirtualMachineError vme && !(t instanceof StackOverflowError)) throw vme; // never swallow OOM
        String msg = p.label + " was switched off: " + shortMessage(t);
        disabled.put(p, msg);
        problem(msg);
        log("[" + p.name() + "] " + msg, t);
    }

    /** Records a non-fatal problem without disabling anything. */
    public static void warn(String message, Throwable t) {
        problem(message);
        log(message, t);
    }

    public static void problem(String message) {
        synchronized (problems) {
            problems.remove(message);
            problems.add(message);
            while (problems.size() > 8) problems.remove(0);
        }
    }

    public static void clearProblem(String message) { problems.remove(message); }

    public static List<String> problems() { synchronized (problems) { return new ArrayList<>(problems); } }

    /** Re-enables every part (menu "Retry" button). */
    public static void reset() { disabled.clear(); problems.clear(); }

    public static void log(String message, Throwable t) {
        Path f = logFile;
        if (f == null) return;
        try {
            StringWriter sw = new StringWriter();
            sw.append(LocalDateTime.now().format(TS)).append("  ").append(message).append('\n');
            if (t != null) t.printStackTrace(new PrintWriter(sw));
            sw.append('\n');
            Files.createDirectories(f.getParent());
            if (Files.exists(f) && Files.size(f) > 2_000_000) Files.delete(f);
            Files.writeString(f, sw.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Throwable ignored) {
            // logging must never throw
        }
    }

    public static String shortMessage(Throwable t) {
        String m = t.getMessage();
        String n = t.getClass().getSimpleName();
        if (m == null || m.isBlank()) return n;
        if (m.length() > 90) m = m.substring(0, 90) + "...";
        return n + ": " + m;
    }
}
