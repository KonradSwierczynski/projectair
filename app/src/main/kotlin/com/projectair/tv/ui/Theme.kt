package com.projectair.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

object Palette {
    val Background = Color(0xFF0B1016)
    val Panel = Color(0xFF151C25)
    val Brand = Color(0xFF3DA9FC)
    val Text = Color(0xFFF2F5F8)
    val TextMuted = Color(0xFF9AA7B4)
    val Good = Color(0xFF4ADE80)
    val Warn = Color(0xFFFBBF24)
    val Bad = Color(0xFFF87171)
    val Idle = Color(0xFF64748B)
}

@Composable
fun ProjectAirTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Brand,
            background = Palette.Background,
            surface = Palette.Panel,
            onBackground = Palette.Text,
            onSurface = Palette.Text,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Palette.Background),
        ) {
            CompositionLocalProvider(LocalContentColor provides Palette.Text) {
                content()
            }
        }
    }
}
