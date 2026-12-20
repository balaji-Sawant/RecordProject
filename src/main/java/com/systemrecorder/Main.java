package com.systemrecorder;

import com.systemrecorder.record.OutputFormat;
import com.systemrecorder.record.RecordSettings;
import com.systemrecorder.record.Recorder;
import com.systemrecorder.ui.MainWindow;

import javax.swing.*;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Starts the window. For testing without the window:
 * {@code java -jar SystemAudioRecorder.jar --record <folder> <seconds> [wav|mp3]}
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        if (!System.getProperty("os.name", "").toLowerCase().startsWith("windows")) {
            System.err.println("This recorder uses Windows audio (WASAPI) and only runs on Windows.");
            System.exit(1);
        }
        if ((args.length == 3 || args.length == 4) && args[0].equals("--record")) {
            OutputFormat format = args.length == 4 ? OutputFormat.valueOf(args[3].toUpperCase()) : OutputFormat.WAV;
            System.exit(recordHeadless(Paths.get(args[1]), Long.parseLong(args[2]), format));
        }
        SwingUtilities.invokeLater(() -> {
            com.systemrecorder.ui.Theme.install();
            new MainWindow().setVisible(true);
        });
    }

    private static int recordHeadless(Path folder, long seconds, OutputFormat format) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        int[] exit = {0};
        float[] maxPeak = {0};
        Recorder r = new Recorder(new RecordSettings(folder, "Test", 0, seconds * 1000, format, 192), new Recorder.Listener() {
            public void onDevice(String name, String format) {
                System.out.println("Device: " + name + " (" + format + ")");
            }

            public void onFileStarted(Path file) {
                System.out.println("File: " + file);
            }

            public void onProgress(long elapsedMs, Path file, long bytes, float peak) {
                maxPeak[0] = Math.max(maxPeak[0], peak);
            }

            public void onStatus(String message) {
                System.out.println("Status: " + message);
            }

            public void onStopped(List<Path> files, String error) {
                System.out.printf("Stopped. files=%s error=%s maxPeak=%.3f%n", files, error, maxPeak[0]);
                exit[0] = error == null ? 0 : 2;
                done.countDown();
            }
        });
        r.start();
        done.await();
        return exit[0];
    }
}
