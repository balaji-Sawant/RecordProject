package com.systemrecorder.video;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Finds ffmpeg and ffprobe. First choice is the copy packed inside the jar (org.bytedeco
 * ffmpeg, GPL build with libx264), which javacpp unpacks to ~/.javacpp/cache the first time.
 * If that fails, an ffmpeg on PATH is used.
 */
public final class FfmpegTools {

    private static FfmpegTools instance;

    private final String ffmpeg;
    private final String ffprobe;
    private final String source;

    private FfmpegTools(String ffmpeg, String ffprobe, String source) {
        this.ffmpeg = ffmpeg;
        this.ffprobe = ffprobe;
        this.source = source;
    }

    /** Slow the first time (unpacks ~70 MB); call off the Swing thread. */
    public static synchronized FfmpegTools get() throws IOException {
        if (instance != null) {
            return instance;
        }
        String bundledError;
        try {
            String f = org.bytedeco.javacpp.Loader.load(org.bytedeco.ffmpeg.ffmpeg.class);
            String p = org.bytedeco.javacpp.Loader.load(org.bytedeco.ffmpeg.ffprobe.class);
            if (works(f) && works(p)) {
                return instance = new FfmpegTools(f, p, "built-in ffmpeg");
            }
            bundledError = "built-in ffmpeg did not start";
        } catch (Throwable t) {
            bundledError = t.toString();
        }
        if (works("ffmpeg") && works("ffprobe")) {
            return instance = new FfmpegTools("ffmpeg", "ffprobe", "ffmpeg from PATH");
        }
        throw new IOException("ffmpeg is not available (" + bundledError + ")");
    }

    private static boolean works(String exe) {
        try {
            Process p = new ProcessBuilder(exe, "-version").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public String ffmpeg() {
        return ffmpeg;
    }

    public String source() {
        return source;
    }

    /** Reads duration and which kinds of streams a file has. */
    public MediaInfo probe(Path file) throws IOException {
        List<String> cmd = List.of(ffprobe, "-v", "error",
                "-show_entries", "format=duration:stream=codec_type",
                "-of", "default=noprint_wrappers=1", file.toString());
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            if (!p.waitFor(30, TimeUnit.SECONDS) || p.exitValue() != 0) {
                throw new IOException("Cannot read this file: " + lastLine(out));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        double duration = -1;
        boolean video = false, audio = false;
        List<String> lines = new ArrayList<>(out.lines().toList());
        for (String line : lines) {
            line = line.trim();
            if (line.equals("codec_type=video")) video = true;
            else if (line.equals("codec_type=audio")) audio = true;
            else if (line.startsWith("duration=")) {
                try {
                    duration = Double.parseDouble(line.substring(9));
                } catch (NumberFormatException ignored) {
                    // "N/A" for some streams
                }
            }
        }
        if (duration <= 0) {
            throw new IOException("Cannot tell how long this file is.");
        }
        return new MediaInfo(duration, video, audio);
    }

    static String lastLine(String text) {
        String[] lines = text.strip().split("\\R");
        return lines.length == 0 ? "" : lines[lines.length - 1];
    }
}
