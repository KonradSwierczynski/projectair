package com.projectair.tv.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NowPlayingTest {
    private fun item(tag: String, value: ByteArray): ByteArray {
        val n = value.size
        return tag.toByteArray(Charsets.US_ASCII) +
            byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + value
    }

    private fun item(tag: String, value: String) = item(tag, value.toByteArray(Charsets.UTF_8))

    private fun mlit(vararg items: ByteArray) = item("mlit", items.fold(ByteArray(0)) { acc, b -> acc + b })

    @Test
    fun `title, artist and album are read from a listing item`() {
        val data = mlit(
            item("asal", "Kind of Blue"),
            item("asar", "Miles Davis"),
            item("minm", "So What"),
            item("asgn", "Jazz"),
        )
        assertEquals(TrackMetadata("So What", "Miles Davis", "Kind of Blue"), Dmap.parseTrack(data))
    }

    @Test
    fun `text is UTF-8`() {
        val data = mlit(item("minm", "Żółć"), item("asar", "Björk"))
        val track = Dmap.parseTrack(data)!!
        assertEquals("Żółć", track.title)
        assertEquals("Björk", track.artist)
        assertNull(track.album)
    }

    @Test
    fun `the length in the metadata is read`() {
        val data = mlit(item("minm", "A"), item("astm", byteArrayOf(0, 0x05, 0x46, 0x5C)))
        assertEquals(345_692L, Dmap.parseTrack(data)!!.durationMs)
    }

    @Test
    fun `items without a listing around them are accepted`() {
        assertEquals("A", Dmap.parseTrack(item("minm", "A") + item("asar", "B"))!!.title)
    }

    @Test
    fun `empty values count as not sent`() {
        assertNull(Dmap.parseTrack(mlit(item("minm", ""), item("asar", "B")))!!.title)
    }

    @Test
    fun `a length that runs past the end is rejected`() {
        val data = mlit(item("minm", "Title"))
        assertNull(Dmap.parseTrack(data.copyOf(data.size - 2)))
    }

    @Test
    fun `tags with digits are skipped, not fatal`() {
        val data = mlit(item("aeS2", byteArrayOf(1)), item("minm", "Title"))
        assertEquals("Title", Dmap.parseTrack(data)!!.title)
    }

    @Test
    fun `a length near the largest Int is rejected without overflowing`() {
        val huge = byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xF8.toByte())
        assertNull(Dmap.parseTrack("minm".toByteArray(Charsets.US_ASCII) + huge + ByteArray(8)))
        assertNull(Dmap.parseTrack("mlit".toByteArray(Charsets.US_ASCII) + huge + ByteArray(8)))
    }

    @Test
    fun `garbage is rejected`() {
        assertNull(Dmap.parseTrack(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)))
        assertNull(Dmap.parseTrack(ByteArray(3)))
    }

    @Test
    fun `progress is converted at 44100 per second`() {
        assertEquals(10_000L, Progress.positionMs(1_000_000, 1_441_000))
        assertEquals(180_000L, Progress.durationMs(1_000_000, 1_000_000 + 180 * 44100))
    }

    @Test
    fun `progress survives the 32-bit wrap`() {
        val start = 0xFFFF_0000L
        val current = (start + 44100 * 5) and 0xFFFF_FFFFL
        assertEquals(5_000L, Progress.positionMs(start, current))
        assertEquals(5_000L, Progress.durationMs(start, current))
    }

    @Test
    fun `a current position a little before the start is the start`() {
        assertEquals(0L, Progress.positionMs(1_000_000, 999_000))
    }

    @Test
    fun `no end means no known length`() {
        assertEquals(0L, Progress.durationMs(1_000_000, 1_000_000))
        assertEquals(0L, Progress.durationMs(1_000_000, 0))
    }

    @Test
    fun `the position moves while playing and stops at the end`() {
        val track = NowPlaying(positionMs = 1_000, positionAtMs = 10_000, durationMs = 5_000, playing = true)
        assertEquals(1_000L, track.positionAt(10_000))
        assertEquals(3_500L, track.positionAt(12_500))
        assertEquals(5_000L, track.positionAt(60_000))
    }

    @Test
    fun `the position stands still while paused`() {
        val track = NowPlaying(positionMs = 1_000, positionAtMs = 10_000, playing = false)
        assertEquals(1_000L, track.positionAt(20_000))
    }

    @Test
    fun `pausing keeps the position reached`() {
        val playing = NowPlaying(positionMs = 1_000, positionAtMs = 10_000, playing = true)
        val paused = playing.withPlaying(false, 13_000)
        assertEquals(4_000L, paused.positionAt(50_000))
        val resumed = paused.withPlaying(true, 50_000)
        assertEquals(5_000L, resumed.positionAt(51_000))
    }

    @Test
    fun `a state that does not change is the same object`() {
        val track = NowPlaying(playing = true)
        assertSame(track, track.withPlaying(true, 5))
    }
}
