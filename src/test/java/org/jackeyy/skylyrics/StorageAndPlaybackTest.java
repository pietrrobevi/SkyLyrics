package org.jackeyy.skylyrics;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jackeyy.skylyrics.audio.Decoders;
import org.jackeyy.skylyrics.audio.PcmSource;
import org.jackeyy.skylyrics.audio.WavDecoder;
import org.jackeyy.skylyrics.config.ConfigMigrator;
import org.jackeyy.skylyrics.config.ConfigStore;
import org.jackeyy.skylyrics.config.LookStyle;
import org.jackeyy.skylyrics.config.Presets;
import org.jackeyy.skylyrics.config.SkyConfig;
import org.jackeyy.skylyrics.core.SafeMode;
import org.jackeyy.skylyrics.library.SongLibrary;
import org.jackeyy.skylyrics.player.PlayerController;
import org.jackeyy.skylyrics.player.Session;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class StorageAndPlaybackTest {
    @TempDir Path dir;

    // ================================================================= config
    @Test
    void missingConfigGivesDefaults() {
        SkyConfig c = new ConfigStore(dir).load();
        assertEquals(SkyConfig.CURRENT_VERSION, c.version);
        assertEquals(40, c.position.distance);
        assertEquals(200, c.position.sizePercent);
        assertEquals(6, c.position.lean);
        assertEquals(16, c.position.wrapChars);
        assertEquals(SkyConfig.Arrangement.SCATTER, c.position.arrangement);
        assertEquals("Cinema", c.look.name);
        assertFalse(c.player.followGameVolume, "music must not be silenced by Minecraft's Music slider by default");
    }

    @Test
    void saveLoadRoundTrip() {
        ConfigStore s = new ConfigStore(dir);
        SkyConfig c = s.load();
        c.position.distance = 12;
        c.look = Presets.byName("Cream Pixel").copy();
        c.savedLooks.add(Presets.cinema());
        s.save(c);
        SkyConfig d = new ConfigStore(dir).load();
        assertEquals(12, d.position.distance);
        assertEquals("Cream Pixel", d.look.name);
        assertEquals(1, d.savedLooks.size());
    }

    @Test
    void brokenConfigIsKeptAsideAndDefaultsUsed() throws Exception {
        Files.writeString(dir.resolve("config.json"), "{ this is not json");
        ConfigStore s = new ConfigStore(dir);
        SkyConfig c = s.load();
        assertNotNull(c);
        assertNotNull(s.lastProblem());
        assertTrue(Files.exists(dir.resolve("config.broken.json")));
        assertEquals(40, c.position.distance);
    }

    @Test
    void outOfRangeValuesAreClamped() throws Exception {
        Files.writeString(dir.resolve("config.json"), "{\"version\":4,\"position\":{\"distance\":999,\"sizePercent\":5,\"lean\":90},\"player\":{\"volume\":-3}}");
        SkyConfig c = new ConfigStore(dir).load();
        assertEquals(80, c.position.distance);
        assertEquals(30, c.position.sizePercent);
        assertTrue(Math.abs(c.position.lean) <= 15);
        assertEquals(0, c.player.volume);
    }

    @Test
    void migratesV1() throws Exception {
        Files.writeString(dir.resolve("config.json"), "{\"scale\":1.5,\"distance\":25,\"volume\":0.5,\"preset\":\"Cream Pixel\",\"color\":\"#ff0000\"}");
        ConfigStore s = new ConfigStore(dir);
        SkyConfig c = s.load();
        assertEquals(150, c.position.sizePercent);
        assertEquals(25, c.position.distance);
        assertEquals(50, c.player.volume);
        assertEquals(0xFF0000, c.look.colors[0] & 0xFFFFFF);
        assertEquals(SkyConfig.Arrangement.SCATTER, c.position.arrangement);
        assertTrue(Files.exists(dir.resolve("config.v1.bak.json")), "backup of the old file");
        assertEquals(SkyConfig.CURRENT_VERSION, JsonParser.parseString(Files.readString(dir.resolve("config.json"))).getAsJsonObject().get("version").getAsInt());
    }

    @Test
    void migratesV2AndV3() {
        JsonObject v2 = JsonParser.parseString("{\"version\":2,\"position\":{\"follow\":\"STATIC\"},\"player\":{\"followGameVolume\":true}}").getAsJsonObject();
        JsonObject out = ConfigMigrator.migrate(v2).json();
        assertEquals("FIXED", out.getAsJsonObject("position").get("follow").getAsString());
        assertFalse(out.getAsJsonObject("player").get("followGameVolume").getAsBoolean());
        JsonObject v3 = JsonParser.parseString("{\"version\":3,\"position\":{\"height\":12},\"songOffsets\":{\"file:a.ogg\":150}}").getAsJsonObject();
        ConfigMigrator.Result r = ConfigMigrator.migrate(v3);
        assertEquals(0, r.json().getAsJsonObject("position").get("height").getAsInt(), "old low height reset");
        assertEquals(150L, r.movedSongOffsets().get("file:a.ogg"));
        assertFalse(r.json().has("songOffsets"));
        JsonObject v4 = JsonParser.parseString("{\"version\":4,\"sources\":{\"spotifyMode\":\"WEB_API\"}}").getAsJsonObject();
        assertEquals("AUTO", ConfigMigrator.migrate(v4).json().getAsJsonObject("sources").get("spotifyMode").getAsString(),
                "v5: Spotify works without login by default");
        JsonObject future = JsonParser.parseString("{\"version\":99}").getAsJsonObject();
        assertEquals(SkyConfig.CURRENT_VERSION, ConfigMigrator.migrate(future).json().get("version").getAsInt());
    }

    @Test
    void v3SongOffsetsMoveToSongsJson() throws Exception {
        Files.writeString(dir.resolve("config.json"), "{\"version\":3,\"songOffsets\":{\"file:a.ogg\":-100}}");
        ConfigStore s = new ConfigStore(dir);
        s.load();
        ConfigStore again = new ConfigStore(dir);
        again.load();
        assertEquals(-100, again.songPrefs().get("file:a.ogg").offsetMs);
        assertTrue(Files.exists(dir.resolve("songs.json")));
    }

    @Test
    void fourteenPresetsAllSane() {
        assertEquals(14, Presets.all().size());
        for (LookStyle p : Presets.all()) {
            assertNotNull(Presets.byName(p.name));
            assertEquals(7, p.colors.length);
            LookStyle c = p.copy();
            c.sanitize();
            assertEquals(p.name, c.name);
        }
        assertEquals(0xFFFFFF, LookStyle.parseHex("#ffffff", 0));
        assertEquals(0xB9C6E8, LookStyle.parseHex("B9C6E8", 0));
        assertEquals(7, LookStyle.parseHex("nope", 7));
        assertEquals("0A1230", LookStyle.hex(0x0A1230));
    }

    // ================================================================= library
    @Test
    void libraryMatchesLyricsAndMarksBadges() throws Exception {
        Path songs = dir.resolve("songs");
        Files.createDirectories(songs);
        writeWav(songs.resolve("Band - First Song.wav"), 44100, 2, 16, 0.5);
        Files.writeString(songs.resolve("Band - First Song.lrc"), "[00:00.10]a");
        Files.writeString(songs.resolve("Band - First Song.txt"), "a"); // .lrc preferred
        writeWav(songs.resolve("Other - Thing.wav"), 22050, 1, 8, 0.2);
        Files.writeString(songs.resolve("other_-_thing.txt"), "plain"); // similar name
        Files.writeString(songs.resolve("Solo - Only Words.lrc"), "[00:01.00]x");
        Files.write(songs.resolve("Lossless - Track.flac"), new byte[]{'f', 'L', 'a', 'C'});
        Files.write(songs.resolve("Phone - Memo.m4a"), new byte[8]);
        Files.writeString(songs.resolve("Band - First Song.cached.lrc"), "[00:00.10]b");
        Files.writeString(songs.resolve("readme.docx"), "x");
        SongLibrary lib = new SongLibrary(songs);
        List<SongLibrary.Entry> es = lib.rescan();
        assertEquals(5, es.size(), es.toString());
        SongLibrary.Entry first = by(es, "First Song");
        assertEquals("Band", first.artist());
        assertEquals("Band - First Song.lrc", first.lyrics().getFileName().toString());
        assertTrue(first.playable());
        SongLibrary.Entry other = by(es, "Thing");
        assertNotNull(other.lyrics(), "similar file names still match");
        SongLibrary.Entry solo = by(es, "Only Words");
        assertTrue(solo.noAudio());
        assertEquals("No audio", solo.note());
        SongLibrary.Entry flac = by(es, "Track");
        assertFalse(flac.playable());
        assertTrue(flac.note().contains("ffmpeg"), "conversion hint: " + flac.note());
        assertFalse(by(es, "Memo").playable());
        assertEquals(1, SongLibrary.filter(es, "band first").size());
        assertEquals(es.size(), SongLibrary.filter(es, "").size());
        assertArrayEquals(new String[]{"", "Just A Title"}, SongLibrary.splitArtistTitle("Just A Title"));
    }

    static SongLibrary.Entry by(List<SongLibrary.Entry> es, String title) {
        return es.stream().filter(e -> e.title().equals(title)).findFirst().orElseThrow(() -> new AssertionError("no " + title + " in " + es));
    }

    // ================================================================= audio
    static void writeWav(Path f, int rate, int ch, int bits, double seconds) throws Exception {
        int frames = (int) (rate * seconds);
        int bps = bits / 8;
        ByteBuffer d = ByteBuffer.allocate(frames * ch * bps).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) {
            double v = Math.sin(2 * Math.PI * 440 * i / rate) * 0.5;
            for (int c = 0; c < ch; c++) {
                switch (bits) {
                    case 8 -> d.put((byte) (128 + (int) Math.round(v * 127)));
                    case 16 -> d.putShort((short) Math.round(v * 32767));
                    case 24 -> { int s = (int) Math.round(v * 8388607); d.put((byte) s); d.put((byte) (s >> 8)); d.put((byte) (s >> 16)); }
                    default -> throw new IllegalArgumentException();
                }
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(0x46464952).putInt(36 + d.capacity()).putInt(0x45564157);
        h.putInt(0x20746D66).putInt(16).putShort((short) 1).putShort((short) ch).putInt(rate).putInt(rate * ch * bps).putShort((short) (ch * bps)).putShort((short) bits);
        h.putInt(0x61746164).putInt(d.capacity());
        out.write(h.array());
        out.write(d.array());
        Files.write(f, out.toByteArray());
    }

    @Test
    void wavDecoder8_16_24Bit() throws Exception {
        for (int bits : new int[]{8, 16, 24}) {
            Path f = dir.resolve("t" + bits + ".wav");
            writeWav(f, 44100, 2, bits, 1.0);
            try (PcmSource s = Decoders.open(f)) {
                assertTrue(s instanceof WavDecoder);
                assertEquals(44100, s.sampleRate());
                assertEquals(2, s.channels());
                assertEquals(1000, s.durationMs(), 1);
                short[] buf = new short[4096];
                long total = 0; int peak = 0, n;
                while ((n = s.read(buf)) > 0) { total += n; for (int i = 0; i < n; i++) peak = Math.max(peak, Math.abs(buf[i])); }
                assertEquals(44100 * 2, total, bits + "-bit sample count");
                assertEquals(16384, peak, 400, bits + "-bit level");
                s.seekMs(500);
                long rest = 0;
                while ((n = s.read(buf)) > 0) rest += n;
                assertEquals(44100, rest, 4, "seek to the middle");
            }
        }
    }

    @Test
    void decodersRejectUnsupportedFilesClearly() throws Exception {
        Path flac = Files.write(dir.resolve("x.flac"), new byte[]{'f', 'L', 'a', 'C', 0, 0, 0, 0});
        Exception e = assertThrows(Exception.class, () -> Decoders.open(flac));
        assertTrue(e.getMessage().toLowerCase().contains("ogg") || e.getMessage().toLowerCase().contains("convert"), e.getMessage());
        Path junk = Files.write(dir.resolve("y.wav"), new byte[]{1, 2, 3});
        assertThrows(Exception.class, () -> Decoders.open(junk));
    }

    // ================================================================= controller
    PlayerController controller(AtomicLong nanos, SongLibrary lib) {
        SafeMode.init(dir);
        ConfigStore store = new ConfigStore(dir);
        SkyConfig cfg = store.load();
        return new PlayerController(cfg, store, lib, dir, new PlayerController.Host() {
            @Override public void message(String text) { }
            @Override public double gameVolume() { return 1; }
        }, nanos::get);
    }

    @Test
    void lyricsOnlySongRunsOnSilentTimerWithOffsetAndLineJumps() throws Exception {
        Path songs = dir.resolve("songs");
        Files.createDirectories(songs);
        Files.writeString(songs.resolve("Me - Words.lrc"), "[00:01.00]one\n[00:05.00]two\n[00:09.00]three\n[00:13.00]four");
        SongLibrary lib = new SongLibrary(songs);
        lib.rescan();
        AtomicLong nanos = new AtomicLong(5_000_000_000L);
        PlayerController ctl = controller(nanos, lib);
        ctl.playFile(lib.entries().get(0));
        ctl.worker().submit(() -> { }).get();
        Session s = ctl.session();
        assertNotNull(s);
        assertNotNull(s.noAudioReason, "No audio: silent timer");
        assertEquals(4, s.lyrics.size());
        long t0 = ctl.masterMs();
        nanos.addAndGet(3_000_000_000L);
        assertEquals(t0 + 3000, ctl.masterMs(), 1, "timer follows wall time");
        // frame rate does not matter: many frames, same result
        for (int i = 0; i < 100; i++) ctl.frame();
        assertEquals(t0 + 3000, ctl.masterMs(), 1);
        // offset in 50 ms steps, per song
        ctl.nudgeOffset(50);
        ctl.nudgeOffset(50);
        assertEquals(100, ctl.offsetMs());
        assertEquals(ctl.masterMs() - 100, ctl.lyricMs());
        ctl.resetOffset();
        assertEquals(0, ctl.offsetMs());
        // next / previous line
        ctl.seekTo(1_200);
        ctl.nextLine();
        assertEquals(4_950, ctl.masterMs(), 1);
        ctl.nextLine();
        assertEquals(8_950, ctl.masterMs(), 1);
        nanos.addAndGet(200_000_000L);
        ctl.prevLine();
        assertEquals(4_950, ctl.masterMs(), 1, "early in a line: previous line");
        nanos.addAndGet(2_500_000_000L);
        ctl.prevLine();
        assertEquals(4_950, ctl.masterMs(), 1, "late in a line: restart it");
        // pause stops the clock
        ctl.pause();
        long p = ctl.masterMs();
        nanos.addAndGet(4_000_000_000L);
        assertEquals(p, ctl.masterMs());
        ctl.resume();
        nanos.addAndGet(1_000_000_000L);
        assertEquals(p + 1000, ctl.masterMs(), 1);
        ctl.stop();
        assertNull(ctl.session());
        ctl.shutdown();
    }

    @Test
    void demoAndUnplayableFile() throws Exception {
        Path songs = dir.resolve("songs");
        Files.createDirectories(songs);
        Files.write(songs.resolve("A - B.flac"), new byte[]{'f', 'L', 'a', 'C'});
        SongLibrary lib = new SongLibrary(songs);
        lib.rescan();
        AtomicLong nanos = new AtomicLong(1);
        PlayerController ctl = controller(nanos, lib);
        ctl.playFile(lib.entries().get(0));
        assertNull(ctl.session(), "unplayable files do not start");
        assertNotNull(ctl.problem());
        ctl.playDemo();
        assertEquals(Session.Kind.DEMO, ctl.session().kind);
        assertTrue(ctl.session().lyrics.size() >= 6);
        assertTrue(ctl.playing());
        ctl.shutdown();
    }

    @Test
    void wavSongPlaysOrReportsNoAudioDevice() throws Exception {
        Path songs = dir.resolve("songs");
        Files.createDirectories(songs);
        writeWav(songs.resolve("Tone - Test.wav"), 44100, 2, 16, 2.0);
        Files.writeString(songs.resolve("Tone - Test.lrc"), "[00:00.20]la\n[00:01.00]la la");
        SongLibrary lib = new SongLibrary(songs);
        lib.rescan();
        AtomicLong nanos = new AtomicLong(System.nanoTime());
        ConfigStore store = new ConfigStore(dir);
        SkyConfig cfg = store.load();
        cfg.player.volume = 0; // keep the test machine quiet
        PlayerController ctl = new PlayerController(cfg, store, lib, dir, new PlayerController.Host() {
            @Override public void message(String text) { }
            @Override public double gameVolume() { return 1; }
        }, System::nanoTime);
        ctl.playFile(lib.entries().get(0));
        ctl.worker().submit(() -> { }).get();
        Session s = ctl.session();
        assertNotNull(s);
        assertEquals(2000, s.durationMs, 5);
        assertEquals(2, s.lyrics.size());
        // either real audio started or a clear reason why not (CI machines have no sound card)
        assertTrue(ctl.playing() || s.noAudioReason != null, "playing: " + ctl.debug());
        ctl.shutdown();
    }
}
