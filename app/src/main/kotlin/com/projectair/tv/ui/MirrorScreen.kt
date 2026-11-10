package com.projectair.tv.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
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
 * stick out cut off. Back asks whether to stop mirroring.
 */
@Composable
fun MirrorScreen(controller: ServerController, state: ServerState, fit: PictureFit) {
    val width = state.stream.width
    val height = state.stream.height
    val videoAspect = if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f
    var confirmStop by remember { mutableStateOf(false) }

    BackHandler { confirmStop = !confirmStop }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(Color.Black),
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
