package org.jackeyy.skylyrics.audio;

import org.lwjgl.stb.STBVorbis;
import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

/** Ogg Vorbis via the STB Vorbis decoder that ships with Minecraft (LWJGL). Streams from a memory copy of the file. */
public final class OggDecoder implements PcmSource {
    private ByteBuffer file;
    private long handle;
    private final int rate, channels;
    private final long totalSamples;
    private ShortBuffer tmp;

    public OggDecoder(Path path) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        file = MemoryUtil.memAlloc(bytes.length);
        file.put(bytes).flip();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            handle = STBVorbis.stb_vorbis_open_memory(file, err, null);
            if (handle == MemoryUtil.NULL) {
                MemoryUtil.memFree(file);
                file = null;
                throw new IOException("Not a valid Ogg Vorbis file (stb error " + err.get(0) + ")");
            }
            STBVorbisInfo info = STBVorbisInfo.malloc(stack);
            STBVorbis.stb_vorbis_get_info(handle, info);
            rate = info.sample_rate();
            channels = info.channels();
        }
        totalSamples = STBVorbis.stb_vorbis_stream_length_in_samples(handle);
        tmp = MemoryUtil.memAllocShort(8192);
    }

    @Override public int sampleRate() { return rate; }
    @Override public int channels() { return Math.min(2, channels); }
    @Override public long durationMs() { return totalSamples > 0 ? totalSamples * 1000L / rate : -1; }

    @Override
    public synchronized int read(short[] dst) throws IOException {
        if (handle == MemoryUtil.NULL) return -1;
        int outCh = channels();
        int want = Math.min(dst.length / outCh, tmp.capacity() / outCh) * outCh;
        tmp.clear().limit(want);
        int frames = STBVorbis.stb_vorbis_get_samples_short_interleaved(handle, outCh, tmp);
        if (frames <= 0) return -1;
        int n = frames * outCh;
        tmp.get(0, dst, 0, n);
        return n;
    }

    @Override
    public synchronized void seekMs(long ms) {
        if (handle == MemoryUtil.NULL) return;
        long sample = Math.max(0, ms) * rate / 1000;
        if (totalSamples > 0) sample = Math.min(sample, totalSamples - 1);
        STBVorbis.stb_vorbis_seek(handle, (int) sample);
    }

    @Override
    public synchronized void close() {
        if (handle != MemoryUtil.NULL) { STBVorbis.stb_vorbis_close(handle); handle = MemoryUtil.NULL; }
        if (file != null) { MemoryUtil.memFree(file); file = null; }
        if (tmp != null) { MemoryUtil.memFree(tmp); tmp = null; }
    }
}
