package com.projectair.tv.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import com.projectair.tv.BuildConfig
import com.projectair.tv.R
import com.projectair.tv.core.NativeBridge
import com.projectair.tv.data.AppLanguage
import com.projectair.tv.data.FrameRate
import com.projectair.tv.data.KnownDevices
import com.projectair.tv.data.LipSync
import com.projectair.tv.data.PictureFit
import com.projectair.tv.data.VideoResolution
import com.projectair.tv.data.SettingsStore
import com.projectair.tv.service.ServerState

/** The list of settings. Every row is reachable with the D-pad; OK changes it. */
@Composable
fun SettingsScreen(
    state: ServerState,
    settings: SettingsStore,
    knownDevices: KnownDevices,
    onEditName: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onSetStartOnBoot: (Boolean) -> Unit,
    onSetAutoOpen: (Boolean) -> Unit,
    onSetRequirePin: (Boolean) -> Unit,
    onSetAskBeforeConnecting: (Boolean) -> Unit,
    onOpenDevices: () -> Unit,
    onChooseLanguage: () -> Unit,
    onOpenPicture: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onBack: () -> Unit,
) {
    val deviceName by settings.deviceName.collectAsStateWithLifecycle(initialValue = state.deviceName)
    val enabled by settings.airPlayEnabled.collectAsStateWithLifecycle(initialValue = true)
    val startOnBoot by settings.startOnBoot.collectAsStateWithLifecycle(initialValue = true)
    val autoOpen by settings.autoOpen.collectAsStateWithLifecycle(initialValue = true)
    val requirePin by settings.requirePin.collectAsStateWithLifecycle(initialValue = false)
    val askBeforeConnecting by settings.askBeforeConnecting.collectAsStateWithLifecycle(initialValue = false)
    val devices by knownDevices.devices.collectAsStateWithLifecycle()
    val resolution by settings.resolution.collectAsStateWithLifecycle(initialValue = VideoResolution.DEFAULT)
    val frameRate by settings.frameRate.collectAsStateWithLifecycle(initialValue = FrameRate.DEFAULT)
    val pictureFit by settings.pictureFit.collectAsStateWithLifecycle(initialValue = PictureFit.DEFAULT)
    val lipSync by settings.lipSyncMs.collectAsStateWithLifecycle(initialValue = LipSync.DEFAULT)

    val context = LocalContext.current
    // Re-checked whenever the screen comes back, e.g. from the system settings.
    var canAppearOnTop by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    LifecycleResumeEffect(Unit) {
        canAppearOnTop = Settings.canDrawOverlays(context)
        onPauseOrDispose { }
    }

    val firstRow = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstRow.requestFocus() }
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 64.dp, vertical = 48.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 12.dp),
        )

        SettingRow(
            title = stringResource(R.string.setting_name),
            description = when (val pending = state.pendingDeviceName) {
                null -> stringResource(R.string.setting_name_detail)
                else -> stringResource(R.string.setting_name_pending, pending)
            },
            value = deviceName,
            onClick = onEditName,
            modifier = Modifier.focusRequester(firstRow),
        )
        SwitchRow(
            title = stringResource(R.string.setting_airplay),
            description = stringResource(
                if (enabled) R.string.setting_airplay_on else R.string.setting_airplay_off,
            ),
            checked = enabled,
            onChange = onSetEnabled,
        )
        SwitchRow(
            title = stringResource(R.string.setting_boot),
            description = stringResource(R.string.setting_boot_detail),
            checked = startOnBoot,
            onChange = onSetStartOnBoot,
        )
        SwitchRow(
            title = stringResource(R.string.setting_auto_open),
            description = stringResource(
                when {
                    !autoOpen -> R.string.setting_auto_open_off
                    canAppearOnTop -> R.string.setting_auto_open_on
                    else -> R.string.setting_auto_open_needs_permission
                },
            ),
            checked = autoOpen,
            onChange = onSetAutoOpen,
        )
        SwitchRow(
            title = stringResource(R.string.setting_pin),
            description = stringResource(
                when {
                    // the server restarts with the new setting once the device has left
                    state.restartPending && state.config != null && state.config.requirePin != requirePin ->
                        R.string.picture_restart_pending
                    !requirePin -> R.string.setting_pin_off
                    canAppearOnTop -> R.string.setting_pin_on
                    else -> R.string.setting_pin_needs_permission
                },
            ),
            checked = requirePin,
            onChange = onSetRequirePin,
        )
        SwitchRow(
            title = stringResource(R.string.setting_ask),
            description = stringResource(
                when {
                    !askBeforeConnecting -> R.string.setting_ask_off
                    canAppearOnTop -> R.string.setting_ask_on
                    else -> R.string.setting_ask_needs_permission
                },
            ),
            checked = askBeforeConnecting,
            onChange = onSetAskBeforeConnecting,
        )
        SettingRow(
            title = stringResource(R.string.setting_devices),
            description = stringResource(R.string.setting_devices_detail),
            value = devices.size.toString(),
            onClick = onOpenDevices,
        )
        // everything that has to come to the front by itself needs the permission
        if ((autoOpen || requirePin || askBeforeConnecting) && !canAppearOnTop) {
            SettingRow(
                title = stringResource(R.string.setting_overlay),
                description = stringResource(R.string.setting_overlay_detail),
                value = stringResource(R.string.setting_overlay_denied),
                onClick = { openOverlaySettings(context) },
            )
        }
        SettingRow(
            title = stringResource(R.string.setting_picture),
            description = stringResource(
                if (state.restartPending) R.string.picture_restart_pending else R.string.setting_picture_detail,
            ),
            value = pictureSummary(resolution, frameRate, pictureFit, lipSync),
            onClick = onOpenPicture,
        )
        if (AppLanguage.isChangeable) {
            SettingRow(
                title = stringResource(R.string.setting_language),
                description = stringResource(R.string.setting_language_detail),
                value = AppLanguage.current(context)?.let(AppLanguage::displayName)
                    ?: stringResource(R.string.language_system),
                onClick = onChooseLanguage,
            )
        }
        SettingRow(
            title = stringResource(R.string.setting_diagnostics),
            description = stringResource(R.string.setting_diagnostics_detail),
            value = "",
            onClick = onOpenDiagnostics,
        )
        SettingRow(
            title = stringResource(R.string.setting_about),
            description = stringResource(R.string.setting_about_detail, NativeBridge.UXPLAY_VERSION),
            value = stringResource(R.string.app_name) + " " + BuildConfig.VERSION_NAME,
            onClick = { },
        )
    }
}

@Composable
private fun SettingRow(
    title: String,
    description: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        supportingContent = { Text(description, style = MaterialTheme.typography.bodySmall) },
        trailingContent = { Text(value, style = MaterialTheme.typography.titleSmall) },
    )
}

@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        selected = false,
        onClick = { onChange(!checked) },
        modifier = Modifier.fillMaxWidth(),
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        supportingContent = { Text(description, style = MaterialTheme.typography.bodySmall) },
        // the row itself is the control; the switch only shows the state
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    )
}

private fun openOverlaySettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        // Some TV builds leave this screen out; the README has the adb command for those.
    }
}
