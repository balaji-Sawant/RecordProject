package com.systemrecorder.wasapi;

/** HRESULT helpers and the WASAPI codes we react to. */
final class Hr {

    static final int AUDCLNT_E_DEVICE_INVALIDATED = 0x88890004;
    static final int AUDCLNT_E_SERVICE_NOT_RUNNING = 0x88890010;
    static final int E_NOTFOUND = 0x80070490;

    private Hr() {
    }

    static int check(String what, int hr) {
        if (hr < 0) {
            if (hr == AUDCLNT_E_DEVICE_INVALIDATED) {
                throw new DeviceLostException(what + ": the audio device was removed or changed");
            }
            if (hr == E_NOTFOUND) {
                throw new WasapiException(what + ": no speaker/output device is enabled", hr);
            }
            if (hr == AUDCLNT_E_SERVICE_NOT_RUNNING) {
                throw new WasapiException(what + ": the Windows Audio service is not running", hr);
            }
            throw new WasapiException(what + " failed", hr);
        }
        return hr;
    }
}
