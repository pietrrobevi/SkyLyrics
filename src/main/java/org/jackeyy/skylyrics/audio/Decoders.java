package org.jackeyy.skylyrics.audio;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Picks a decoder by file content (magic bytes), falling back to the extension. */
public final class Decoders {
    private Decoders() {}

    public static PcmSource open(Path file) throws IOException {
        byte[] head = new byte[12];
        int n;
        try (InputStream in = Files.newInputStream(file)) { n = in.readNBytes(head, 0, 12); }
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (n >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F') return new WavDecoder(file);
        if (n >= 4 && head[0] == 'O' && head[1] == 'g' && head[2] == 'g' && head[3] == 'S') return new OggDecoder(file);
        if (n >= 4 && head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C')
            throw new IOException("FLAC is not supported. Convert to Ogg: ffmpeg -i in.flac -c:a libvorbis -q:a 6 out.ogg");
        boolean id3 = n >= 3 && head[0] == 'I' && head[1] == 'D' && head[2] == '3';
        boolean mpegSync = n >= 2 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0;
        if (id3 || mpegSync || name.endsWith(".mp3")) {
            if (!Mp3Decoder.available()) throw new IOException("This build has no MP3 support (built with -Pwith_mp3=false). Convert to Ogg.");
            return new Mp3Decoder(file);
        }
        if (name.endsWith(".wav")) return new WavDecoder(file);
        if (name.endsWith(".ogg")) return new OggDecoder(file);
        throw new IOException("Unknown audio format: " + file.getFileName());
    }
}
