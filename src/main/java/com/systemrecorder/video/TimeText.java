package com.systemrecorder.video;

import java.util.Locale;

/** Reads and writes times like "75", "1:15", "0:01:15.5". */
public final class TimeText {

    private TimeText() {
    }

    /** Seconds, or null for a blank field. Throws IllegalArgumentException for nonsense. */
    public static Double parse(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) {
            return null;
        }
        String[] parts = t.split(":");
        if (parts.length > 3) {
            throw new IllegalArgumentException("\"" + t + "\" is not a time");
        }
        double total = 0;
        try {
            for (String part : parts) {
                double v = Double.parseDouble(part.trim());
                if (v < 0) throw new NumberFormatException();
                total = total * 60 + v;
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("\"" + t + "\" is not a time. Use e.g. 1:30 or 0:01:30.5");
        }
        return total;
    }

    /** 3725.4 → "1:02:05.4"; 65 → "1:05". */
    public static String format(double seconds) {
        long tenths = Math.round(seconds * 10);
        long h = tenths / 36000;
        long m = (tenths / 600) % 60;
        long s = (tenths / 10) % 60;
        long f = tenths % 10;
        String base = h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.ROOT, "%d:%02d", m, s);
        return f == 0 ? base : base + "." + f;
    }

    /** ffmpeg wants plain seconds with a dot, whatever the PC's locale. */
    static String ff(double seconds) {
        return String.format(Locale.ROOT, "%.3f", seconds);
    }
}
