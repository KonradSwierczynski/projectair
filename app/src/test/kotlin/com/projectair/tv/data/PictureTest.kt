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

    @Test
    fun `no lip-sync shift delays nothing`() {
        assertEquals(0, LipSync.videoDelayMs(0))
        assertEquals(0, LipSync.audioDelayMs(0))
    }

    @Test
    fun `a positive shift delays the picture, a negative one the sound`() {
        assertEquals(150, LipSync.videoDelayMs(150))
        assertEquals(0, LipSync.audioDelayMs(150))
        assertEquals(0, LipSync.videoDelayMs(-75))
        assertEquals(75, LipSync.audioDelayMs(-75))
    }

    @Test
    fun `the shift is limited`() {
        assertEquals(LipSync.MAX_MS, LipSync.clamp(5000))
        assertEquals(-LipSync.MAX_MS, LipSync.clamp(-5000))
        assertEquals(LipSync.MAX_MS, LipSync.videoDelayMs(5000))
    }
}
