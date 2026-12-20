package com.systemrecorder.wasapi;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.COM.Unknown;

/**
 * A raw COM interface pointer. Methods are called by their slot number in the
 * interface's vtable (IUnknown takes slots 0-2), as listed in the Windows SDK headers.
 */
class ComObject extends Unknown {

    ComObject(Pointer p) {
        super(p);
    }

    /** Calls vtable slot {@code slot} and returns the raw HRESULT. */
    int call(int slot, Object... args) {
        Object[] all = new Object[args.length + 1];
        all[0] = getPointer();
        System.arraycopy(args, 0, all, 1, args.length);
        return _invokeNativeInt(slot, all);
    }

    /** Calls vtable slot {@code slot} and throws if the HRESULT is a failure. */
    int check(String what, int slot, Object... args) {
        return Hr.check(what, call(slot, args));
    }

    void release() {
        try {
            Release();
        } catch (RuntimeException ignored) {
            // the object is going away either way
        }
    }
}
