package com.systemrecorder.video;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.DoubleConsumer;

/**
 * Runs ffmpeg to put a song onto a video. Blocking: call it off the Swing thread.
 *
 * <p>When the video isn't trimmed, its picture is copied untouched (fast, no quality loss).
 * When it is trimmed, it's re-encoded with x264 so the cut lands on the exact frame;
 * stream copy can only cut at keyframes, which can be seconds away. If copying fails
 * (a codec the output container can't hold), it retries once with re-encoding.
 */
public final class MergeRunner {

    private final FfmpegTools tools;
    private volatile Process process;
    private volatile boolean cancelled;

    public MergeRunner(FfmpegTools tools) {
        this.tools = tools;
    }

    /** Stops ffmpeg; {@link #run} then throws and removes the half-written file. */
    public void cancel() {
        cancelled = true;
        Process p = process;
        if (p != null) p.destroyForcibly();
    }

    /** @param progress receives 0..1 now and then */
    public void run(MergeSpec spec, DoubleConsumer progress) throws IOException, InterruptedException {
        boolean copyVideo = !spec.videoTrimmed();
        try {
            exec(command(spec, copyVideo), spec.outputDuration(), progress);
        } catch (IOException e) {
            if (!copyVideo || cancelled) throw e;
            progress.accept(0);
            exec(command(spec, false), spec.outputDuration(), progress); // copy refused: re-encode
        }
    }

    List<String> command(MergeSpec s, boolean copyVideo) {
        List<String> c = new ArrayList<>(List.of(tools.ffmpeg(), "-hide_banner", "-nostdin", "-y"));
        c.addAll(inputs(s));
        AudioGraph a = audioGraph(s);
        c.addAll(List.of("-filter_complex", a.filter(), "-map", "0:v:0", "-map", "[" + a.label() + "]"));
        if (copyVideo) {
            c.addAll(List.of("-c:v", "copy"));
        } else {
            c.addAll(List.of("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p"));
        }
        c.addAll(List.of("-c:a", "aac", "-b:a", "192k",
                "-t", TimeText.ff(s.outputDuration()),
                "-movflags", "+faststart",
                "-progress", "pipe:1", "-nostats",
                s.output().toString()));
        return c;
    }

    /** Input 0 = the video (cut on input), input 1 = the song (whole; cut by atrim). */
    static List<String> inputs(MergeSpec s) {
        List<String> c = new ArrayList<>();
        // input 0: the video, cut on input so only the wanted part is decoded
        if (s.videoFrom() > 0) c.addAll(List.of("-ss", TimeText.ff(s.videoFrom())));
        c.addAll(List.of("-t", TimeText.ff(s.outputDuration()), "-i", s.video().toString()));
        // input 1: the song, whole. It's cut with atrim in the filter: cutting it on
        // input (-ss) made ffmpeg 7 stall when mixing (amix waited forever; tested 20 Dec 2026).
        c.addAll(List.of("-i", s.song().toString()));
        return c;
    }

    /** The audio filter graph and the label of its final output. Shared by save and preview. */
    record AudioGraph(String filter, String label) {
    }

    static AudioGraph audioGraph(MergeSpec s) {
        long delayMs = Math.round(s.songAt() * 1000);
        String trim = "atrim=start=" + TimeText.ff(s.songFrom()) + ":end=" + TimeText.ff(s.songTo())
                + ",asetpts=PTS-STARTPTS,";
        String song = "[1:a]" + trim + "aresample=48000,volume=" + vol(s.songVolume())
                + (delayMs > 0 ? ",adelay=delays=" + delayMs + ":all=1" : "")
                // No apad here: apad + x264 re-encode makes ffmpeg 7 stall mid-file (found by
                // bisecting, 20 Dec 2026). A song shorter than the video simply ends early.
                + "[song]";
        boolean mix = !s.removeOriginal() && s.videoInfo().hasAudio();
        StringBuilder f = new StringBuilder(song);
        String last;
        if (mix) {
            f.append(";[0:a]aresample=48000,volume=").append(vol(s.originalVolume())).append("[orig]");
            // "longest": whichever of the two runs longer keeps playing; -t sets the real end
            f.append(";[orig][song]amix=inputs=2:duration=longest:normalize=0[mixed]");
            last = "mixed";
        } else {
            last = "song";
        }
        if (Math.abs(s.finalVolume() - 1) > 0.005) {
            f.append(";[").append(last).append("]volume=").append(vol(s.finalVolume()));
            if (s.finalVolume() > 1) {
                // a boost would clip the loud parts harshly; the limiter holds peaks just under
                // full scale. level=0 turns off its auto-gain, which would otherwise change loudness.
                f.append(",alimiter=limit=0.95:level=0");
            }
            f.append("[final]");
            last = "final";
        }
        if (s.fadeOut() && s.fadeStart() > 0) {
            f.append(";[").append(last).append("]afade=t=out:st=")
                    .append(TimeText.ff(s.fadeStart())).append(":d=2[faded]");
            last = "faded";
        }
        return new AudioGraph(f.toString(), last);
    }

    private static String vol(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    private void exec(List<String> cmd, double duration, DoubleConsumer progress) throws IOException, InterruptedException {
        if (cancelled) throw new IOException("Cancelled");
        Process p = new ProcessBuilder(cmd).start();
        process = p;

        // stderr holds the log; keep the tail for error messages (and keep it drained)
        Deque<String> tail = new ArrayDeque<>();
        Thread errReader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    synchronized (tail) {
                        tail.addLast(line);
                        if (tail.size() > 12) tail.removeFirst();
                    }
                }
            } catch (IOException ignored) {
                // process ended
            }
        }, "ffmpeg-stderr");
        errReader.setDaemon(true);
        errReader.start();

        // stdout carries "-progress" key=value lines
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("out_time_us=") || line.startsWith("out_time_ms=")) {
                    try {
                        double sec = Long.parseLong(line.substring(line.indexOf('=') + 1).trim()) / 1_000_000.0;
                        progress.accept(Math.max(0, Math.min(1, sec / duration)));
                    } catch (NumberFormatException ignored) {
                        // "N/A" at the start
                    }
                }
            }
        }
        int exit = p.waitFor();
        errReader.join(2000);
        process = null;
        if (cancelled) {
            Files.deleteIfExists(java.nio.file.Path.of(cmd.get(cmd.size() - 1)));
            throw new IOException("Cancelled");
        }
        if (exit != 0) {
            Files.deleteIfExists(java.nio.file.Path.of(cmd.get(cmd.size() - 1)));
            String log;
            synchronized (tail) {
                log = String.join("\n", tail);
            }
            throw new IOException("ffmpeg failed (exit " + exit + "):\n" + log);
        }
        progress.accept(1);
    }
}
