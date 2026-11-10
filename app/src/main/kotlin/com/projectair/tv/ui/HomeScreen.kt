package com.projectair.tv.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.StringRes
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.projectair.tv.R
import com.projectair.tv.data.SettingsStore
import com.projectair.tv.service.Phase
import com.projectair.tv.service.ServerState
import java.net.Inet4Address
import java.text.DateFormat
import java.util.Date

/** First screen: what the receiver is doing, and the switch that turns it on and off. */
@Composable
fun HomeScreen(
    state: ServerState,
    settings: SettingsStore,
    onSetEnabled: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val enabled by settings.airPlayEnabled.collectAsStateWithLifecycle(initialValue = true)
    val startOnBoot by settings.startOnBoot.collectAsStateWithLifecycle(initialValue = true)
    val context = LocalContext.current
    val network = remember(state.phase, state.port) { localNetwork(context) }
    val toggleFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { toggleFocus.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 64.dp, vertical = 48.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text(
            text = stringResource(R.string.app_name),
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
            DetailRow(
                stringResource(R.string.detail_name),
                state.advertisedName ?: state.deviceName.ifEmpty { "–" },
            )
            DetailRow(
                stringResource(R.string.detail_network),
                when {
                    network == null -> stringResource(R.string.network_none)
                    state.port > 0 -> listOf(
                        stringResource(network.type),
                        network.address,
                        stringResource(R.string.network_port, state.port),
                    ).joinToString(SEPARATOR)
                    else -> stringResource(network.type) + SEPARATOR + network.address
                },
            )
            state.client?.let { client ->
                DetailRow(
                    stringResource(R.string.detail_connected),
                    listOf(
                        client.name,
                        client.model,
                        stringResource(R.string.since_time, formatTime(client.connectedAtMs)),
                    ).joinToString(SEPARATOR),
                )
            }
            if (state.stream.videoCodec != null || state.stream.audioCodec != null) {
                DetailRow(stringResource(R.string.detail_stream), streamSummary(state))
            }
            if (state.startedAtMs > 0) {
                DetailRow(
                    stringResource(R.string.detail_running),
                    stringResource(R.string.since_time, formatTime(state.startedAtMs)) + SEPARATOR +
                        stringResource(if (startOnBoot) R.string.boot_start_on else R.string.boot_start_off),
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Text(
            text = if (enabled) {
                stringResource(
                    R.string.hint_connect,
                    state.advertisedName ?: state.deviceName.ifEmpty { stringResource(R.string.app_name) },
                )
            } else {
                stringResource(R.string.hint_off)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.TextMuted,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(
                onClick = { onSetEnabled(!enabled) },
                modifier = Modifier.focusRequester(toggleFocus),
            ) {
                Text(stringResource(if (enabled) R.string.action_turn_off else R.string.action_turn_on))
            }
            Button(onClick = onOpenSettings) {
                Text(stringResource(R.string.action_settings))
            }
        }
    }
}

@Composable
private fun StatusCard(state: ServerState) {
    val (color, title, detail) = when (state.phase) {
        Phase.OFF -> Triple(
            Palette.Idle,
            stringResource(R.string.status_off),
            stringResource(R.string.status_off_detail),
        )
        Phase.STARTING -> Triple(
            Palette.Warn,
            stringResource(R.string.status_starting),
            stringResource(R.string.status_starting_detail),
        )
        Phase.READY -> Triple(
            Palette.Good,
            stringResource(R.string.status_ready),
            stringResource(R.string.status_ready_detail),
        )
        Phase.CONNECTED -> Triple(
            Palette.Brand,
            stringResource(R.string.status_connected),
            state.client?.name ?: stringResource(R.string.status_connected_detail),
        )
        Phase.MIRRORING -> Triple(
            Palette.Brand,
            stringResource(R.string.status_mirroring),
            state.client?.name ?: stringResource(R.string.status_mirroring_detail),
        )
        Phase.MUSIC -> Triple(
            Palette.Brand,
            stringResource(R.string.status_music),
            state.client?.name ?: stringResource(R.string.status_music_detail),
        )
        Phase.ERROR -> Triple(
            Palette.Bad,
            stringResource(R.string.status_error),
            state.error ?: stringResource(R.string.status_error_detail),
        )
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
private fun DetailRow(label: String, value: String) {
    Row {
        Text(
            text = label,
            modifier = Modifier.width(160.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.TextMuted,
        )
        Text(text = value, style = MaterialTheme.typography.bodyLarge, color = Palette.Text)
    }
}

@Composable
private fun streamSummary(state: ServerState): String {
    val stream = state.stream
    val parts = mutableListOf<String>()
    stream.videoCodec?.let { codec ->
        parts += if (stream.width > 0) "$codec ${stream.width}×${stream.height}" else codec
    }
    if (stream.framesRendered > 0) {
        parts += stringResource(R.string.stream_frames_shown, stream.framesRendered)
    }
    if (stream.videoPacketsDropped > 0) {
        parts += stringResource(R.string.stream_frames_dropped, stream.videoPacketsDropped)
    }
    stream.audioCodec?.let { parts += it }
    return parts.joinToString(SEPARATOR)
}

private const val SEPARATOR = "  ·  "

private fun formatTime(timeMs: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timeMs))

internal class LocalNetwork(@param:StringRes val type: Int, val address: String)

/** The active network and the projector's IPv4 address on it, or null when offline. */
internal fun localNetwork(context: Context): LocalNetwork? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val network = connectivity.activeNetwork ?: return null
    val address = connectivity.getLinkProperties(network)
        ?.linkAddresses
        ?.firstOrNull { it.address is Inet4Address }
        ?.address
        ?.hostAddress
        ?: return null
    val capabilities = connectivity.getNetworkCapabilities(network)
    val type = when {
        capabilities == null -> R.string.network_other
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> R.string.network_wifi
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> R.string.network_ethernet
        else -> R.string.network_other
    }
    return LocalNetwork(type, address)
}
