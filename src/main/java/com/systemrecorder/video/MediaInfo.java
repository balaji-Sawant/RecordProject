package com.systemrecorder.video;

/** What ffprobe says about a file. Duration is in seconds. */
public record MediaInfo(double duration, boolean hasVideo, boolean hasAudio) {
}
