package com.projectair.tv.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayAudioTest {
    private fun hex(text: String): ByteArray =
        text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `the ALAC cookie is the one UxPlay's renderer uses`() {
        // codec_data of alac_caps in UxPlay's renderers/audio_renderer.c
        val uxplay = hex("00000024" + "616c6163" + "00000000" + "00000160" + "0010280a" + "0e0200ff" + "00000000" + "00000000" + "0000ac44")
        assertArrayEquals(uxplay, AirPlayAudio.alacCookie(352))
    }

    @Test
    fun `the ALAC cookie follows the announced frame length`() {
        val cookie = AirPlayAudio.alacCookie(4096)
        assertArrayEquals(hex("00001000"), cookie.copyOfRange(12, 16))
    }

    @Test
    fun `a missing or absurd frame length falls back to 352`() {
        assertArrayEquals(AirPlayAudio.alacCookie(352), AirPlayAudio.alacCookie(0))
        assertArrayEquals(AirPlayAudio.alacCookie(352), AirPlayAudio.alacCookie(31))
        assertArrayEquals(AirPlayAudio.alacCookie(352), AirPlayAudio.alacCookie(100_000))
    }

    @Test
    fun `only AAC-ELD is mirroring sound`() {
        assertFalse(AirPlayAudio.isMusic(AirPlayAudio.CT_AAC_ELD))
        assertTrue(AirPlayAudio.isMusic(AirPlayAudio.CT_ALAC))
        assertTrue(AirPlayAudio.isMusic(AirPlayAudio.CT_AAC_LC))
        assertTrue(AirPlayAudio.isMusic(AirPlayAudio.CT_PCM))
    }

    @Test
    fun `unknown compression types are not supported`() {
        assertFalse(AirPlayAudio.isSupported(0))
        assertFalse(AirPlayAudio.isSupported(3))
        assertTrue(AirPlayAudio.isSupported(2))
    }

    @Test
    fun `an ADTS header is cut off`() {
        val payload = byteArrayOf(0x21, 0x10, 0x05)
        // sync word, MPEG-4, layer 0, protection absent
        val header = hex("FFF15080" + "02DFFC")
        assertArrayEquals(payload, AirPlayAudio.stripAdts(header + payload))
    }

    @Test
    fun `an ADTS header with a checksum is cut off too`() {
        val payload = byteArrayOf(0x21, 0x10, 0x05)
        val header = hex("FFF05080" + "02DFFC" + "ABCD")
        assertArrayEquals(payload, AirPlayAudio.stripAdts(header + payload))
    }

    @Test
    fun `a raw AAC frame is left alone`() {
        val raw = hex("21100500112233")
        assertSame(raw, AirPlayAudio.stripAdts(raw))
    }

    @Test
    fun `default frame lengths match UxPlay`() {
        assertEquals(352, AirPlayAudio.defaultSamplesPerFrame(AirPlayAudio.CT_ALAC))
        assertEquals(1024, AirPlayAudio.defaultSamplesPerFrame(AirPlayAudio.CT_AAC_LC))
        assertEquals(480, AirPlayAudio.defaultSamplesPerFrame(AirPlayAudio.CT_AAC_ELD))
    }
}
