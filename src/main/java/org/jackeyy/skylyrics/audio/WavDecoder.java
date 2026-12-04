package org.jackeyy.skylyrics.audio;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** WAV reader: PCM 8 / 16 / 24 / 32-bit and 32-bit float, including WAVE_FORMAT_EXTENSIBLE. Streams from disk. */
public final class WavDecoder implements PcmSource {
    private final FileChannel ch;
    private final int rate, channels, bits, blockAlign;
    private final boolean isFloat;
    private final long dataStart, dataSize;
    private long pos; // bytes into data
    private final ByteBuffer buf = ByteBuffer.allocate(1 << 16).order(ByteOrder.LITTLE_ENDIAN);

    public WavDecoder(Path file) throws IOException {
        ch = FileChannel.open(file, StandardOpenOption.READ);
        try {
            ByteBuffer h = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
            readFully(h, 0);
            if (h.getInt(0) != 0x46464952 || h.getInt(8) != 0x45564157) throw new IOException("Not a WAV file");
            long off = 12;
            int fmtTag = -1, nch = 0, sr = 0, bps = 0, ba = 0;
            long ds = -1, dsz = 0;
            ByteBuffer chunk = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            while (off + 8 <= ch.size()) {
                chunk.clear();
                readFully(chunk, off);
                int id = chunk.getInt(0);
                long size = chunk.getInt(4) & 0xFFFFFFFFL;
                if (id == 0x20746D66) { // "fmt "
                    ByteBuffer f = ByteBuffer.allocate((int) Math.min(size, 64)).order(ByteOrder.LITTLE_ENDIAN);
                    readFully(f, off + 8);
                    fmtTag = f.getShort(0) & 0xFFFF;
                    nch = f.getShort(2) & 0xFFFF;
                    sr = f.getInt(4);
                    ba = f.getShort(12) & 0xFFFF;
                    bps = f.getShort(14) & 0xFFFF;
                    if (fmtTag == 0xFFFE && size >= 26) fmtTag = f.getShort(24) & 0xFFFF; // sub-format GUID first 2 bytes
                } else if (id == 0x61746164) { // "data"
                    ds = off + 8;
                    dsz = Math.min(size, ch.size() - ds);
                    break;
                }
                off += 8 + size + (size & 1);
            }
            if (fmtTag < 0 || ds < 0) throw new IOException("WAV without fmt or data chunk");
            if (fmtTag != 1 && fmtTag != 3) throw new IOException("Compressed WAV (format " + fmtTag + ") is not supported, use PCM");
            if (fmtTag == 1 && bps != 8 && bps != 16 && bps != 24 && bps != 32) throw new IOException(bps + "-bit WAV is not supported");
            if (fmtTag == 3 && bps != 32) throw new IOException("Only 32-bit float WAV is supported");
            if (nch < 1 || nch > 8 || sr < 4000) throw new IOException("Bad WAV header");
            rate = sr; channels = nch; bits = bps; isFloat = fmtTag == 3;
            blockAlign = ba > 0 ? ba : nch * bps / 8;
            dataStart = ds; dataSize = dsz - dsz % blockAlign;
        } catch (IOException e) {
            ch.close();
            throw e;
        }
    }

    private void readFully(ByteBuffer b, long at) throws IOException {
        while (b.hasRemaining()) {
            int n = ch.read(b, at + b.position());
            if (n < 0) throw new IOException("Unexpected end of WAV");
        }
    }

    @Override public int sampleRate() { return rate; }
    @Override public int channels() { return Math.min(channels, 2); }
    @Override public long durationMs() { return dataSize / blockAlign * 1000L / rate; }

    @Override
    public int read(short[] dst) throws IOException {
        if (pos >= dataSize) return -1;
        int outCh = channels();
        int frames = Math.min(dst.length / outCh, buf.capacity() / blockAlign);
        long bytesLeft = dataSize - pos;
        frames = (int) Math.min(frames, bytesLeft / blockAlign);
        if (frames <= 0) return -1;
        buf.clear().limit(frames * blockAlign);
        int got = 0;
        while (buf.hasRemaining()) {
            int n = ch.read(buf, dataStart + pos + got);
            if (n < 0) break;
            got += n;
        }
        frames = got / blockAlign;
        int bytesPer = bits / 8;
        int w = 0;
        for (int f = 0; f < frames; f++) {
            int base = f * blockAlign;
            for (int c = 0; c < outCh; c++) {
                int o = base + c * bytesPer;
                dst[w++] = sample(o);
            }
        }
        pos += (long) frames * blockAlign;
        return w;
    }

    private short sample(int o) {
        if (isFloat) {
            float v = buf.getFloat(o);
            return (short) Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
        }
        return switch (bits) {
            case 8 -> (short) (((buf.get(o) & 0xFF) - 128) << 8);
            case 16 -> buf.getShort(o);
            case 24 -> (short) (((buf.get(o + 2) << 16) | ((buf.get(o + 1) & 0xFF) << 8) | (buf.get(o) & 0xFF)) >> 8);
            default -> (short) (buf.getInt(o) >> 16);
        };
    }

    @Override
    public void seekMs(long ms) {
        long frame = Math.max(0, ms) * rate / 1000;
        pos = Math.min(dataSize, frame * blockAlign);
    }

    @Override public void close() { try { ch.close(); } catch (IOException ignored) { } }
}
