package org.jackeyy.skylyrics.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Scans config/skylyrics/songs for audio and lyrics files. */
public final class SongLibrary {
    public static final Set<String> PLAYABLE = Set.of("ogg", "wav", "mp3");
    public static final Set<String> UNPLAYABLE = Set.of("m4a", "flac", "opus", "aac", "wma", "webm");
    public static final Set<String> LYRICS = Set.of("lrc", "txt");

    public record Entry(String key, String artist, String title, Path audio, Path lyrics, String format,
                        boolean playable, String note) {
        public String display() { return artist.isEmpty() ? title : artist + " - " + title; }
        public boolean noAudio() { return audio == null; }
        public boolean hasLyrics() { return lyrics != null; }
    }

    private final Path dir;
    private volatile List<Entry> entries = List.of();
    private volatile String lastProblem;

    public SongLibrary(Path dir) { this.dir = dir; }

    public Path dir() { return dir; }
    public List<Entry> entries() { return entries; }
    public String lastProblem() { return lastProblem; }

    public synchronized List<Entry> rescan() {
        lastProblem = null;
        List<Path> files = new ArrayList<>();
        try {
            Files.createDirectories(dir);
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isRegularFile).forEach(files::add);
            }
        } catch (IOException e) {
            lastProblem = "Could not read the songs folder: " + e.getMessage();
            entries = List.of();
            return entries;
        }
        Map<String, Path> lyricsByNorm = new HashMap<>();
        List<Path> lyricFiles = new ArrayList<>();
        for (Path f : files) {
            if (LYRICS.contains(ext(f))) {
                lyricFiles.add(f);
                lyricsByNorm.putIfAbsent(normalize(base(f)), f);
            }
        }
        // prefer .lrc over .txt when both exist
        for (Path f : lyricFiles) if (ext(f).equals("lrc")) lyricsByNorm.put(normalize(base(f)), f);

        List<Entry> out = new ArrayList<>();
        Set<Path> usedLyrics = new HashSet<>();
        for (Path f : files) {
            String e = ext(f);
            if (!PLAYABLE.contains(e) && !UNPLAYABLE.contains(e)) continue;
            String[] at = splitArtistTitle(base(f));
            Path lyr = findLyrics(base(f), lyricsByNorm, lyricFiles);
            if (lyr != null) {
                usedLyrics.add(lyr);
                String n = normalize(base(lyr));
                for (Path other : lyricFiles) if (normalize(base(other)).equals(n)) usedLyrics.add(other); // .txt twin of the .lrc
            }
            boolean playable = PLAYABLE.contains(e);
            String note = playable ? "" : conversionNote(f);
            out.add(new Entry("file:" + f.getFileName(), at[0], at[1], f, lyr, e, playable, note));
        }
        // lyrics files with no audio: "No audio" badge, silent timer
        for (Path f : lyricFiles) {
            if (usedLyrics.contains(f)) continue;
            if (lyricsByNorm.get(normalize(base(f))) != f) continue; // "Song.txt" next to "Song.lrc": one entry
            if (f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".cached.lrc")) continue;
            String[] at = splitArtistTitle(base(f));
            out.add(new Entry("file:" + f.getFileName(), at[0], at[1], null, f, ext(f), true, "No audio"));
        }
        out.sort((a, b) -> a.display().compareToIgnoreCase(b.display()));
        entries = Collections.unmodifiableList(out);
        return entries;
    }

    /** Copies dropped files into the songs folder. Returns how many were added. */
    public int importFiles(List<Path> paths) {
        int n = 0;
        for (Path p : paths) {
            try {
                if (!Files.isRegularFile(p)) continue;
                String e = ext(p);
                if (!PLAYABLE.contains(e) && !UNPLAYABLE.contains(e) && !LYRICS.contains(e)) continue;
                Files.createDirectories(dir);
                Files.copy(p, dir.resolve(p.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
                n++;
            } catch (IOException ex) {
                lastProblem = "Could not copy " + p.getFileName() + ": " + ex.getMessage();
            }
        }
        if (n > 0) rescan();
        return n;
    }

    /** Where cached online lyrics for an audio file go (next to the song). */
    public static Path cachedLyricsPath(Path audio) {
        return audio.resolveSibling(base(audio) + ".cached.lrc");
    }

    static Path findLyrics(String audioBase, Map<String, Path> byNorm, List<Path> lyricFiles) {
        String n = normalize(audioBase);
        Path exact = byNorm.get(n);
        if (exact != null) return exact;
        Path cached = byNorm.get(normalize(audioBase + ".cached"));
        if (cached != null) return cached;
        // similar name: one contains the other, or the titles match
        String title = normalize(splitArtistTitle(audioBase)[1]);
        Path best = null;
        int bestScore = 0;
        for (Path f : lyricFiles) {
            String ln = normalize(base(f));
            int score = 0;
            if (ln.equals(title) && !title.isEmpty()) score = 3;
            else if (!ln.isEmpty() && (ln.contains(n) || n.contains(ln)) && Math.min(ln.length(), n.length()) >= 4) score = 2;
            else if (title.length() >= 4 && ln.contains(title)) score = 1;
            if (score > bestScore) { bestScore = score; best = f; }
        }
        return best;
    }

    /** "Artist - Title" (also en dash / em dash). Without a separator the artist is empty. */
    public static String[] splitArtistTitle(String base) {
        String b = base.replace('_', ' ').strip();
        for (String sep : new String[]{" - ", " – ", " — ", "-"}) {
            int i = b.indexOf(sep);
            if (i > 0 && i + sep.length() < b.length()) {
                return new String[]{b.substring(0, i).strip(), b.substring(i + sep.length()).strip()};
            }
        }
        return new String[]{"", b};
    }

    public static String normalize(String s) {
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        n = n.replaceAll("\\((official|lyrics?|audio|video|hq|hd)[^)]*\\)", "");
        return n.replaceAll("[^a-z0-9]", "");
    }

    public static String conversionNote(Path f) {
        String name = f.getFileName().toString();
        String b = base(f);
        return "." + ext(f) + " can't be played. Convert it to Ogg, e.g. ffmpeg -i \"" + name + "\" -c:a libvorbis -q:a 6 \"" + b + ".ogg\"";
    }

    public static String ext(Path f) {
        String n = f.getFileName().toString();
        int i = n.lastIndexOf('.');
        return i < 0 ? "" : n.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    public static String base(Path f) {
        String n = f.getFileName().toString();
        int i = n.lastIndexOf('.');
        return i <= 0 ? n : n.substring(0, i);
    }

    public static List<Entry> filter(List<Entry> list, String query) {
        if (query == null || query.isBlank()) return list;
        String q = normalize(query);
        List<Entry> out = new ArrayList<>();
        for (Entry e : list) if (normalize(e.display()).contains(q)) out.add(e);
        return out;
    }
}
