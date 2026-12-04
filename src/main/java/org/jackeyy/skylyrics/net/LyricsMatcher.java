package org.jackeyy.skylyrics.net;

import org.jackeyy.skylyrics.library.SongLibrary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Picks the right LRCLIB record for a track. A different version (radio edit, live, remaster)
 * has different timing, which is the main cause of "too early / too late", so a record is only
 * accepted when its duration is within {@link #TOLERANCE_SEC} of the real track length.
 */
public final class LyricsMatcher {
    public static final double TOLERANCE_SEC = 3.0;

    private LyricsMatcher() {}

    private static final java.util.regex.Pattern EXTRA_BRACKET = java.util.regex.Pattern.compile(
            "\\s*[(\\[](?:feat\\.?|ft\\.?|featuring|with |prod\\.?|remaster|\\d{4} remaster|radio edit|single version|album version|mono|stereo|explicit|clean)[^)\\]]*[)\\]]",
            java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern EXTRA_DASH = java.util.regex.Pattern.compile(
            "\\s+-\\s+(?:.*remaster.*|radio edit|single version|album version|mono|stereo|explicit|from .*)$",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * Title as LRCLIB knows it: "After The Storm (feat. Tyler, The Creator)" becomes "After The Storm",
     * "Song - Remastered 2011" becomes "Song". Version words that change the timing (Live, Acoustic) stay.
     */
    public static String cleanTitle(String title) {
        if (title == null) return "";
        String t = EXTRA_BRACKET.matcher(title).replaceAll("");
        t = EXTRA_DASH.matcher(t).replaceAll("");
        t = t.strip();
        return t.isEmpty() ? title.strip() : t;
    }

    /** Records that fit, best first (synced, closest duration, matching names). */
    public static List<LrclibClient.Record> rank(List<LrclibClient.Record> records, String track, String artist, double durationSec) {
        List<LrclibClient.Record> ok = new ArrayList<>();
        for (LrclibClient.Record r : records) {
            if (r == null || r.instrumental() || !r.hasAny()) continue;
            if (durationSec > 0 && r.durationSec() > 0 && Math.abs(r.durationSec() - durationSec) > TOLERANCE_SEC) continue;
            ok.add(r);
        }
        String nt = SongLibrary.normalize(cleanTitle(track == null ? "" : track));
        String na = SongLibrary.normalize(artist == null ? "" : artist);
        ok.sort(Comparator.comparingDouble(r -> score(r, nt, na, durationSec)));
        return ok;
    }

    public static LrclibClient.Record best(List<LrclibClient.Record> records, String track, String artist, double durationSec) {
        List<LrclibClient.Record> r = rank(records, track, artist, durationSec);
        return r.isEmpty() ? null : r.get(0);
    }

    public static boolean acceptable(LrclibClient.Record r, double durationSec) {
        if (r == null || !r.hasAny() || r.instrumental()) return false;
        return durationSec <= 0 || r.durationSec() <= 0 || Math.abs(r.durationSec() - durationSec) <= TOLERANCE_SEC;
    }

    /** Lower is better. */
    private static double score(LrclibClient.Record r, String nt, String na, double dur) {
        double s = 0;
        if (!r.synced()) s += 10;
        if (dur > 0 && r.durationSec() > 0) s += Math.abs(r.durationSec() - dur);
        String rt = SongLibrary.normalize(cleanTitle(r.trackName()));
        String ra = SongLibrary.normalize(r.artistName());
        if (!nt.isEmpty() && !rt.equals(nt)) s += rt.contains(nt) || nt.contains(rt) ? 3 : 6; // "(Live)" / remaster versions are often timed differently
        if (!na.isEmpty() && !ra.equals(na)) s += ra.contains(na) || na.contains(ra) ? 2 : 4;
        return s;
    }
}
