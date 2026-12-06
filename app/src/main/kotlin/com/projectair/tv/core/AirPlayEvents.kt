package com.projectair.tv.core

/**
 * Events raised by the native AirPlay server.
 *
 * Every method is called from one of UxPlay's own threads, never the main
 * thread. Implementations must return quickly and must not call back into
 * [NativeBridge] from inside a callback.
 *
 * The method names and signatures are looked up by name from
 * `raop_callbacks.c`; keep the two in sync.
 */
interface AirPlayEvents {
    /** A TCP connection from a client was opened. One session uses several. */
    fun onConnectionInit()

    fun onConnectionDestroy()

    /** The client was lost. [reason] 1 = network timeout, 2 = unsupported stream. */
    fun onConnectionReset(reason: Int)

    /** Heartbeat from the connected client, roughly every two seconds. */
    fun onConnectionFeedback()

    /**
     * A client asks to start a session. Return false to refuse it.
     * [publicKey] (base64) is the key it proved when it connected, null
     * when no PIN is required.
     */
    fun onClientRequest(deviceId: String, model: String, name: String, publicKey: String?): Boolean

    /** The client must enter this PIN (only when PIN pairing is enabled). */
    fun onDisplayPin(pin: String)

    /**
     * A client that has just paired with the PIN was admitted. [publicKey]
     * (base64) is what [onCheckRegister] is asked about on its later visits.
     */
    fun onRegisterClient(deviceId: String, publicKey: String, name: String)

    /**
     * PIN mode only: whether a client with [publicKey] paired before. Return
     * false to make it pair (a new PIN is shown).
     */
    fun onCheckRegister(publicKey: String): Boolean

    fun onMirrorRunning(running: Boolean)

    /** The client announces its video codec. Return false if it cannot be decoded. */
    fun onVideoCodec(h265: Boolean): Boolean

    fun onVideoSize(sourceWidth: Float, sourceHeight: Float, width: Float, height: Float)

    /** One or more decrypted NAL units in Annex-B format. */
    fun onVideoData(data: ByteArray, ntpTimeNs: Long, h265: Boolean)

    fun onVideoReset(type: Int)

    fun onVideoPause()

    fun onVideoResume()

    fun onVideoFlush()

    /** [ct] is the compression type: 2 = ALAC, 4 = AAC-LC, 8 = AAC-ELD. */
    fun onAudioFormat(ct: Int, samplesPerFrame: Int, usingScreen: Boolean, isMedia: Boolean)

    /** One decrypted, still compressed audio frame. */
    fun onAudioData(data: ByteArray, ct: Int, ntpTimeNs: Long, sequence: Int)

    fun onAudioFlush()

    /** Volume set on the client in dB: 0 = full, -30 = minimum, -144 = mute. */
    fun onAudioVolume(db: Float)

    fun onAudioStop()

    /** Track metadata in DMAP format (audio-only streaming). */
    fun onMetadata(data: ByteArray)

    /** Cover art image file contents (audio-only streaming). */
    fun onCoverArt(data: ByteArray)

    /** Track progress as RTP timestamps (44100 per second). */
    fun onProgress(start: Long, current: Long, end: Long)

    fun onRemoteControlId(dacpId: String, activeRemote: String)

    /**
     * A line of UxPlay's own log. [level] is syslog-style: 3 = error,
     * 4 = warning, 6 = info, 7 = debug. [message] is UTF-8 text.
     *
     * Unlike the other events this can also arrive on the thread that is
     * inside a [NativeBridge] call (creating or destroying a server, for
     * example), so it must not wait for that thread.
     */
    fun onLog(level: Int, message: ByteArray)
}
