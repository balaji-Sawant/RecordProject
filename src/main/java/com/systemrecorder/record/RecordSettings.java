package com.systemrecorder.record;

import java.nio.file.Path;

/**
 * @param folder       where files are saved (created if missing)
 * @param prefix       file name start; the date and time are appended
 * @param splitEveryMs start a new file after this much audio; 0 = never
 * @param stopAfterMs  stop by itself after this long; 0 = only when Stop is pressed
 * @param format       WAV or MP3
 * @param mp3Kbps      MP3 bitrate in kbit/s (ignored for WAV)
 */
public record RecordSettings(Path folder, String prefix, long splitEveryMs, long stopAfterMs,
                             OutputFormat format, int mp3Kbps) {
}
