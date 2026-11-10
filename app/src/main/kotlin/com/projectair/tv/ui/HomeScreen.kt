package com.projectair.tv.ui

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.projectair.tv.data.SettingsStore
import com.projectair.tv.service.Phase
import com.projectair.tv.service.ServerController
import com.projectair.tv.service.ServerState
import java.net.Inet4Address

/** First screen: what the receiver is doing, and the switch that turns it on and off. */
@Composable
fun HomeScreen(
    controller: ServerController,
    settings: SettingsStore,
    onSetEnabled: (Boolean) -> Unit,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val enabled by settings.airPlayEnabled.collectAsStateWithLifecycle(initialValue = true)
    val context = LocalContext.current
    val ipAddress = remember(state.phase, state.port) { localIpv4Address(context) }
    val toggleFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { toggleFocus.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 64.dp, vertical = 48.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Text(
            text = "ProjectAIR",
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
        )

        StatusCard(state)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.Panel, RoundedCornerShape(16.dp))
                .padding(horizontal = 28.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DetailRow("Name", state.advertisedName ?: state.deviceName.ifEmpty { "–" })
            DetailRow(
                "Address",
                when {
                    ipAddress == null -> "No network"
                    state.port > 0 -> "$ipAddress : ${state.port}"
                    else -> ipAddress
                },
            )
            DetailRow("Device ID", state.deviceId.ifEmpty { "–" })
            state.client?.let { client ->
                DetailRow("Connected", "${client.name}  (${client.model})")
            }
            if (state.stream.videoCodec != null || state.stream.audioCodec != null) {
                DetailRow("Stream", streamSummary(state))
            }
        }

        Spacer(Modifier.weight(1f))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { onSetEnabled(!enabled) },
                modifier = Modifier.focusRequester(toggleFocus),
            ) {
                Text(if (enabled) "Turn AirPlay off" else "Turn AirPlay on")
            }
            Spacer(Modifier.width(24.dp))
            Text(
                text = if (enabled) {
                    "On your iPhone, iPad or Mac: Control Centre → Screen Mirroring → choose this projector."
                } else {
                    "AirPlay is off. The projector is not visible to Apple devices."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.TextMuted,
            )
        }
    }
}

@Composable
private fun StatusCard(state: ServerState) {
    val (color, title, detail) = when (state.phase) {
        Phase.OFF -> Triple(Palette.Idle, "Off", "AirPlay is switched off")
        Phase.STARTING -> Triple(Palette.Warn, "Starting", "Getting ready…")
        Phase.READY -> Triple(Palette.Good, "Ready", "Visible on the network, waiting for a device")
        Phase.CONNECTED -> Triple(Palette.Brand, "Connected", state.client?.name ?: "A device is connected")
        Phase.MIRRORING -> Triple(Palette.Brand, "Mirroring", state.client?.name ?: "Receiving a screen")
        Phase.ERROR -> Triple(Palette.Bad, "Problem", state.error ?: "Something went wrong")
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Panel, RoundedCornerShape(16.dp))
            .padding(horizontal = 28.dp, vertical = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(18.dp)
                .background(color, CircleShape),
        )
        Spacer(Modifier.width(20.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.headlineMedium, color = color)
            Spacer(Modifier.height(4.dp))
            Text(text = detail, style = MaterialTheme.typography.bodyLarge, color = Palette.TextMuted)
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, valueColor: Color = Palette.Text) {
    Row {
        Text(
            text = label,
            modifier = Modifier.width(160.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.TextMuted,
        )
        Text(text = value, style = MaterialTheme.typography.bodyLarge, color = valueColor)
    }
}

private fun streamSummary(state: ServerState): String {
    val stream = state.stream
    val parts = mutableListOf<String>()
    stream.videoCodec?.let { codec ->
        parts += if (stream.width > 0) "$codec ${stream.width}×${stream.height}" else codec
    }
    if (stream.videoFrames > 0) parts += "${stream.videoFrames} video frames"
    stream.audioCodec?.let { parts += it }
    return parts.joinToString("  ·  ")
}

/** The projector's IPv4 address on the active network, or null when offline. */
private fun localIpv4Address(context: Context): String? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val network = connectivity.activeNetwork ?: return null
    return connectivity.getLinkProperties(network)
        ?.linkAddresses
        ?.firstOrNull { it.address is Inet4Address }
        ?.address
        ?.hostAddress
}
