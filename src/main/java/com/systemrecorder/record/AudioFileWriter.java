package com.systemrecorder.record;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;

/** Takes 16-bit little-endian PCM and writes it to one file (WAV or MP3). */
public interface AudioFileWriter extends Closeable {

    void write(byte[] pcm16, int length) throws IOException;

    /** True if writing {@code pcmLength} more bytes would break the format's size limit. */
    boolean wouldOverflow(int pcmLength);

    /** Bytes on disk so far, roughly. */
    long fileBytes();

    /** Audio length written so far, in milliseconds. */
    long durationMs();

    Path path();

    int sampleRate();

    int channels();
}
