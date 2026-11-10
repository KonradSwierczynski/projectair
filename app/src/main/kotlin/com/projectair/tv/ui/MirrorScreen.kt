package com.projectair.tv.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import com.projectair.tv.service.ServerController
import com.projectair.tv.service.ServerState

/**
 * The mirrored picture, as large as it fits on the screen without distortion
 * (a phone held upright gets black bars left and right).
 */
@Composable
fun MirrorScreen(controller: ServerController, state: ServerState) {
    val width = state.stream.width
    val height = state.stream.height
    val videoAspect = if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val screenAspect = maxWidth / maxHeight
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
            modifier = Modifier.aspectRatio(
                ratio = videoAspect,
                matchHeightConstraintsFirst = videoAspect < screenAspect,
            ),
        )
    }
}
