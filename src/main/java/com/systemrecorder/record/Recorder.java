package com.systemrecorder.record;

import com.systemrecorder.wasapi.DeviceLostException;
import com.systemrecorder.wasapi.LoopbackCapture;
import com.systemrecorder.wasapi.WasapiException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs one recording on its own thread: captures system audio and writes WAV or MP3 files.
 *
 * <p>If the output device changes mid-recording (headphones plugged in, default device
 * switched), it reopens the new default and carries on, in the same file when the
 * format matches and in a new file when it does not.
 *
 * <p>Listener methods are called on the recording thread; the UI must hop to the EDT.
 */
public final class Recorder {

    public interface Listener {
        /** A device was opened (also after a device change). */
        void onDevice(String deviceName, String format);

        void onFileStarted(Path file);

        /** About ten times a second. */
        void onProgress(long elapsedMs, Path file, long fileBytes, float peak);

        /** A transient state worth showing, e.g. waiting for a device to come back. */
        void onStatus(String message);

        /** Always called exactly once at the end. {@code error} is null on a normal stop. */
        void onStopped(List<Path> files, String error);
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final long POLL_MS = 10;
    private static final long PROGRESS_MS = 100;
    private static final long DEVICE_RETRY_MS = 1000;

    private final RecordSettings settings;
    private final Listener listener;
    private final List<Path> files = new ArrayList<>();
    private volatile boolean running;
    private volatile boolean paused;
    private final java.util.concurrent.atomic.AtomicBoolean newFileRequested = new java.util.concurrent.atomic.AtomicBoolean();
    private Thread thread;

    private AudioFileWriter wav;
    private float peakSinceReport;

    public Recorder(RecordSettings settings, Listener listener) {
        this.settings = settings;
        this.listener = listener;
    }

    public synchronized void start() {
        if (thread != null) {
            throw new IllegalStateException("already started");
        }
        running = true;
        thread = new Thread(this::run, "system-audio-recorder");
        thread.start();
    }

    /** Asks the recording to finish; the file is closed and onStopped follows shortly. */
    public void stop() {
        running = false;
    }

    /** Stops and waits for the file to be closed. */
    public void stopAndWait(long timeoutMs) throws InterruptedException {
        stop();
        Thread t = thread;
        if (t != null) {
            t.join(timeoutMs);
        }
    }

    public boolean isRunning() {
        return running;
    }

    /**
     * Pauses or resumes. While paused, captured sound is thrown away and the timer and
     * auto-stop clock stand still; the same file continues on resume.
     */
    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    public boolean isPaused() {
        return paused;
    }

    /**
     * Finishes the current file and starts a fresh one straight away, without stopping.
     * Also resumes if paused, and restarts the timer and auto-stop clock.
     */
    public void startNewFile() {
        newFileRequested.set(true);
    }

    private void run() {
        String error = null;
        try {
            Files.createDirectories(settings.folder());
            LoopbackCapture.initThread();
            try {
                record();
            } finally {
                LoopbackCapture.uninitThread();
            }
        } catch (IOException e) {
            error = "Could not write the file: " + e.getMessage();
        } catch (java.io.UncheckedIOException e) {
            error = "Could not write the file: " + e.getCause().getMessage();
        } catch (WasapiException e) {
            error = e.getMessage();
        } catch (RuntimeException e) {
            error = e.toString();
        } finally {
            running = false;
            try {
                closeFile();
            } catch (IOException e) {
                if (error == null) error = "Could not finish the file: " + e.getMessage();
            }
            listener.onStopped(List.copyOf(files), error);
        }
    }

    private void record() throws IOException {
        long lastProgress = 0;
        long activeMs = 0; // recorded time, pauses excluded
        long lastTick = System.currentTimeMillis();
        LoopbackCapture.Sink discard = (pcm, len, peak) -> { };
        while (running) {
            LoopbackCapture capture = openDevice();
            if (capture == null) {
                return; // stopped while waiting for a device
            }
            try {
                listener.onDevice(capture.deviceName(), capture.formatDescription());
                if (wav != null && (wav.sampleRate() != capture.sampleRate() || wav.channels() != capture.channels())) {
                    closeFile(); // new device has a different format: it cannot share the file
                }
                LoopbackCapture.Sink sink = (pcm, len, peak) -> write(capture, pcm, len, peak);
                while (running) {
                    if (newFileRequested.getAndSet(false)) {
                        closeFile();
                        paused = false;
                        activeMs = 0;
                    }
                    if (wav == null) {
                        openFile(capture);
                    }
                    boolean wasPaused = paused;
                    capture.pump(wasPaused ? discard : sink); // keep draining while paused
                    long now = System.currentTimeMillis();
                    if (!wasPaused) {
                        activeMs += now - lastTick;
                    }
                    lastTick = now;
                    if (settings.stopAfterMs() > 0 && activeMs >= settings.stopAfterMs()) {
                        running = false;
                    }
                    if (now - lastProgress >= PROGRESS_MS) {
                        lastProgress = now;
                        listener.onProgress(activeMs, wav.path(), wav.fileBytes(), peakSinceReport);
                        peakSinceReport = 0;
                    }
                    sleep(POLL_MS);
                }
            } catch (DeviceLostException e) {
                listener.onStatus("Output device changed, switching to the new one…");
            } finally {
                capture.close();
            }
        }
    }

    private void write(LoopbackCapture capture, byte[] pcm, int len, float peak) {
        try {
            boolean split = settings.splitEveryMs() > 0 && wav.durationMs() >= settings.splitEveryMs();
            if (split || wav.wouldOverflow(len)) {
                closeFile();
                openFile(capture);
            }
            wav.write(pcm, len);
            peakSinceReport = Math.max(peakSinceReport, peak);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Opens the default device, retrying while none is available. Null if stopped meanwhile. */
    private LoopbackCapture openDevice() {
        boolean told = false;
        while (running) {
            try {
                return LoopbackCapture.openDefault();
            } catch (WasapiException e) {
                if (!told) {
                    listener.onStatus("Waiting for an output device… (" + e.getMessage() + ")");
                    told = true;
                }
                sleep(DEVICE_RETRY_MS);
            }
        }
        return null;
    }

    private void openFile(LoopbackCapture capture) throws IOException {
        Path file = uniqueName();
        wav = settings.format() == OutputFormat.MP3
                ? new Mp3Writer(file, capture.sampleRate(), capture.channels(), settings.mp3Kbps())
                : new WavWriter(file, capture.sampleRate(), capture.channels());
        files.add(file);
        listener.onFileStarted(file);
    }

    private void closeFile() throws IOException {
        if (wav != null) {
            AudioFileWriter w = wav;
            wav = null;
            w.close();
        }
    }

    private Path uniqueName() {
        String base = sanitize(settings.prefix()) + "_" + LocalDateTime.now().format(STAMP);
        String ext = settings.format().extension();
        Path p = settings.folder().resolve(base + ext);
        for (int i = 2; Files.exists(p); i++) {
            p = settings.folder().resolve(base + "_" + i + ext);
        }
        return p;
    }

    static String sanitize(String prefix) {
        String s = prefix == null ? "" : prefix.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        return s.isEmpty() ? "Recording" : s;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
