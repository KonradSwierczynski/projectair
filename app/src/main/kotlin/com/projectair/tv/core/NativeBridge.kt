package com.projectair.tv.core

/**
 * JNI entry points of `libprojectair.so` (see `native_bridge.c`).
 *
 * A handle identifies one native server. All calls for a handle must come
 * from the same thread, and never from inside an [AirPlayEvents] callback.
 */
object NativeBridge {
    /** Version of the UxPlay sources in third_party/UxPlay. */
    const val UXPLAY_VERSION = "1.73.7"

    const val SERVICE_RAOP = 0
    const val SERVICE_AIRPLAY = 1

    init {
        System.loadLibrary("projectair")
    }

    /**
     * Returns a handle, or 0 on failure. [hwAddr] must be 6 bytes. With
     * [requirePin] new devices must pair by entering a PIN (see
     * [AirPlayEvents.onDisplayPin]); [AirPlayEvents.onCheckRegister] lets
     * devices that paired before skip it.
     */
    external fun nativeCreate(
        events: AirPlayEvents,
        hwAddr: ByteArray,
        name: String,
        keyFile: String,
        nohold: Boolean,
        debugLog: Boolean,
        requirePin: Boolean,
    ): Long

    external fun nativeSetDisplay(handle: Long, width: Int, height: Int, refreshRate: Int, maxFps: Int)

    external fun nativeSetFeature(handle: Long, bit: Int, enabled: Boolean)

    external fun nativeSetInitialVolume(handle: Long, volumeDb: Float)

    /**
     * Starts listening on [port], or on a free port chosen by the system when
     * it is 0. Returns the bound TCP port, or -1 on failure.
     */
    external fun nativeStart(handle: Long, port: Int): Int

    /** Drops all client connections and reopens the listener. Returns the port, or -1. */
    external fun nativeResetConnections(handle: Long): Int

    /** Withdraws the PIN on screen, so the sender cannot use it any more. */
    external fun nativeCancelPin(handle: Long)

    external fun nativeStop(handle: Long)

    external fun nativeDestroy(handle: Long)

    /** Flat `[key0, value0, key1, value1, ...]` array; valid after [nativeStart]. */
    external fun nativeGetTxtRecord(handle: Long, service: Int): Array<String>?

    external fun nativeGetRaopServiceName(handle: Long): String?

    fun txtRecord(handle: Long, service: Int): Map<String, String> {
        val flat = nativeGetTxtRecord(handle, service) ?: return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (i in 0 until flat.size / 2) {
            result[flat[i * 2]] = flat[i * 2 + 1]
        }
        return result
    }
}
