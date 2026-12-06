package com.projectair.tv.service

/**
 * What a device that streams audio only is playing. Everything but the
 * position may be unknown: senders send metadata, cover art and progress
 * separately, some not at all.
 */
data class NowPlaying(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val coverArt: CoverArt? = null,
    /** Position in the track at [positionAtMs], in ms. */
    val positionMs: Long = 0,
    /** When [positionMs] was true, on the [android.os.SystemClock.elapsedRealtime] clock. */
    val positionAtMs: Long = 0,
    /** Length of the track in ms; 0 when unknown (a radio stream, or nothing sent yet). */
    val durationMs: Long = 0,
    /** Whether sound is arriving; false after the sender paused. */
    val playing: Boolean = false,
    /** Whether the projector's remote can control the sender; see [RemoteControl]. */
    val remote: RemoteControl = RemoteControl.UNAVAILABLE,
) {
    /** The position at [nowMs] (same clock as [positionAtMs]): it moves on while playing, never past the end. */
    fun positionAt(nowMs: Long): Long {
        val moved = if (playing) (nowMs - positionAtMs).coerceAtLeast(0) else 0
        val position = positionMs + moved
        return if (durationMs > 0) position.coerceAtMost(durationMs) else position
    }

    /** The same track, paused or resumed at [nowMs]: the position stops or starts moving from where it is. */
    fun withPlaying(playing: Boolean, nowMs: Long): NowPlaying =
        if (playing == this.playing) this else copy(positionMs = positionAt(nowMs), positionAtMs = nowMs, playing = playing)
}

/** Whether play/pause, next and previous can reach the sender. */
enum class RemoteControl {
    /** The sender gave no remote-control ID, or it cannot be found on the network. */
    UNAVAILABLE,

    /** Looking for the sender's remote-control service on the network. */
    SEARCHING,

    /** Found: commands can be sent. */
    AVAILABLE,
}

/**
 * The cover image file the sender sent (JPEG or PNG). Compared by identity:
 * a new picture is a new object, and the bytes are never compared.
 */
class CoverArt(val bytes: ByteArray)

/** Title, artist and album from DMAP metadata; null where it was not sent. */
data class TrackMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    /** Length of the track in ms as the metadata says (`astm`); 0 if not sent. */
    val durationMs: Long = 0,
)

/**
 * Parses the DMAP metadata AirPlay sends for a track: a `mlit` (listing
 * item) container of tagged items, each a 4-character tag, a 4-byte big-endian
 * length and the value. Only what the Now Playing screen shows is read.
 */
object Dmap {
    fun parseTrack(data: ByteArray): TrackMetadata? {
        if (data.size < HEADER) return null
        var start = 0
        var end = data.size
        // UxPlay's uxplay.cpp expects one mlit around the items; accept bare items too
        if (tag(data, 0) == "mlit") {
            val length = length(data, 0)
            if (length < 0 || length > data.size - HEADER) return null
            start = HEADER
            end = HEADER + length
        }
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var durationMs = 0L
        var offset = start
        var found = false
        while (offset + HEADER <= end) {
            val tag = tag(data, offset) ?: return null
            val length = length(data, offset)
            val valueStart = offset + HEADER
            if (length < 0 || length > end - valueStart) return null
            when (tag) {
                "minm" -> title = text(data, valueStart, length)
                "asar" -> artist = text(data, valueStart, length)
                "asal" -> album = text(data, valueStart, length)
                "astm" -> if (length == 4) durationMs = number(data, valueStart)
            }
            found = true
            offset = valueStart + length
        }
        if (!found) return null
        return TrackMetadata(title, artist, album, durationMs)
    }

    private const val HEADER = 8

    /** The 4-character tag at [offset] (printable ASCII, such as `minm` or `aeS2`), or null if it is not one. */
    private fun tag(data: ByteArray, offset: Int): String? {
        val chars = CharArray(4) { (data[offset + it].toInt() and 0xFF).toChar() }
        if (!chars.all { it in ' '..'~' }) return null
        return String(chars)
    }

    /** The big-endian length after the tag at [offset]; negative if it does not fit an Int. */
    private fun length(data: ByteArray, offset: Int): Int = number(data, offset + 4).let { if (it > Int.MAX_VALUE) -1 else it.toInt() }

    private fun number(data: ByteArray, offset: Int): Long =
        (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (data[offset + i].toLong() and 0xFF) }

    private fun text(data: ByteArray, offset: Int, length: Int): String? =
        String(data, offset, length, Charsets.UTF_8).trim().ifEmpty { null }
}

/**
 * Track progress from the RTP timestamps AirPlay sends (`progress:
 * start/current/end`, 44100 per second). The timestamps are 32-bit and wrap
 * around, and current may lie a little before start while a track begins.
 */
object Progress {
    private const val RATE = 44100L

    /** Position in ms: never negative. */
    fun positionMs(start: Long, current: Long): Long {
        val elapsed = (current - start).toInt() // signed 32-bit difference
        return elapsed.coerceAtLeast(0) * 1000L / RATE
    }

    /** Length in ms; 0 if the sender gave none (end not after start). */
    fun durationMs(start: Long, end: Long): Long {
        val length = (end - start).toInt()
        return if (length > 0) length * 1000L / RATE else 0
    }
}
