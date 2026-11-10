package com.projectair.tv.service

import org.junit.Assert.assertEquals
import org.junit.Test

class RateMeterTest {
    private val meter = RateMeter()

    @Test
    fun `the first reading has no rate`() {
        assertEquals(0.0, meter.update(500, 10_000), 0.0)
    }

    @Test
    fun `the rate is the change per second`() {
        meter.update(0, 0)
        assertEquals(30.0, meter.update(30, 1000), 1e-9)
        assertEquals(60.0, meter.update(60, 1500), 1e-9)
    }

    @Test
    fun `a late reading is averaged over the longer time`() {
        meter.update(100, 0)
        assertEquals(25.0, meter.update(150, 2000), 1e-9)
    }

    @Test
    fun `a restarted total counts from zero`() {
        meter.update(900, 0)
        assertEquals(10.0, meter.update(10, 1000), 1e-9)
    }

    @Test
    fun `no time passed gives no rate`() {
        meter.update(0, 1000)
        assertEquals(0.0, meter.update(10, 1000), 0.0)
    }

    @Test
    fun `reset starts over`() {
        meter.update(0, 0)
        meter.update(30, 1000)
        meter.reset()
        assertEquals(0.0, meter.update(40, 2000), 0.0)
        assertEquals(20.0, meter.update(60, 3000), 1e-9)
    }

    @Test
    fun `bytes turn into a bitrate`() {
        meter.update(0, 0)
        // 500 000 bytes in one second = 4 Mbit/s
        assertEquals(4_000_000.0, meter.update(500_000, 1000) * 8, 1e-6)
    }
}
