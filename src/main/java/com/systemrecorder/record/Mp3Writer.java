package com.systemrecorder.record;

import de.sciss.jump3r.lowlevel.LameEncoder;

import javax.sound.sampled.AudioFormat;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Encodes 16-bit PCM to a constant-bitrate MP3 with jump3r (a pure-Java LAME port), so
 * no external encoder is needed. MP3 frames stand alone: if the PC crashes, the file
 * still plays up to the last flush (every 2 seconds).
 *
 * <p>MP3 carries at most two channels. A surround device (5.1, 7.1) is reduced to its
 * front left and right channels.
 */
public final class Mp3Writer implements AudioFileWriter {

    private static final long FLUSH_MS = 2000;

    private final Path path;
    private final int sampleRate;
    private final int channels;      // channels coming in
    private final int outChannels;   // channels going to the encoder (1 or 2)
    private final LameEncoder encoder;
    private final OutputStream out;
    private final byte[] mp3Buffer;
    private final int pcmChunk;
    private byte[] stereo = new byte[0];
    private long pcmBytesIn;
    private long fileBytes;
    private long lastFlush = System.currentTimeMillis();

    public Mp3Writer(Path path, int sampleRate, int channels, int kbps) throws IOException {
        this.path = path;
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.outChannels = Math.min(channels, 2);
        AudioFormat source = new AudioFormat(sampleRate, 16, outChannels, true, false);
        int mode = outChannels == 1 ? LameEncoder.CHANNEL_MODE_MONO : LameEncoder.CHANNEL_MODE_JOINT_STEREO;
        this.encoder = new LameEncoder(source, kbps, mode, LameEncoder.QUALITY_MIDDLE, false);
        this.pcmChunk = encoder.getPCMBufferSize();
        this.mp3Buffer = new byte[encoder.getMP3BufferSize()];
        this.out = new BufferedOutputStream(Files.newOutputStream(path), 64 * 1024);
    }

    @Override
    public void write(byte[] pcm16, int length) throws IOException {
        pcmBytesIn += length;
        byte[] data = pcm16;
        int len = length;
        if (channels > 2) {
            len = frontPair(pcm16, length);
            data = stereo;
        }
        for (int off = 0; off < len; off += pcmChunk) {
            int n = Math.min(pcmChunk, len - off);
            int encoded = encoder.encodeBuffer(data, off, n, mp3Buffer);
            if (encoded > 0) {
                out.write(mp3Buffer, 0, encoded);
                fileBytes += encoded;
            }
        }
        long now = System.currentTimeMillis();
        if (now - lastFlush >= FLUSH_MS) {
            out.flush();
            lastFlush = now;
        }
    }

    /** Copies the first two channels of each frame into {@link #stereo}; returns the byte count. */
    private int frontPair(byte[] pcm, int length) {
        int frames = length / (channels * 2);
        int need = frames * 4;
        if (stereo.length < need) stereo = new byte[need];
        for (int f = 0; f < frames; f++) {
            System.arraycopy(pcm, f * channels * 2, stereo, f * 4, 4);
        }
        return need;
    }

    @Override
    public boolean wouldOverflow(int pcmLength) {
        return false; // MP3 has no size field to overflow
    }

    @Override
    public long fileBytes() {
        return fileBytes;
    }

    @Override
    public long durationMs() {
        return pcmBytesIn * 1000L / ((long) sampleRate * channels * 2);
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
            int encoded = encoder.encodeFinish(mp3Buffer);
            if (encoded > 0) {
                out.write(mp3Buffer, 0, encoded);
                fileBytes += encoded;
            }
        } finally {
            encoder.close();
            out.close();
        }
    }
}
