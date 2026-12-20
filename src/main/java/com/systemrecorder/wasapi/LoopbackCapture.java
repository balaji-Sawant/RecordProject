package com.systemrecorder.wasapi;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Guid.GUID;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * Records whatever Windows is playing on the default output device, using WASAPI
 * loopback (the same mechanism Windows uses for "what you hear" capture). Nothing
 * needs installing: no Stereo Mix, no virtual cable.
 *
 * <p>Every method must run on one thread, and that thread must have called
 * {@link #initThread()} first. The output is 16-bit little-endian PCM at the device's
 * own sample rate and channel count.
 *
 * <p>Vtable slot numbers come from mmdeviceapi.h and audioclient.h. IUnknown owns 0-2.
 */
public final class LoopbackCapture implements AutoCloseable {

    /** Receives each captured chunk as 16-bit PCM. The array is reused: copy or write it at once. */
    public interface Sink {
        void onData(byte[] pcm16, int length, float peak);
    }

    // --- GUIDs ---------------------------------------------------------------
    private static final GUID CLSID_MMDeviceEnumerator = new GUID("{BCDE0395-E52F-467C-8E3D-C4579291692E}");
    private static final GUID IID_IMMDeviceEnumerator = new GUID("{A95664D2-9614-4F35-A746-DE8DB63617E6}");
    private static final GUID IID_IAudioClient = new GUID("{1CB9AD4C-DBFA-4C32-B178-C2F568A703B2}");
    private static final GUID IID_IAudioCaptureClient = new GUID("{C8ADBD64-E71E-48A0-A4DE-185C395CD317}");
    private static final GUID IID_IAudioRenderClient = new GUID("{F294ACFC-3146-4483-A7BF-ADDCA7C260E2}");
    private static final GUID PKEY_Device_FriendlyName = new GUID("{A45C254E-DF1C-4EFD-8020-67D146A850E0}");
    private static final int PKEY_Device_FriendlyName_PID = 14;

    // --- constants -----------------------------------------------------------
    private static final int CLSCTX_ALL = 0x17;
    private static final int COINIT_MULTITHREADED = 0x0;
    private static final int eRender = 0;
    private static final int eConsole = 0;
    private static final int AUDCLNT_SHAREMODE_SHARED = 0;
    private static final int AUDCLNT_STREAMFLAGS_LOOPBACK = 0x00020000;
    private static final int AUDCLNT_BUFFERFLAGS_SILENT = 0x2;
    private static final long ONE_SECOND_HNS = 10_000_000L; // REFERENCE_TIME is in 100 ns units
    private static final int VT_LPWSTR = 31;

    private static final int WAVE_FORMAT_PCM = 1;
    private static final int WAVE_FORMAT_IEEE_FLOAT = 3;
    private static final int WAVE_FORMAT_EXTENSIBLE = 0xFFFE;

    // IMMDeviceEnumerator
    private static final int ENUM_GetDefaultAudioEndpoint = 4;
    // IMMDevice
    private static final int DEV_Activate = 3;
    private static final int DEV_OpenPropertyStore = 4;
    // IPropertyStore
    private static final int PS_GetValue = 5;
    // IAudioClient
    private static final int AC_Initialize = 3;
    private static final int AC_GetBufferSize = 4;
    private static final int AC_GetCurrentPadding = 6;
    private static final int AC_GetMixFormat = 8;
    private static final int AC_Start = 10;
    private static final int AC_Stop = 11;
    private static final int AC_GetService = 14;
    // IAudioCaptureClient
    private static final int CC_GetBuffer = 3;
    private static final int CC_ReleaseBuffer = 4;
    private static final int CC_GetNextPacketSize = 5;
    // IAudioRenderClient
    private static final int RC_GetBuffer = 3;
    private static final int RC_ReleaseBuffer = 4;

    // --- state ---------------------------------------------------------------
    private ComObject enumerator;
    private ComObject device;
    private ComObject captureAudioClient;
    private ComObject captureClient;
    private ComObject renderAudioClient;
    private ComObject renderClient;
    private Pointer mixFormat;

    private int renderBufferFrames;
    private int channels;
    private int sampleRate;
    private int bitsPerSample;
    private int blockAlign;
    private boolean isFloat;
    private String deviceName = "Default output";

    private byte[] out = new byte[0];

    private LoopbackCapture() {
    }

    /** Joins this thread to COM. Call once on the recording thread before {@link #openDefault()}. */
    public static void initThread() {
        int hr = Ole32.INSTANCE.CoInitializeEx(null, COINIT_MULTITHREADED).intValue();
        Hr.check("CoInitializeEx", hr);
    }

    public static void uninitThread() {
        Ole32.INSTANCE.CoUninitialize();
    }

    /** Opens loopback capture on the current default playback device and starts it. */
    public static LoopbackCapture openDefault() {
        LoopbackCapture c = new LoopbackCapture();
        try {
            c.open();
            return c;
        } catch (RuntimeException e) {
            c.close();
            throw e;
        }
    }

    private void open() {
        PointerByReference pp = new PointerByReference();
        Hr.check("Create device enumerator", Ole32.INSTANCE.CoCreateInstance(
                CLSID_MMDeviceEnumerator, null, CLSCTX_ALL, IID_IMMDeviceEnumerator, pp).intValue());
        enumerator = new ComObject(pp.getValue());

        pp = new PointerByReference();
        enumerator.check("Find default output device", ENUM_GetDefaultAudioEndpoint, eRender, eConsole, pp);
        device = new ComObject(pp.getValue());
        deviceName = readFriendlyName();

        captureAudioClient = activateAudioClient();

        pp = new PointerByReference();
        captureAudioClient.check("Read device format", AC_GetMixFormat, pp);
        mixFormat = pp.getValue();
        readFormat(mixFormat);

        captureAudioClient.check("Start loopback stream", AC_Initialize,
                AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK, ONE_SECOND_HNS, 0L, mixFormat, null);
        pp = new PointerByReference();
        captureAudioClient.check("Get capture service", AC_GetService, IID_IAudioCaptureClient, pp);
        captureClient = new ComObject(pp.getValue());

        // Loopback delivers no packets at all while nothing is playing, which would cut
        // the quiet parts out of the file. Playing silence on the same device keeps the
        // stream ticking, so quiet stretches are recorded as real silence.
        renderAudioClient = activateAudioClient();
        renderAudioClient.check("Start silence stream", AC_Initialize,
                AUDCLNT_SHAREMODE_SHARED, 0, ONE_SECOND_HNS, 0L, mixFormat, null);
        IntByReference frames = new IntByReference();
        renderAudioClient.check("Get silence buffer size", AC_GetBufferSize, frames);
        renderBufferFrames = frames.getValue();
        pp = new PointerByReference();
        renderAudioClient.check("Get render service", AC_GetService, IID_IAudioRenderClient, pp);
        renderClient = new ComObject(pp.getValue());
        feedSilence();

        renderAudioClient.check("Start silence", AC_Start);
        captureAudioClient.check("Start capture", AC_Start);
    }

    private ComObject activateAudioClient() {
        PointerByReference pp = new PointerByReference();
        device.check("Open audio client", DEV_Activate, IID_IAudioClient, CLSCTX_ALL, null, pp);
        return new ComObject(pp.getValue());
    }

    private void readFormat(Pointer wfx) {
        int tag = wfx.getShort(0) & 0xFFFF;
        channels = wfx.getShort(2) & 0xFFFF;
        sampleRate = wfx.getInt(4);
        blockAlign = wfx.getShort(12) & 0xFFFF;
        bitsPerSample = wfx.getShort(14) & 0xFFFF;
        if (tag == WAVE_FORMAT_EXTENSIBLE) {
            // WAVEFORMATEXTENSIBLE.SubFormat starts at byte 24; its first DWORD is the format tag.
            tag = wfx.getInt(24);
        }
        if (tag == WAVE_FORMAT_IEEE_FLOAT && bitsPerSample == 32) {
            isFloat = true;
        } else if (tag == WAVE_FORMAT_PCM && (bitsPerSample == 16 || bitsPerSample == 24 || bitsPerSample == 32)) {
            isFloat = false;
        } else {
            throw new WasapiException("Unsupported device format: tag " + tag + ", " + bitsPerSample + " bits", 0);
        }
    }

    private String readFriendlyName() {
        PointerByReference pp = new PointerByReference();
        if (device.call(DEV_OpenPropertyStore, 0 /* STGM_READ */, pp) < 0) {
            return deviceName;
        }
        ComObject store = new ComObject(pp.getValue());
        try {
            Memory key = new Memory(20); // PROPERTYKEY = GUID + DWORD pid
            // copy the struct's memory layout (little-endian Data1-3), not toByteArray()'s text order
            PKEY_Device_FriendlyName.write();
            key.write(0, PKEY_Device_FriendlyName.getPointer().getByteArray(0, 16), 0, 16);
            key.setInt(16, PKEY_Device_FriendlyName_PID);
            Memory value = new Memory(24); // PROPVARIANT (24 bytes on 64-bit)
            value.clear();
            if (store.call(PS_GetValue, key, value) < 0) {
                return deviceName;
            }
            if ((value.getShort(0) & 0xFFFF) == VT_LPWSTR) {
                Pointer str = value.getPointer(8);
                if (str != null) {
                    String name = str.getWideString(0);
                    Ole32.INSTANCE.CoTaskMemFree(str);
                    return name;
                }
            }
            return deviceName;
        } finally {
            store.release();
        }
    }

    /** Tops up the silence stream so it never runs dry. */
    private void feedSilence() {
        IntByReference padding = new IntByReference();
        renderAudioClient.check("Read silence padding", AC_GetCurrentPadding, padding);
        int free = renderBufferFrames - padding.getValue();
        if (free <= 0) {
            return;
        }
        PointerByReference data = new PointerByReference();
        renderClient.check("Get silence buffer", RC_GetBuffer, free, data);
        renderClient.check("Release silence buffer", RC_ReleaseBuffer, free, AUDCLNT_BUFFERFLAGS_SILENT);
    }

    /**
     * Moves everything captured so far into {@code sink}. Call it every 10-20 ms.
     *
     * @return frames delivered
     * @throws DeviceLostException if the default device went away
     */
    public int pump(Sink sink) {
        feedSilence();
        int total = 0;
        IntByReference packet = new IntByReference();
        PointerByReference data = new PointerByReference();
        IntByReference frames = new IntByReference();
        IntByReference flags = new IntByReference();
        while (true) {
            captureClient.check("Read packet size", CC_GetNextPacketSize, packet);
            if (packet.getValue() == 0) {
                break;
            }
            captureClient.check("Read captured audio", CC_GetBuffer, data, frames, flags, null, null);
            int n = frames.getValue();
            try {
                boolean silent = (flags.getValue() & AUDCLNT_BUFFERFLAGS_SILENT) != 0;
                float peak = convert(data.getValue(), n, silent);
                sink.onData(out, n * channels * 2, peak);
            } finally {
                captureClient.check("Release captured audio", CC_ReleaseBuffer, n);
            }
            total += n;
        }
        return total;
    }

    /** Converts {@code frames} frames from the device format into {@link #out} as 16-bit PCM. */
    private float convert(Pointer src, int frames, boolean silent) {
        int samples = frames * channels;
        int bytes = samples * 2;
        if (out.length < bytes) {
            out = new byte[Math.max(bytes, out.length * 2)];
        }
        if (silent || src == null) {
            java.util.Arrays.fill(out, 0, bytes, (byte) 0);
            return 0f;
        }
        int peak = 0;
        if (isFloat) {
            float[] f = src.getFloatArray(0, samples);
            for (int i = 0; i < samples; i++) {
                float v = f[i];
                if (v > 1f) v = 1f;
                else if (v < -1f) v = -1f;
                int s = Math.round(v * 32767f);
                peak = Math.max(peak, Math.abs(s));
                out[2 * i] = (byte) s;
                out[2 * i + 1] = (byte) (s >> 8);
            }
        } else {
            int bytesPerSample = bitsPerSample / 8;
            byte[] raw = src.getByteArray(0, frames * blockAlign);
            for (int i = 0; i < samples; i++) {
                // little-endian: the two most significant bytes are the last two of each sample
                int hi = i * bytesPerSample + bytesPerSample - 1;
                byte b1 = raw[hi];
                byte b0 = raw[hi - 1];
                int s = (b1 << 8) | (b0 & 0xFF);
                peak = Math.max(peak, Math.abs(s));
                out[2 * i] = b0;
                out[2 * i + 1] = b1;
            }
        }
        return Math.min(1f, peak / 32767f);
    }

    public int channels() {
        return channels;
    }

    public int sampleRate() {
        return sampleRate;
    }

    public String deviceName() {
        return deviceName;
    }

    /** A short description of the device's native format, for the status line. */
    public String formatDescription() {
        return sampleRate + " Hz, " + channels + " ch, " + (isFloat ? "32-bit float" : bitsPerSample + "-bit");
    }

    @Override
    public void close() {
        if (captureAudioClient != null) captureAudioClient.call(AC_Stop);
        if (renderAudioClient != null) renderAudioClient.call(AC_Stop);
        if (captureClient != null) captureClient.release();
        if (renderClient != null) renderClient.release();
        if (captureAudioClient != null) captureAudioClient.release();
        if (renderAudioClient != null) renderAudioClient.release();
        if (mixFormat != null) Ole32.INSTANCE.CoTaskMemFree(mixFormat);
        if (device != null) device.release();
        if (enumerator != null) enumerator.release();
        captureClient = renderClient = captureAudioClient = renderAudioClient = device = enumerator = null;
        mixFormat = null;
    }
}
