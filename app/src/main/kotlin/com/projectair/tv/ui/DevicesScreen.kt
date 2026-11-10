package com.projectair.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.projectair.tv.R
import com.projectair.tv.data.DeviceRules
import com.projectair.tv.data.KnownDevice
import com.projectair.tv.data.KnownDevices
import com.projectair.tv.data.Trust
import java.text.DateFormat
import java.util.Date

/**
 * The devices that have asked to connect, most recent first. OK on one opens
 * its choices: block or unblock, and forget.
 */
@Composable
fun DevicesScreen(
    knownDevices: KnownDevices,
    onSetTrust: (deviceId: String, Trust) -> Unit,
    onForget: (deviceId: String) -> Unit,
    onBack: () -> Unit,
) {
    val all by knownDevices.devices.collectAsStateWithLifecycle()
    val devices = remember(all) { DeviceRules.sorted(all) }
    var chosen by remember { mutableStateOf<KnownDevice?>(null) }

    BackHandler(onBack = onBack)

    // Back on the first row after the list changed (a device forgotten): the
    // row that had the focus may be gone.
    val firstRow = remember { FocusRequester() }
    LaunchedEffect(devices.size) {
        if (devices.isNotEmpty()) firstRow.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 64.dp, vertical = 48.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.setting_devices),
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(if (devices.isEmpty()) R.string.devices_empty else R.string.devices_hint),
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.TextMuted,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        devices.forEachIndexed { index, device ->
            ListItem(
                selected = false,
                onClick = { chosen = device },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (index == 0) Modifier.focusRequester(firstRow) else Modifier),
                headlineContent = { Text(deviceName(device), style = MaterialTheme.typography.titleMedium) },
                supportingContent = {
                    Text(
                        text = listOf(device.model, lastSeen(device.lastSeenMs)).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                trailingContent = {
                    Text(
                        text = trustLabel(device),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (device.trust == Trust.BLOCKED) Palette.Bad else Palette.Text,
                    )
                },
            )
        }
    }

    chosen?.let { device ->
        DeviceDialog(
            device = device,
            onSetTrust = { trust ->
                onSetTrust(device.deviceId, trust)
                chosen = null
            },
            onForget = {
                onForget(device.deviceId)
                chosen = null
            },
            onCancel = { chosen = null },
        )
    }
}

@Composable
private fun DeviceDialog(
    device: KnownDevice,
    onSetTrust: (Trust) -> Unit,
    onForget: () -> Unit,
    onCancel: () -> Unit,
) {
    val firstButton = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstButton.requestFocus() }

    PromptWindow(onBack = onCancel) {
        Text(text = deviceName(device), style = MaterialTheme.typography.headlineMedium, color = Palette.Text)
        Text(
            text = listOf(device.model, trustLabel(device)).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.TextMuted,
        )
        Text(
            text = stringResource(R.string.device_forget_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.TextMuted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (device.trust == Trust.BLOCKED) {
                Button(onClick = { onSetTrust(Trust.NONE) }, modifier = Modifier.focusRequester(firstButton)) {
                    Text(stringResource(R.string.action_unblock))
                }
            } else {
                Button(onClick = { onSetTrust(Trust.BLOCKED) }, modifier = Modifier.focusRequester(firstButton)) {
                    Text(stringResource(R.string.action_block))
                }
            }
            Button(onClick = onForget) { Text(stringResource(R.string.action_forget)) }
            Button(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

@Composable
private fun deviceName(device: KnownDevice): String =
    device.name.ifEmpty { stringResource(R.string.device_unknown_name) }

/** "Always allowed · AirPlay code entered", "Blocked" or "No decision yet". */
@Composable
private fun trustLabel(device: KnownDevice): String = listOfNotNull(
    stringResource(
        when (device.trust) {
            Trust.TRUSTED -> R.string.device_trusted
            Trust.BLOCKED -> R.string.device_blocked
            Trust.NONE -> R.string.device_undecided
        },
    ),
    if (device.pairedKey != null) stringResource(R.string.device_paired) else null,
).joinToString(" · ")

@Composable
private fun lastSeen(ms: Long): String {
    if (ms <= 0) return ""
    val locale = LocalConfiguration.current.locales[0]
    val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(ms))
    return stringResource(R.string.device_last_seen, time)
}
