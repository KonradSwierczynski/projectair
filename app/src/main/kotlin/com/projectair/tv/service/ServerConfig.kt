package com.projectair.tv.service

/**
 * Everything the native server is started with. Senders read these values
 * when they connect, so a different config means a restart of the server.
 */
data class ServerConfig(
    val name: String,
    /** Picture size requested from senders, in landscape orientation. */
    val width: Int = DEFAULT_WIDTH,
    val height: Int = DEFAULT_HEIGHT,
    val maxFps: Int = DEFAULT_MAX_FPS,
    /**
     * Devices must enter a code shown on the projector the first time they
     * connect. Announced in the service records, hence part of the config.
     */
    val requirePin: Boolean = false,
) {
    companion object {
        const val DEFAULT_WIDTH = 1920
        const val DEFAULT_HEIGHT = 1080
        const val DEFAULT_MAX_FPS = 30

        /**
         * The size announced for a panel of [panelWidth]×[panelHeight]: its own,
         * turned to landscape and capped at 1080p, which is the most H.264
         * mirroring is meant for.
         */
        fun autoSize(panelWidth: Int, panelHeight: Int): Pair<Int, Int> {
            if (panelWidth <= 0 || panelHeight <= 0) return DEFAULT_WIDTH to DEFAULT_HEIGHT
            var width = maxOf(panelWidth, panelHeight)
            var height = minOf(panelWidth, panelHeight)
            if (width > DEFAULT_WIDTH || height > DEFAULT_HEIGHT) {
                width = DEFAULT_WIDTH
                height = DEFAULT_HEIGHT
            }
            return width to height
        }
    }
}
