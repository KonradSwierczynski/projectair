package com.projectair.tv.media

/** AirPlay's audio formats and the decoder settings each needs; pure data, unit-tested. */
object AirPlayAudio {
    /** Compression types (`ct`) as UxPlay reports them. */
    const val CT_PCM = 1
    const val CT_ALAC = 2
    const val CT_AAC_LC = 4
    const val CT_AAC_ELD = 8

    const val SAMPLE_RATE = 44100
    const val CHANNELS = 2

    /**
     * Whether a stream of type [ct] is music (audio-only streaming) rather
     * than the sound of screen mirroring. UxPlay's renderer notes that
     * mirroring sound has always been AAC-ELD and audio-only streaming ALAC;
     * AAC-ELD keeps the low-latency handling it has always had, whatever the
     * sender's other flags say, so mirroring sound cannot change by mistake.
     */
    fun isMusic(ct: Int): Boolean = ct != CT_AAC_ELD

    fun isSupported(ct: Int): Boolean = ct == CT_PCM || ct == CT_ALAC || ct == CT_AAC_LC || ct == CT_AAC_ELD

    fun codecName(ct: Int): String = when (ct) {
        CT_PCM -> "PCM"
        CT_ALAC -> "ALAC"
        CT_AAC_LC -> "AAC-LC"
        CT_AAC_ELD -> "AAC-ELD"
        else -> "type $ct"
    }

    /** Samples per channel in one frame when the sender does not say (UxPlay's renderer assumes these). */
    fun defaultSamplesPerFrame(ct: Int): Int = when (ct) {
        CT_AAC_LC -> 1024
        CT_AAC_ELD -> 480
        else -> 352
    }

    /** AudioSpecificConfig for AAC-LC, 44.1 kHz, stereo (UxPlay's `aac_lc_caps`). */
    val AAC_LC_CONFIG = byteArrayOf(0x12, 0x10)

    /** AudioSpecificConfig for AAC-ELD, 44.1 kHz, stereo, 480 samples per frame (UxPlay's `aac_eld_caps`). */
    val AAC_ELD_CONFIG = byteArrayOf(0xF8.toByte(), 0xE8.toByte(), 0x50, 0x00)

    /**
     * The ALAC magic cookie AirPlay implies: an 'alac' atom around an
     * ALACSpecificConfig for 16-bit stereo at 44.1 kHz. It is the one in
     * UxPlay's `alac_caps`, except that the frame length follows what the
     * sender announced ([samplesPerFrame], 352 in practice).
     */
    fun alacCookie(samplesPerFrame: Int): ByteArray {
        val frameLength = if (samplesPerFrame in MIN_ALAC_FRAME..MAX_ALAC_FRAME) samplesPerFrame else 352
        val bytes = ByteArray(36)
        var i = 0
        fun int(v: Int) {
            bytes[i++] = (v ushr 24).toByte(); bytes[i++] = (v ushr 16).toByte()
            bytes[i++] = (v ushr 8).toByte(); bytes[i++] = v.toByte()
        }
        fun byte(v: Int) {
            bytes[i++] = v.toByte()
        }
        int(36) // atom size
        int(0x616c6163) // 'alac'
        int(0) // version and flags
        int(frameLength)
        byte(0) // compatible version
        byte(16) // bit depth
        byte(40) // pb
        byte(10) // mb
        byte(14) // kb
        byte(CHANNELS)
        byte(0x00); byte(0xFF) // max run 255
        int(0) // max frame bytes: unknown
        int(0) // average bit rate: unknown
        int(SAMPLE_RATE)
        return bytes
    }

    /**
     * The raw AAC payload of [frame]: an ADTS header in front (UxPlay notes
     * that AAC-LC frames might carry one, though none has been seen) is cut
     * off, because the decoder is configured for raw frames.
     */
    fun stripAdts(frame: ByteArray): ByteArray {
        if (frame.size < 7) return frame
        val sync = (frame[0].toInt() and 0xFF) == 0xFF && (frame[1].toInt() and 0xF0) == 0xF0
        if (!sync) return frame
        val protectionAbsent = (frame[1].toInt() and 0x01) == 1
        val header = if (protectionAbsent) 7 else 9
        return if (frame.size > header) frame.copyOfRange(header, frame.size) else frame
    }

    /** The native decoder refuses shorter frames (see `alac_wrapper.cpp`). */
    private const val MIN_ALAC_FRAME = 32
    private const val MAX_ALAC_FRAME = 4096
}
