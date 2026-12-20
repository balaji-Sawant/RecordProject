package com.systemrecorder.wasapi;

/**
 * The output device went away mid-recording: headphones plugged in or out, the
 * default device changed, or its format changed. The caller reopens the new default.
 */
public class DeviceLostException extends WasapiException {

    public DeviceLostException(String message) {
        super(message);
    }
}
