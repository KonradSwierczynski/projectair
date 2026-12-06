package com.projectair.tv.ui

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.projectair.tv.R
import com.projectair.tv.discovery.RemoteCommand
import com.projectair.tv.service.CoverArt
import com.projectair.tv.service.RemoteControl
import com.projectair.tv.service.NowPlaying
import com.projectair.tv.service.ServerState
import com.projectair.tv.service.sensibleCover
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Shown instead of the home screen while a device streams audio only: cover
 * art, title, artist, album and how far the track has got.
 *
 * When the sender can be controlled, previous / play-pause / next buttons
 * take the first focus, so OK pauses and left / right then OK skip; media
 * keys work too, on remotes that have them. Settings stay one button away;
 * Back leaves the app like on the home screen, and the music plays on.
 */
@Composable
fun NowPlayingScreen(
    state: ServerState,
    onCommand: (RemoteCommand) -> Unit,
    onOpenSettings: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val track = state.nowPlaying ?: NowPlaying()
    val controllable = track.remote == RemoteControl.AVAILABLE
    val playFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }

    // Disabled buttons cannot hold the focus: move it whenever they change.
    LaunchedEffect(controllable) {
        if (controllable) playFocus.requestFocus() else settingsFocus.requestFocus()
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (!controllable || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val command = mediaKeyCommand(event.key) ?: return@onPreviewKeyEvent false
                if (event.nativeKeyEvent.repeatCount == 0) onCommand(command)
                true
            }
            // A TV screen is 960 x 540 dp whatever its resolution; the sizes
            // below are chosen for that.
            .padding(horizontal = 64.dp, vertical = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(track.coverArt, Modifier.size(COVER_SIZE))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.Center,
        ) {
            // If the column is ever too tall, the texts give way: the bar and
            // the buttons under them are measured first and keep their size.
            Column(modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    text = state.client?.name?.let { stringResource(R.string.now_playing_from, it) }
                        ?: stringResource(R.string.status_music),
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Brand,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = track.title ?: stringResource(R.string.now_playing_no_title),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                track.artist?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = it,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                track.album?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = it,
                        style = MaterialTheme.typography.titleLarge,
                        color = Palette.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            ProgressRow(track)
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = { onCommand(RemoteCommand.PREVIOUS) }, enabled = controllable) {
                    ButtonLabel(R.string.action_previous)
                }
                Button(
                    onClick = { onCommand(RemoteCommand.PLAY_PAUSE) },
                    enabled = controllable,
                    modifier = Modifier.focusRequester(playFocus),
                ) {
                    ButtonLabel(if (track.playing) R.string.action_pause else R.string.action_play)
                }
                Button(onClick = { onCommand(RemoteCommand.NEXT) }, enabled = controllable) {
                    ButtonLabel(R.string.action_next)
                }
            }
            if (!controllable) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(
                        if (track.remote == RemoteControl.SEARCHING) R.string.remote_searching else R.string.remote_unavailable,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = onOpenSettings, modifier = Modifier.focusRequester(settingsFocus)) {
                    ButtonLabel(R.string.action_settings)
                }
                Button(onClick = onDisconnect) {
                    ButtonLabel(R.string.action_disconnect)
                }
            }
        }
    }
}

/** A button's text, kept on one line: a label that wraps turns the button into a tower. */
@Composable
private fun ButtonLabel(@StringRes text: Int) {
    Text(text = stringResource(text), maxLines = 1, softWrap = false)
}

/** The cover art, or a plain tile with a note when the sender sent none. */
@Composable
private fun Cover(art: CoverArt?, modifier: Modifier = Modifier) {
    val tilePixels = with(LocalDensity.current) { COVER_SIZE.roundToPx() }
    // decoding a large JPEG takes a while; not on the main thread
    val image by produceState<ImageBitmap?>(initialValue = null, art, tilePixels) {
        value = art?.let { withContext(Dispatchers.Default) { decodeCover(it.bytes, tilePixels) } }
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Palette.Panel),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(text = "♪", fontSize = 160.sp, color = Palette.Idle)
        }
    }
}

/** A bar for how far the track has got, the time played and the length; just the time if the length is unknown. */
@Composable
private fun ProgressRow(track: NowPlaying) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(track.playing) {
        while (track.playing) {
            now = SystemClock.elapsedRealtime()
            delay(TICK_MS)
        }
    }
    val position = track.positionAt(maxOf(now, track.positionAtMs))
    val duration = track.durationMs

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (duration > 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Palette.Panel),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((position.toFloat() / duration).coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(Palette.Brand),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatDuration(position) + if (duration > 0) " / " + formatDuration(duration) else "",
                style = MaterialTheme.typography.titleMedium,
                color = Palette.TextMuted,
            )
            if (!track.playing) {
                Spacer(Modifier.width(24.dp))
                Text(
                    text = stringResource(R.string.now_playing_paused),
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Warn,
                )
            }
        }
    }
}

/** The command a media key on the remote stands for, if any. */
private fun mediaKeyCommand(key: Key): RemoteCommand? = when (key) {
    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> RemoteCommand.PLAY_PAUSE
    Key.MediaNext, Key.MediaFastForward -> RemoteCommand.NEXT
    Key.MediaPrevious, Key.MediaRewind -> RemoteCommand.PREVIOUS
    else -> null
}

/** m:ss, or h:mm:ss from an hour on. */
internal fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val hours = total / 3600
    val minutes = total / 60 % 60
    val seconds = total % 60
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}

/** Decodes the cover no larger than needed for a tile of [tilePixels]; null if it is not an image. */
private fun decodeCover(bytes: ByteArray, tilePixels: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (!sensibleCover(bounds.outWidth, bounds.outHeight)) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= tilePixels) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}

private val COVER_SIZE = 320.dp

private const val TICK_MS = 500L
