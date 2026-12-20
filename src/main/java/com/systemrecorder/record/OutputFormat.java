package com.systemrecorder.record;

public enum OutputFormat {
    WAV("WAV", ".wav"),
    MP3("MP3", ".mp3");

    private final String label;
    private final String extension;

    OutputFormat(String label, String extension) {
        this.label = label;
        this.extension = extension;
    }

    public String extension() {
        return extension;
    }

    @Override
    public String toString() {
        return label;
    }
}
