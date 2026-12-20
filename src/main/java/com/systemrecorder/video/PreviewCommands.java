package com.systemrecorder.video;

import java.util.ArrayList;
import java.util.List;

/**
 * ffmpeg commands that play the would-be result into pipes instead of a file: one for
 * picture (raw BGR frames, fixed size and rate) and one for sound (raw 16-bit PCM). They
 * use the same trims and audio filters as {@link MergeRunner}, so the preview matches the save.
 */
public final class PreviewCommands {

    public static final int WIDTH = 640;
    public static final int HEIGHT = 360;
    public static final int FPS = 25;
    public static final int SAMPLE_RATE = 48000;

    private PreviewCommands() {
    }

    /** Raw frames of WIDTH×HEIGHT×3 bytes (BGR), FPS per second; letterboxed to keep the shape. */
    public static List<String> video(FfmpegTools t, MergeSpec s, boolean oneFrame) {
        List<String> c = new ArrayList<>(List.of(t.ffmpeg(), "-hide_banner", "-nostdin", "-loglevel", "error"));
        if (s.videoFrom() > 0) c.addAll(List.of("-ss", TimeText.ff(s.videoFrom())));
        c.addAll(List.of("-t", TimeText.ff(s.outputDuration()), "-i", s.video().toString(), "-an",
                "-vf", "fps=" + FPS + ",scale=" + WIDTH + ":" + HEIGHT + ":force_original_aspect_ratio=decrease,"
                        + "pad=" + WIDTH + ":" + HEIGHT + ":(ow-iw)/2:(oh-ih)/2,format=bgr24"));
        if (oneFrame) c.addAll(List.of("-frames:v", "1"));
        c.addAll(List.of("-f", "rawvideo", "pipe:1"));
        return c;
    }

    /** Raw stereo 16-bit little-endian PCM at SAMPLE_RATE: exactly the sound the saved file would have. */
    public static List<String> audio(FfmpegTools t, MergeSpec s) {
        List<String> c = new ArrayList<>(List.of(t.ffmpeg(), "-hide_banner", "-nostdin", "-loglevel", "error"));
        c.addAll(MergeRunner.inputs(s));
        MergeRunner.AudioGraph g = MergeRunner.audioGraph(s);
        c.addAll(List.of("-filter_complex", g.filter(), "-map", "[" + g.label() + "]",
                "-t", TimeText.ff(s.outputDuration()),
                "-ac", "2", "-ar", String.valueOf(SAMPLE_RATE), "-f", "s16le", "pipe:1"));
        return c;
    }
}
