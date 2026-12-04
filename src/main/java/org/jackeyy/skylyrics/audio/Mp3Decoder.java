package org.jackeyy.skylyrics.audio;

import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * MP3 via JLayer (LGPL, bundled unless built with -Pwith_mp3=false).
 * Only touch this class after {@link #available()} returned true.
 */
public final class Mp3Decoder implements PcmSource {
    private final Path path;
    private InputStream in;
    private Bitstream bs;
    private Decoder dec;
    private int rate, channels;
    private long durationMs = -1;
    private double msPerFrame = 26.122;
    private short[] pending = new short[0];
    private int pendingPos;
    private boolean eof;

    public static boolean available() {
        try {
            Class.forName("javazoom.jl.decoder.Bitstream", false, Mp3Decoder.class.getClassLoader());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public Mp3Decoder(Path path) throws IOException {
        this.path = path;
        open();
        // read the first frame to learn the format
        try {
            Header h = bs.readFrame();
            if (h == null) throw new IOException("No MP3 frames found");
            rate = h.frequency();
            channels = h.mode() == Header.SINGLE_CHANNEL ? 1 : 2;
            msPerFrame = h.ms_per_frame();
            durationMs = Math.round(h.total_ms((int) Math.min(Integer.MAX_VALUE, Files.size(path))));
            decodeFrame(h);
        } catch (IOException e) {
            close();
            throw e;
        } catch (Exception e) {
            close();
            throw new IOException("Bad MP3: " + e.getMessage(), e);
        }
    }

    private void open() throws IOException {
        in = new BufferedInputStream(Files.newInputStream(path), 1 << 16);
        bs = new Bitstream(in);
        dec = new Decoder();
        pending = new short[0];
        pendingPos = 0;
        eof = false;
    }

    private void decodeFrame(Header h) throws Exception {
        SampleBuffer sb = (SampleBuffer) dec.decodeFrame(h, bs);
        int n = sb.getBufferLength();
        short[] b = sb.getBuffer();
        if (sb.getChannelCount() == channels) {
            pending = java.util.Arrays.copyOf(b, n);
        } else if (sb.getChannelCount() == 1 && channels == 2) {
            pending = new short[n * 2];
            for (int i = 0; i < n; i++) { pending[2 * i] = b[i]; pending[2 * i + 1] = b[i]; }
        } else {
            pending = java.util.Arrays.copyOf(b, n);
        }
        pendingPos = 0;
        bs.closeFrame();
    }

    @Override public int sampleRate() { return rate; }
    @Override public int channels() { return channels; }
    @Override public long durationMs() { return durationMs; }

    @Override
    public synchronized int read(short[] dst) throws IOException {
        int w = 0;
        try {
            while (w < dst.length) {
                if (pendingPos >= pending.length) {
                    if (eof) break;
                    Header h = bs.readFrame();
                    if (h == null) { eof = true; break; }
                    decodeFrame(h);
                    continue;
                }
                int n = Math.min(dst.length - w, pending.length - pendingPos);
                System.arraycopy(pending, pendingPos, dst, w, n);
                w += n;
                pendingPos += n;
            }
        } catch (Exception e) {
            eof = true; // corrupt tail: stop cleanly
        }
        return w == 0 ? -1 : w;
    }

    @Override
    public synchronized void seekMs(long ms) throws IOException {
        closeStreams();
        open();
        long frames = Math.round(Math.max(0, ms) / msPerFrame);
        try {
            for (long i = 0; i < frames; i++) {
                Header h = bs.readFrame();
                if (h == null) { eof = true; return; }
                bs.closeFrame();
            }
        } catch (Exception e) {
            throw new IOException("MP3 seek failed: " + e.getMessage(), e);
        }
    }

    private void closeStreams() {
        try { if (bs != null) bs.close(); } catch (Exception ignored) { }
        try { if (in != null) in.close(); } catch (Exception ignored) { }
    }

    @Override public synchronized void close() { closeStreams(); }
}
