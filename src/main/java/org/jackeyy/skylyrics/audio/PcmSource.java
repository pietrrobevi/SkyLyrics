package org.jackeyy.skylyrics.audio;

import java.io.IOException;

/** A decoder producing interleaved signed 16-bit PCM. */
public interface PcmSource extends AutoCloseable {
    int sampleRate();
    int channels();
    /** Length in ms, or -1 if unknown. */
    long durationMs();
    /** Fills dst with interleaved samples; returns how many shorts were written, or -1 at the end. */
    int read(short[] dst) throws IOException;
    /** Moves to the given position. */
    void seekMs(long ms) throws IOException;
    @Override void close();
}
