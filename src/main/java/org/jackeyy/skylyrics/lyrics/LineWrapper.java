package org.jackeyy.skylyrics.lyrics;

import java.util.ArrayList;
import java.util.List;

/** Word wrap by character count (default about 16 characters per row). */
public final class LineWrapper {
    private LineWrapper() {}

    public static List<String> wrap(String text, int maxChars) {
        List<String> rows = new ArrayList<>();
        int max = Math.max(4, maxChars);
        StringBuilder cur = new StringBuilder();
        for (String word : text.strip().split("\\s+")) {
            if (word.isEmpty()) continue;
            while (word.length() > max) { // very long word: hard split
                if (cur.length() > 0) { rows.add(cur.toString()); cur.setLength(0); }
                rows.add(word.substring(0, max));
                word = word.substring(max);
            }
            if (cur.length() == 0) cur.append(word);
            else if (cur.length() + 1 + word.length() <= max) cur.append(' ').append(word);
            else { rows.add(cur.toString()); cur.setLength(0); cur.append(word); }
        }
        if (cur.length() > 0) rows.add(cur.toString());
        // balance two rows so the second isn't a lonely word
        if (rows.size() == 2 && rows.get(1).length() * 3 < rows.get(0).length()) {
            String all = rows.get(0) + " " + rows.get(1);
            String[] ws = all.split(" ");
            int best = -1; int bestDiff = Integer.MAX_VALUE;
            for (int cut = 1; cut < ws.length; cut++) {
                String a = String.join(" ", java.util.Arrays.copyOfRange(ws, 0, cut));
                String b = String.join(" ", java.util.Arrays.copyOfRange(ws, cut, ws.length));
                if (a.length() > max || b.length() > max) continue;
                int d = Math.abs(a.length() - b.length());
                if (d < bestDiff) { bestDiff = d; best = cut; }
            }
            if (best > 0) {
                rows.set(0, String.join(" ", java.util.Arrays.copyOfRange(ws, 0, best)));
                rows.set(1, String.join(" ", java.util.Arrays.copyOfRange(ws, best, ws.length)));
            }
        }
        return rows;
    }

    public static int longestRow(List<String> rows) {
        int m = 0;
        for (String r : rows) m = Math.max(m, r.length());
        return m;
    }
}
