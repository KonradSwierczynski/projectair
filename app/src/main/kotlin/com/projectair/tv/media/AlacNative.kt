package com.projectair.tv.media

/**
 * JNI entry points of Apple's ALAC decoder, compiled into `libprojectair.so`
 * (see `alac_jni.c` and `alac_wrapper.cpp`). Android has no ALAC decoder it
 * guarantees, and AirPlay sends music as ALAC.
 *
 * A handle is one decoder; it must only be used by one thread at a time.
 */
internal object AlacNative {
    init {
        System.loadLibrary("projectair")
    }

    /** Returns a handle, or 0 if [cookie] (an ALAC magic cookie) is not usable. */
    external fun nativeCreate(cookie: ByteArray): Long

    /** Bytes of 16-bit PCM one full frame decodes to. */
    external fun nativeFrameBytes(handle: Long): Int

    /**
     * Decodes the first [inputLength] bytes of [input], one ALAC frame, into
     * [output] as interleaved 16-bit little-endian samples. Returns the number
     * of bytes written, or a negative number if the frame is damaged.
     */
    external fun nativeDecode(handle: Long, input: ByteArray, inputLength: Int, output: ByteArray): Int

    external fun nativeDestroy(handle: Long)
}
