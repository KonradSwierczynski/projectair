package com.projectair.tv.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class H264Test {
    private val startCode = byteArrayOf(0, 0, 0, 1)
    private val sps = byteArrayOf(0x67, 0x64, 0x00, 0x28, 0xAC.toByte())
    private val pps = byteArrayOf(0x68, 0xEE.toByte(), 0x3C)
    private val idr = byteArrayOf(0x65, 0x11, 0x22, 0x33, 0x44)
    private val slice = byteArrayOf(0x41, 0x55, 0x66)

    @Test
    fun `a keyframe packet yields its SPS and PPS`() {
        val packet = startCode + sps + startCode + pps + startCode + idr
        assertArrayEquals(startCode + sps + startCode + pps, H264.parameterSets(packet))
    }

    @Test
    fun `a packet with only parameter sets is returned whole`() {
        val packet = startCode + sps + startCode + pps
        assertArrayEquals(packet, H264.parameterSets(packet))
    }

    @Test
    fun `an ordinary frame has no parameter sets`() {
        assertNull(H264.parameterSets(startCode + slice))
    }

    @Test
    fun `a keyframe without parameter sets in front has none`() {
        assertNull(H264.parameterSets(startCode + idr))
    }

    @Test
    fun `data that does not begin with a start code has none`() {
        assertNull(H264.parameterSets(sps + startCode + pps))
        assertNull(H264.parameterSets(byteArrayOf()))
        assertNull(H264.parameterSets(byteArrayOf(0, 0, 0, 1)))
    }

    @Test
    fun `three byte start codes are recognised`() {
        val short = byteArrayOf(0, 0, 1)
        val packet = short + sps + short + pps + short + idr
        assertArrayEquals(short + sps + short + pps, H264.parameterSets(packet))
    }

    @Test
    fun `parameter sets split into SPS and PPS`() {
        val (first, second) = H264.splitParameterSets(startCode + sps + startCode + pps)
        assertArrayEquals(startCode + sps, first)
        assertArrayEquals(startCode + pps, second)
    }

    @Test
    fun `a lone SPS splits into itself and nothing`() {
        val (first, second) = H264.splitParameterSets(startCode + sps)
        assertArrayEquals(startCode + sps, first)
        assertNull(second)
    }
}
