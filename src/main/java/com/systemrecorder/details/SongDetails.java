package com.systemrecorder.details;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Saves "song.details.json" next to a song: lyric lines with times, every heard word, silences,
 * loudness and tempo, so later work on the song (subtitles, cutting video to it) need not transcribe
 * it again. The work is done by {@code song_details.py} (packed in the jar) with Python + faster-whisper;
 * without those the feature is simply unavailable.
 *
 * <p>Jobs run one at a time in the background; the script lowers its own priority.
 */
public final class SongDetails {

    /** What the window shows; called on the job's thread. */
    public interface Listener {
        void onProgress(Path song, String text);

        void onDone(Path song, Path details, String summary);

        void onFailed(Path song, String error);
    }

    public enum Language {
        AUTO("auto", "Detect"), MARATHI("mr", "Marathi"), HINDI("hi", "Hindi"), ENGLISH("en", "English");

        public final String code;
        private final String label;

        Language(String code, String label) {
            this.code = code;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static volatile String python; // "" = looked, none found
    private final ExecutorService jobs = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "song-details");
        t.setDaemon(true);
        return t;
    });
    private final Listener listener;
    private volatile Process running;
    private volatile int queued;

    public SongDetails(Listener listener) {
        this.listener = listener;
    }

    public static Path detailsFile(Path song) {
        return song.resolveSibling(stem(song) + ".details.json");
    }

    public static Path lyricsFile(Path song) {
        return song.resolveSibling(stem(song) + ".lyrics.txt");
    }

    private static String stem(Path song) {
        String n = song.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    /** True if Python with faster-whisper is installed. Slow the first time (starts Python). */
    public static boolean available() {
        return !findPython().isEmpty();
    }

    public int pending() {
        return queued;
    }

    /** Adds a song to the queue. {@code force} recognises the words again even if they were saved. */
    public void submit(Path song, Language lang, boolean force) {
        queue(song, lang, force, 0);
    }

    /** After a recording: skipped for recordings longer than 15 minutes (talk, not a song). */
    public void submitAuto(Path song, Language lang) {
        queue(song, lang, false, 15);
    }

    private void queue(Path song, Language lang, boolean force, int maxMinutes) {
        queued++;
        jobs.submit(() -> {
            try {
                run(song, lang, force, maxMinutes);
            } finally {
                queued--;
            }
        });
    }

    /** Stops the current job (e.g. when the app exits). */
    public void shutdown() {
        jobs.shutdownNow();
        Process p = running;
        if (p != null) {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
        }
    }

    private void run(Path song, Language lang, boolean force, int maxMinutes) {
        String py = findPython();
        if (py.isEmpty()) {
            listener.onFailed(song, "Python with faster-whisper is not installed");
            return;
        }
        if (!Files.isRegularFile(song)) {
            listener.onFailed(song, "file not found");
            return;
        }
        try {
            Path script = extractScript();
            List<String> cmd = new ArrayList<>(List.of(py, "-I", "-X", "utf8", script.toString(),
                    song.toString(), "--lang", lang.code));
            if (force) cmd.add("--force");
            if (maxMinutes > 0) cmd.addAll(List.of("--max-minutes", String.valueOf(maxMinutes)));
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            pb.environment().put("PYTHONIOENCODING", "utf-8");
            pb.environment().put("HF_HUB_DISABLE_SYMLINKS_WARNING", "1");
            listener.onProgress(song, "starting");
            Process p = pb.start();
            running = p;
            String done = null;
            StringBuilder last = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.startsWith("STEP ")) listener.onProgress(song, line.substring(5));
                    else if (line.startsWith("PROGRESS ")) listener.onProgress(song, "recognising words " + line.substring(9) + "%");
                    else if (line.startsWith("DONE ")) done = line.substring(5);
                    else if (line.startsWith("SKIP ")) done = line;
                    else if (!line.isBlank() && !line.toLowerCase().contains("warn")) {
                        last.setLength(0);
                        last.append(line.trim());
                    }
                }
            }
            int exit = p.waitFor();
            running = null;
            if (exit == 0 && done != null) {
                listener.onDone(song, detailsFile(song), done.replaceAll(":.*$", ""));
            } else if (!Thread.currentThread().isInterrupted()) {
                listener.onFailed(song, last.length() > 0 ? last.toString() : "stopped (exit " + exit + ")");
            }
        } catch (IOException e) {
            listener.onFailed(song, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The script lives in the jar; Python needs a real file. Kept in %LOCALAPPDATA% between runs. */
    private static Path extractScript() throws IOException {
        String base = System.getenv("LOCALAPPDATA");
        Path dir = base != null ? Paths.get(base, "SystemAudioRecorder") : Paths.get(System.getProperty("java.io.tmpdir"));
        Files.createDirectories(dir);
        Path target = dir.resolve("song_details.py");
        try (InputStream in = SongDetails.class.getResourceAsStream("/song_details.py")) {
            if (in == null) throw new IOException("song_details.py missing from the app");
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    private static String findPython() {
        String found = python;
        if (found != null) return found;
        List<String> candidates = new ArrayList<>();
        String local = System.getenv("LOCALAPPDATA");
        if (local != null) {
            Path dir = Paths.get(local, "Programs", "Python");
            if (Files.isDirectory(dir)) {
                try (Stream<Path> s = Files.list(dir)) {
                    s.map(p -> p.resolve("python.exe")).filter(Files::isRegularFile)
                            .sorted(Comparator.comparing(Path::toString).reversed())
                            .forEach(p -> candidates.add(p.toString()));
                } catch (IOException ignored) {
                    // try PATH below
                }
            }
        }
        candidates.add("python");
        candidates.add("py");
        found = "";
        for (String c : candidates) {
            try {
                Process p = new ProcessBuilder(c, "-I", "-c", "import faster_whisper, av, numpy")
                        .redirectErrorStream(true).redirectOutput(new File("NUL")).start();
                if (p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    found = c;
                    break;
                }
                p.destroyForcibly();
            } catch (IOException e) {
                // not this one
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        python = found;
        return found;
    }
}
