package com.projectair.tv.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import com.projectair.tv.R
import com.projectair.tv.diagnostics.EventLog
import com.projectair.tv.discovery.RemoteCommand
import com.projectair.tv.ui.MainActivity

/**
 * The system's media session while a device streams music: Android TV shows
 * it as a Now Playing card (title, artist, cover, progress) that leads back
 * to the app, and media keys and the system's controls reach the sender
 * through [sendRemote], as the Now Playing screen's buttons do.
 *
 * It also holds audio focus while music plays, so other apps' sound stops
 * instead of mixing with it; when another app takes focus, the sender is
 * asked to pause.
 *
 * Exists only while [Phase.MUSIC] lasts; [update] with null releases it.
 * Called on the main thread.
 */
class MusicSession(
    private val context: Context,
    private val sendRemote: (RemoteCommand) -> Unit,
) {
    private var session: MediaSession? = null
    private var shownCover: CoverArt? = null
    private var shownMetadata: MusicMetadata? = null
    private var shown: NowPlaying? = null
    private var focus: AudioFocusRequest? = null
    private val audioManager = context.getSystemService(AudioManager::class.java)

    /** Shows [playing], or ends the session when nothing is playing. */
    fun update(playing: NowPlaying?) {
        if (playing == null) {
            release()
            return
        }
        val session = session ?: create().also { session = it }
        shown = playing
        val metadata = MusicMetadata.of(playing)
        if (metadata != shownMetadata || playing.coverArt !== shownCover) {
            session.setMetadata(buildMetadata(metadata, playing.coverArt))
            shownMetadata = metadata
            shownCover = playing.coverArt
        }
        val state = MusicPlayback.of(playing)
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(state.actions)
                .setState(state.state, state.positionMs, if (playing.playing) 1f else 0f, state.updatedAtMs)
                .build(),
        )
    }

    fun release() {
        val session = session ?: return
        this.session = null
        shownCover = null
        shownMetadata = null
        shown = null
        focus?.let { audioManager.abandonAudioFocusRequest(it) }
        focus = null
        session.isActive = false
        session.release()
        EventLog.i("media session ended")
    }

    private fun create(): MediaSession = MediaSession(context, "ProjectAIR").apply {
        setSessionActivity(
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() = sendRemote(RemoteCommand.PLAY_PAUSE)
            override fun onPause() = sendRemote(RemoteCommand.PAUSE)
            override fun onSkipToNext() = sendRemote(RemoteCommand.NEXT)
            override fun onSkipToPrevious() = sendRemote(RemoteCommand.PREVIOUS)
        })
        isActive = true
        EventLog.i("media session started")
        requestFocus()
    }

    private fun requestFocus() {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener(::onFocusChange, Handler(Looper.getMainLooper()))
            .build()
        focus = request
        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            EventLog.w("audio focus was not granted")
        }
    }

    /** Another app's sound takes over: pause the sender rather than play over it. */
    private fun onFocusChange(change: Int) {
        if (change != AudioManager.AUDIOFOCUS_LOSS && change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) return
        val playing = shown ?: return
        if (playing.playing && playing.remote == RemoteControl.AVAILABLE) {
            EventLog.i("another app took the sound, pausing the sender")
            sendRemote(RemoteCommand.PAUSE)
        }
    }

    private fun buildMetadata(metadata: MusicMetadata, cover: CoverArt?): MediaMetadata =
        MediaMetadata.Builder().apply {
            putString(MediaMetadata.METADATA_KEY_TITLE, metadata.title ?: context.getString(R.string.now_playing_no_title))
            metadata.artist?.let { putString(MediaMetadata.METADATA_KEY_ARTIST, it) }
            metadata.album?.let { putString(MediaMetadata.METADATA_KEY_ALBUM, it) }
            if (metadata.durationMs > 0) putLong(MediaMetadata.METADATA_KEY_DURATION, metadata.durationMs)
            cover?.let { decodeCover(it.bytes) }?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        }.build()

    /** The cover scaled down to about [COVER_PIXELS]: the session's metadata is passed between processes. */
    private fun decodeCover(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        if (!sensibleCover(bounds.outWidth, bounds.outHeight)) return null
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= COVER_PIXELS) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private companion object {
        const val COVER_PIXELS = 320
    }
}

/** The text of a track as the session shows it; compared to avoid sending the same metadata again. */
data class MusicMetadata(val title: String?, val artist: String?, val album: String?, val durationMs: Long) {
    companion object {
        fun of(playing: NowPlaying) = MusicMetadata(playing.title, playing.artist, playing.album, playing.durationMs)
    }
}

/** The session's playback state for what is playing. */
data class MusicPlayback(val state: Int, val actions: Long, val positionMs: Long, val updatedAtMs: Long) {
    companion object {
        /**
         * Playing or paused, with the position where [NowPlaying] last fixed it
         * (both on the elapsedRealtime clock the session uses). Play, pause and
         * skip are offered only when the sender can be controlled.
         */
        fun of(playing: NowPlaying): MusicPlayback {
            val controls = if (playing.remote == RemoteControl.AVAILABLE) {
                PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
            } else {
                0L
            }
            return MusicPlayback(
                state = if (playing.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                actions = controls,
                positionMs = playing.positionMs,
                updatedAtMs = playing.positionAtMs,
            )
        }
    }
}

/**
 * Whether a cover of this size is worth decoding: not empty, not absurdly
 * thin. Sampling then goes by the longer side, so the bitmap stays small.
 */
fun sensibleCover(width: Int, height: Int): Boolean =
    width > 0 && height > 0 && maxOf(width, height) / minOf(width, height) <= MAX_COVER_ASPECT

private const val MAX_COVER_ASPECT = 4
