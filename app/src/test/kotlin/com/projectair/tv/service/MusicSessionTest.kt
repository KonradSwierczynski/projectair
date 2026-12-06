package com.projectair.tv.service

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSessionTest {

    @Test
    fun `playing music reports its position on the clock it was fixed at`() {
        val playback = MusicPlayback.of(NowPlaying(positionMs = 61_000, positionAtMs = 5_000, playing = true))
        assertEquals(PlaybackState.STATE_PLAYING, playback.state)
        assertEquals(61_000L, playback.positionMs)
        assertEquals(5_000L, playback.updatedAtMs)
    }

    @Test
    fun `paused music is paused`() {
        assertEquals(PlaybackState.STATE_PAUSED, MusicPlayback.of(NowPlaying(playing = false)).state)
    }

    @Test
    fun `controls are offered only when the sender can be controlled`() {
        val all = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        assertEquals(all, MusicPlayback.of(NowPlaying(remote = RemoteControl.AVAILABLE)).actions)
        assertEquals(0L, MusicPlayback.of(NowPlaying(remote = RemoteControl.SEARCHING)).actions)
        assertEquals(0L, MusicPlayback.of(NowPlaying(remote = RemoteControl.UNAVAILABLE)).actions)
    }

    @Test
    fun `metadata changes only when the track's text does`() {
        val track = NowPlaying(title = "Song", artist = "Band", album = "Album", durationMs = 200_000, playing = true)
        assertEquals(MusicMetadata.of(track), MusicMetadata.of(track.copy(positionMs = 10_000, playing = false)))
        assertEquals(MusicMetadata("Other", "Band", "Album", 200_000), MusicMetadata.of(track.copy(title = "Other")))
    }

    @Test
    fun `covers are decoded unless empty or absurdly thin`() {
        assertTrue(sensibleCover(600, 600))
        assertTrue(sensibleCover(1200, 300))
        assertFalse(sensibleCover(500, 65_535))
        assertFalse(sensibleCover(0, 600))
    }
}
