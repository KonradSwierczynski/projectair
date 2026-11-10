package com.projectair.tv.data

/** The picture size requested from senders. */
enum class VideoResolution(
    /** Size in landscape orientation; 0 for [AUTO], which follows the panel. */
    val width: Int,
    val height: Int,
) {
    /** The panel's own size, capped at 1080p: what v1 announced. */
    AUTO(0, 0),
    P1080(1920, 1080),
    P720(1280, 720),
    ;

    companion object {
        val DEFAULT = AUTO

        /** The stored [name], or the default for a missing or unknown value. */
        fun parse(name: String?): VideoResolution = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** Frame rates a sender may be asked for. */
object FrameRate {
    const val DEFAULT = 30
    val supported = listOf(30, 60)

    /** The stored value if it is a supported rate, otherwise the default. */
    fun parse(value: Int?): Int = value?.takeIf { it in supported } ?: DEFAULT
}

/**
 * Lip-sync: one signed shift in milliseconds. Positive holds the picture back
 * (for sound that arrives late, e.g. through a Bluetooth speaker), negative
 * holds the sound back.
 */
object LipSync {
    const val DEFAULT = 0
    const val STEP_MS = 25
    const val MAX_MS = 1000

    fun clamp(ms: Int): Int = ms.coerceIn(-MAX_MS, MAX_MS)

    /** How long the picture waits for a shift of [ms]. */
    fun videoDelayMs(ms: Int): Int = clamp(ms).coerceAtLeast(0)

    /** How long the sound waits for a shift of [ms]. */
    fun audioDelayMs(ms: Int): Int = (-clamp(ms)).coerceAtLeast(0)
}

/** How the mirrored picture is laid out when its shape differs from the screen's. */
enum class PictureFit {
    /** The whole picture, with black bars where the shapes differ. */
    FIT,

    /** The screen is filled; whatever sticks out at the edges is cut off. */
    FILL,
    ;

    companion object {
        val DEFAULT = FIT

        fun parse(name: String?): PictureFit = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
