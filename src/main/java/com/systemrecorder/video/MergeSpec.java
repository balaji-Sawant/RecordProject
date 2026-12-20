package com.systemrecorder.video;

import java.nio.file.Path;

/**
 * Everything needed to put a song onto a video. Times are seconds; null start/end means
 * "from the beginning" / "to the end".
 *
 * @param songAt         where in the (trimmed) video the song begins
 * @param removeOriginal true = the video's own sound is dropped; false = mixed under the song
 * @param originalVolume 0..2 (1 = unchanged), used only when mixing
 * @param songVolume     0..2 (1 = unchanged)
 * @param fadeOut        fade the sound out over the last 2 seconds
 * @param finalVolume    0..2, applied to the whole finished soundtrack (song + original together)
 * @param previewFrom    0 for a real save; for preview, how far into the result this spec starts
 *                       (see {@link #startingAt})
 */
public record MergeSpec(
        Path video, MediaInfo videoInfo, Double videoStart, Double videoEnd,
        Path song, MediaInfo songInfo, Double songStart, Double songEnd,
        double songAt, boolean removeOriginal, double originalVolume, double songVolume,
        boolean fadeOut, Path output, double finalVolume, double previewFrom) {

    /** Without a final volume (100%) and not a preview. */
    public MergeSpec(Path video, MediaInfo videoInfo, Double videoStart, Double videoEnd,
                     Path song, MediaInfo songInfo, Double songStart, Double songEnd,
                     double songAt, boolean removeOriginal, double originalVolume, double songVolume,
                     boolean fadeOut, Path output) {
        this(video, videoInfo, videoStart, videoEnd, song, songInfo, songStart, songEnd,
                songAt, removeOriginal, originalVolume, songVolume, fadeOut, output, 1.0, 0);
    }

    /**
     * The same result, but starting {@code p} seconds in: used by the preview to start or
     * seek anywhere. Trims, song position and fade are all shifted so what is heard and
     * seen matches the saved file at that moment.
     */
    public MergeSpec startingAt(double p) {
        if (p <= 0) return this;
        double newSongAt, newSongStart = songFrom(), newSongVolume = songVolume;
        if (p <= songAt) {
            newSongAt = songAt - p;
        } else {
            newSongAt = 0;
            newSongStart = songFrom() + (p - songAt);
            if (newSongStart >= songTo() - 0.02) { // song already over at this point
                newSongStart = songTo() - 0.02;
                newSongVolume = 0;
            }
        }
        return new MergeSpec(video, videoInfo, videoFrom() + p, videoTo(), song, songInfo, newSongStart, songTo(),
                newSongAt, removeOriginal, originalVolume, newSongVolume, fadeOut, output, finalVolume, previewFrom + p);
    }

    /** Where the 2-second fade-out begins, in this spec's own timeline; negative = no fade. */
    double fadeStart() {
        double fullLength = outputDuration() + previewFrom;
        if (!fadeOut || fullLength <= 3) return -1;
        // preview started inside the fade: start fading at once (slightly late, fine for a preview)
        return Math.max(0.001, fullLength - 2 - previewFrom);
    }

    double videoFrom() {
        return videoStart == null ? 0 : videoStart;
    }

    double videoTo() {
        return videoEnd == null ? videoInfo.duration() : videoEnd;
    }

    /** Length of the finished video. */
    public double outputDuration() {
        return videoTo() - videoFrom();
    }

    double songFrom() {
        return songStart == null ? 0 : songStart;
    }

    double songTo() {
        return songEnd == null ? songInfo.duration() : songEnd;
    }

    boolean videoTrimmed() {
        return videoStart != null && videoStart > 0
                || videoEnd != null && videoEnd < videoInfo.duration();
    }

    /** Checks the times make sense; returns a message for the user, or null if fine. */
    public String problem() {
        if (videoFrom() >= videoInfo.duration()) return "Video start is after the end of the video.";
        if (videoTo() <= videoFrom()) return "Video end must be after video start.";
        if (videoTo() > videoInfo.duration() + 0.05) {
            return "Video end is past the video's length (" + TimeText.format(videoInfo.duration()) + ").";
        }
        if (songFrom() >= songInfo.duration()) return "Song start is after the end of the song.";
        if (songTo() <= songFrom()) return "Song end must be after song start.";
        if (songTo() > songInfo.duration() + 0.05) {
            return "Song end is past the song's length (" + TimeText.format(songInfo.duration()) + ").";
        }
        if (songAt >= outputDuration()) {
            return "\"Song starts at\" is after the end of the trimmed video ("
                    + TimeText.format(outputDuration()) + ").";
        }
        if (output.toAbsolutePath().equals(video.toAbsolutePath()) || output.toAbsolutePath().equals(song.toAbsolutePath())) {
            return "Save the result under a new name, not over the video or song.";
        }
        return null;
    }
}
