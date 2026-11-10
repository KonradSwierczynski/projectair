package com.projectair.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PictureTest {

    @Test
    fun `missing settings mean v1 behaviour`() {
        assertEquals(VideoResolution.AUTO, VideoResolution.parse(null))
        assertEquals(30, FrameRate.parse(null))
        assertEquals(PictureFit.FIT, PictureFit.parse(null))
    }

    @Test
    fun `stored values are read back`() {
        assertEquals(VideoResolution.P720, VideoResolution.parse("P720"))
        assertEquals(60, FrameRate.parse(60))
        assertEquals(PictureFit.FILL, PictureFit.parse("FILL"))
    }

    @Test
    fun `unknown values fall back to the defaults`() {
        assertEquals(VideoResolution.AUTO, VideoResolution.parse("P4320"))
        assertEquals(30, FrameRate.parse(25))
        assertEquals(PictureFit.FIT, PictureFit.parse("stretch"))
    }

    @Test
    fun `fixed resolutions are landscape sizes`() {
        assertEquals(1920 to 1080, VideoResolution.P1080.width to VideoResolution.P1080.height)
        assertEquals(1280 to 720, VideoResolution.P720.width to VideoResolution.P720.height)
    }
}
