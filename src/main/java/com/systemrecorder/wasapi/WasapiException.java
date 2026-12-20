package com.systemrecorder.wasapi;

public class WasapiException extends RuntimeException {

    private final int hresult;

    public WasapiException(String message, int hresult) {
        super(message + String.format(" (HRESULT 0x%08X)", hresult));
        this.hresult = hresult;
    }

    protected WasapiException(String message) {
        super(message);
        this.hresult = 0;
    }

    public int hresult() {
        return hresult;
    }
}
