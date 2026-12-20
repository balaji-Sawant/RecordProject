package com.systemrecorder.record;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;

/**
 * Writes a 16-bit PCM WAV file. The header's size fields are rewritten every couple of
 * seconds, so a file cut short by a crash or power loss is still playable up to that point.
 */
public final class WavWriter implements AudioFileWriter {

    /** WAV sizes are 32-bit; stay well under 4 GiB so players never choke. */
    public static final long MAX_DATA_BYTES = 3_900_000_000L;

    private static final int HEADER_BYTES = 44;
    private static final long HEADER_REFRESH_MS = 2000;

    private final Path path;
    private final RandomAccessFile file;
    private final int sampleRate;
    private final int channels;
    private final byte[] buffer = new byte[256 * 1024];
    private int buffered;
    private long dataBytes;
    private long lastHeaderWrite = System.currentTimeMillis();

    public WavWriter(Path path, int sampleRate, int channels) throws IOException {
        this.path = path;
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.file = new RandomAccessFile(path.toFile(), "rw");
        file.setLength(0);
        file.write(header(0));
    }

    @Override
    public void write(byte[] pcm16, int length) throws IOException {
        int off = 0;
        while (off < length) {
            int n = Math.min(length - off, buffer.length - buffered);
            System.arraycopy(pcm16, off, buffer, buffered, n);
            buffered += n;
            off += n;
            if (buffered == buffer.length) {
                flushBuffer();
            }
        }
        dataBytes += length;
        long now = System.currentTimeMillis();
        if (now - lastHeaderWrite >= HEADER_REFRESH_MS) {
            flushBuffer();
            writeSizes();
            lastHeaderWrite = now;
        }
    }

    private void flushBuffer() throws IOException {
        if (buffered > 0) {
            file.write(buffer, 0, buffered);
            buffered = 0;
        }
    }

    private void writeSizes() throws IOException {
        long end = file.getFilePointer();
        file.seek(4);
        file.write(le32(HEADER_BYTES - 8 + dataBytes));
        file.seek(40);
        file.write(le32(dataBytes));
        file.seek(end);
    }

    @Override
    public boolean wouldOverflow(int pcmLength) {
        return dataBytes + pcmLength > MAX_DATA_BYTES;
    }

    @Override
    public long fileBytes() {
        return HEADER_BYTES + dataBytes;
    }

    @Override
    public long durationMs() {
        return dataBytes * 1000L / ((long) sampleRate * channels * 2);
    }

    @Override
    public Path path() {
        return path;
    }

    @Override
    public int sampleRate() {
        return sampleRate;
    }

    @Override
    public int channels() {
        return channels;
    }

    @Override
    public void close() throws IOException {
        try {
            flushBuffer();
            writeSizes();
        } finally {
            file.close();
        }
    }

    private byte[] header(long data) {
        int byteRate = sampleRate * channels * 2;
        byte[] h = new byte[HEADER_BYTES];
        put(h, 0, "RIFF");
        System.arraycopy(le32(HEADER_BYTES - 8 + data), 0, h, 4, 4);
        put(h, 8, "WAVE");
        put(h, 12, "fmt ");
        System.arraycopy(le32(16), 0, h, 16, 4);       // fmt chunk size
        h[20] = 1;                                      // PCM
        h[22] = (byte) channels;
        System.arraycopy(le32(sampleRate), 0, h, 24, 4);
        System.arraycopy(le32(byteRate), 0, h, 28, 4);
        h[32] = (byte) (channels * 2);                  // block align
        h[34] = 16;                                     // bits per sample
        put(h, 36, "data");
        System.arraycopy(le32(data), 0, h, 40, 4);
        return h;
    }

    private static void put(byte[] h, int at, String s) {
        for (int i = 0; i < 4; i++) h[at + i] = (byte) s.charAt(i);
    }

    private static byte[] le32(long v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }
}
