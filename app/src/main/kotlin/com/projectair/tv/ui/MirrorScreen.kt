package com.projectair.tv.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.projectair.tv.R
import com.projectair.tv.data.PictureFit
import com.projectair.tv.service.ServerController
import com.projectair.tv.service.ServerState

/**
 * The mirrored picture, never distorted: with [PictureFit.FIT] as large as it
 * fits on the screen (a phone held upright gets black bars left and right),
 * with [PictureFit.FILL] as small as covers the whole screen, the edges that
 * stick out cut off.
 *
 * OK shows or hides a panel with the stream's details; while it shows, left
 * and right change the lip-sync shift. Back hides the panel, or asks whether
 * to stop mirroring.
 */
@Composable
fun MirrorScreen(
    controller: ServerController,
    state: ServerState,
    fit: PictureFit,
    lipSyncMs: Int,
    onAdjustLipSync: (deltaMs: Int) -> Unit,
) {
    val width = state.stream.width
    val height = state.stream.height
    val videoAspect = if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f
    var confirmStop by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }

    BackHandler {
        when {
            confirmStop -> confirmStop = false
            showStats -> showStats = false
            else -> confirmStop = true
        }
    }
    // The screen itself takes the remote's keys, except while the dialog's
    // buttons have focus; it gets the focus back when the dialog closes.
    LaunchedEffect(confirmStop) {
        if (!confirmStop) rootFocus.requestFocus()
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(Color.Black)
            .onKeyEvent { event ->
                if (confirmStop || event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when {
                    event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                        // holding OK must not make the panel flicker
                        if (event.nativeKeyEvent.repeatCount == 0) showStats = !showStats
                        true
                    }
                    showStats -> {
                        val delta = lipSyncDelta(event) ?: return@onKeyEvent false
                        onAdjustLipSync(delta)
                        true
                    }
                    else -> false
                }
            }
            .focusRequester(rootFocus)
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        val screenAspect = maxWidth / maxHeight
        // A wider picture than the screen is limited by the screen's width when
        // fitting, and by its height when filling.
        val widthLimited = (videoAspect > screenAspect) == (fit == PictureFit.FIT)
        val pictureWidth = if (widthLimited) maxWidth else maxHeight * videoAspect
        val pictureHeight = if (widthLimited) maxWidth / videoAspect else maxHeight
        AndroidView(
            factory = { context ->
                SurfaceView(context).apply {
                    keepScreenOn = true
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            controller.setVideoSurface(holder.surface)
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            controller.setVideoSurface(null)
                        }
                    })
                }
            },
            // larger than the screen when filling; the layout centres it
            modifier = Modifier.requiredSize(pictureWidth, pictureHeight),
        )

        if (showStats) {
            StatsPanel(
                state = state,
                lipSyncMs = lipSyncMs,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(32.dp),
            )
        }

        if (confirmStop) {
            StopDialog(
                deviceName = state.client?.name,
                onStop = {
                    confirmStop = false
                    controller.disconnectClient()
                },
                onKeep = { confirmStop = false },
            )
        }
    }
}

@Composable
private fun StatsPanel(state: ServerState, lipSyncMs: Int, modifier: Modifier = Modifier) {
    val stream = state.stream
    val locale = LocalConfiguration.current.locales[0]
    Column(
        modifier = modifier
            .background(Palette.Panel.copy(alpha = 0.88f), RoundedCornerShape(16.dp))
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.detail_stream),
            style = MaterialTheme.typography.titleLarge,
            color = Palette.Brand,
        )
        state.client?.let { client ->
            StatsRow(stringResource(R.string.stats_device), listOf(client.name, client.model).filter { it.isNotEmpty() }.joinToString(" · "))
        }
        StatsRow(
            stringResource(R.string.stats_video),
            listOfNotNull(
                stream.videoCodec ?: NONE,
                if (stream.width > 0) "${stream.width} × ${stream.height}" else null,
            ).joinToString(" · "),
        )
        state.config?.let { config ->
            StatsRow(
                stringResource(R.string.stats_requested),
                stringResource(R.string.stats_requested_value, config.width, config.height, config.maxFps),
            )
        }
        StatsRow(
            stringResource(R.string.picture_frame_rate),
            stringResource(R.string.stats_fps_value, stream.receivedFps, stream.shownFps),
        )
        StatsRow(
            stringResource(R.string.stats_bitrate),
            stringResource(R.string.stats_bitrate_value, "%.1f".format(locale, stream.bitrateKbps / 1000.0)),
        )
        StatsRow(
            stringResource(R.string.stats_dropped),
            stringResource(R.string.stats_dropped_value, stream.videoPacketsDropped, stream.audioFramesDropped),
        )
        StatsRow(stringResource(R.string.stats_sound), stream.audioCodec ?: NONE)
        StatsRow(stringResource(R.string.lip_sync), lipSyncLabel(lipSyncMs), highlight = lipSyncMs != 0)
        Text(
            text = stringResource(R.string.stats_hint),
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextMuted,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun StatsRow(label: String, value: String, highlight: Boolean = false) {
    Row {
        Text(
            text = label,
            modifier = Modifier.width(190.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.TextMuted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (highlight) Palette.Warn else Palette.Text,
        )
    }
}

private const val NONE = "–"

@Composable
private fun StopDialog(deviceName: String?, onStop: () -> Unit, onKeep: () -> Unit) {
    val stopFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { stopFocus.requestFocus() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .background(Palette.Panel, RoundedCornerShape(20.dp))
                .padding(horizontal = 40.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(text = stringResource(R.string.stop_title), style = MaterialTheme.typography.headlineMedium)
            Text(
                text = if (deviceName.isNullOrEmpty()) {
                    stringResource(R.string.stop_detail_unknown)
                } else {
                    stringResource(R.string.stop_detail, deviceName)
                },
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.TextMuted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = onStop, modifier = Modifier.focusRequester(stopFocus)) {
                    Text(stringResource(R.string.action_stop_mirroring))
                }
                Button(onClick = onKeep) { Text(stringResource(R.string.action_keep_watching)) }
            }
        }
    }
}
