package com.projectair.tv.ui

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.projectair.tv.BuildConfig
import com.projectair.tv.R
import com.projectair.tv.core.NativeBridge
import com.projectair.tv.data.FrameRate
import com.projectair.tv.data.LipSync
import com.projectair.tv.data.PictureFit
import com.projectair.tv.data.SettingsStore
import com.projectair.tv.data.VideoResolution
import com.projectair.tv.diagnostics.DiagnosticsReport
import com.projectair.tv.diagnostics.EventLog
import com.projectair.tv.diagnostics.LogEntry
import com.projectair.tv.service.Phase
import com.projectair.tv.service.ServerController
import com.projectair.tv.service.ServerState
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Facts about the device, the decoders and the receiver on the left, the
 * most recent log lines (newest first) on the right, and a button that saves
 * both, with the whole log, to a text file.
 *
 * Both panels can take the focus; ▲ ▼ then scroll them.
 */
@Composable
fun DiagnosticsScreen(
    state: ServerState,
    controller: ServerController,
    settings: SettingsStore,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val facts = diagnosticFacts(state, controller, settings)

    var log by remember { mutableStateOf(EventLog.entries()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(LOG_REFRESH_MS)
            log = EventLog.entries()
        }
    }

    var saveResult by remember { mutableStateOf<String?>(null) }
    var saveFailed by remember { mutableStateOf(false) }
    val title = stringResource(R.string.app_name) + " · " + stringResource(R.string.setting_diagnostics)
    val logTitle = stringResource(R.string.diag_log)
    val savedText = { path: String -> resources.getString(R.string.diag_saved, path) }

    val saveFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { saveFocus.requestFocus() }
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 48.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.setting_diagnostics),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Button(
                onClick = {
                    scope.launch {
                        val report = DiagnosticsReport.build(title, facts, logTitle, EventLog.entries(), System.currentTimeMillis())
                        val file = withContext(Dispatchers.IO) { saveReport(context, report) }
                        saveFailed = file == null
                        saveResult = file?.absolutePath?.let(savedText)
                        if (file != null) EventLog.i("diagnostics report saved to ${file.absolutePath}")
                    }
                },
                modifier = Modifier.focusRequester(saveFocus),
            ) {
                Text(stringResource(R.string.diag_save))
            }
        }

        val status = when {
            saveFailed -> stringResource(R.string.diag_save_failed)
            else -> saveResult ?: stringResource(R.string.diag_scroll_hint)
        }
        Text(
            text = status,
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                saveFailed -> Palette.Bad
                saveResult != null -> Palette.Good
                else -> Palette.TextMuted
            },
        )

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ScrollPanel(modifier = Modifier.weight(0.45f)) {
                for ((label, value) in facts) {
                    Row {
                        Text(
                            text = label,
                            modifier = Modifier.width(150.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.TextMuted,
                        )
                        Text(text = value, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            ScrollPanel(modifier = Modifier.weight(0.55f)) {
                Text(
                    text = logTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.Brand,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                if (log.isEmpty()) {
                    Text(stringResource(R.string.diag_log_empty), style = MaterialTheme.typography.bodySmall)
                }
                // newest first, and only what is worth scrolling through on a TV
                for (entry in log.asReversed().take(SHOWN_LOG_LINES)) {
                    LogLine(entry)
                }
            }
        }
    }
}

@Composable
private fun LogLine(entry: LogEntry) {
    Text(
        text = entry.format(),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        color = when (entry.level) {
            'E' -> Palette.Bad
            'W' -> Palette.Warn
            else -> Palette.Text
        },
    )
}

/** A panel that takes the focus as a whole and scrolls with up / down. */
@Composable
private fun ScrollPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    val step = with(LocalDensity.current) { SCROLL_STEP.toPx() }
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .fillMaxHeight()
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionDown -> {
                        if (scroll.value < scroll.maxValue) scope.launch { scroll.animateScrollBy(step) }
                        // nothing below to move to
                        true
                    }
                    // at the top, up leaves the panel for the button
                    Key.DirectionUp -> if (scroll.value > 0) {
                        scope.launch { scroll.animateScrollBy(-step) }
                        true
                    } else {
                        false
                    }
                    else -> false
                }
            }
            .focusable()
            .border(2.dp, if (focused) Palette.Brand else Color.Transparent, shape)
            .background(Palette.Panel, shape)
            .padding(16.dp)
            .verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

/** Label and value of everything worth knowing when something goes wrong. */
@Composable
private fun diagnosticFacts(
    state: ServerState,
    controller: ServerController,
    settings: SettingsStore,
): List<Pair<String, String>> {
    val context = LocalContext.current
    // text from LocalResources, which is read again when the language or other configuration changes
    val resources = LocalResources.current
    val resolution by settings.resolution.collectAsStateWithLifecycle(initialValue = VideoResolution.DEFAULT)
    val frameRate by settings.frameRate.collectAsStateWithLifecycle(initialValue = FrameRate.DEFAULT)
    val fit by settings.pictureFit.collectAsStateWithLifecycle(initialValue = PictureFit.DEFAULT)
    val lipSync by settings.lipSyncMs.collectAsStateWithLifecycle(initialValue = LipSync.DEFAULT)

    // permissions can change in the system settings while the app is away
    var canAppearOnTop by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var notifications by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    LifecycleResumeEffect(Unit) {
        canAppearOnTop = Settings.canDrawOverlays(context)
        notifications = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose { }
    }
    val defaultDecoders = remember { DefaultDecoders.find() }
    val network = remember(state.phase, state.port) { localNetwork(context) }
    val none = "–"

    fun decoder(used: String?, default: String?): String = when {
        used != null -> used
        default != null -> resources.getString(R.string.diag_decoder_unused, default)
        else -> resources.getString(R.string.diag_decoder_none)
    }
    fun allowed(value: Boolean) =
        resources.getString(if (value) R.string.diag_allowed else R.string.setting_overlay_denied)

    return listOf(
        stringResource(R.string.diag_state) to stringResource(phaseTitle(state.phase)) +
            (state.error?.let { " · $it" } ?: ""),
        stringResource(R.string.detail_name) to (state.advertisedName ?: state.deviceName.ifEmpty { none }),
        stringResource(R.string.detail_network) to (network?.let { stringResource(it.type) + " · " + it.address } ?: stringResource(R.string.network_none)),
        stringResource(R.string.diag_port) to (if (state.port > 0) state.port.toString() else none),
        stringResource(R.string.diag_device_id) to state.deviceId.ifEmpty { none },
        stringResource(R.string.stats_requested) to (
            state.config?.let { stringResource(R.string.stats_requested_value, it.width, it.height, it.maxFps) } ?: none
            ),
        stringResource(R.string.setting_picture) to pictureSummary(resolution, frameRate, fit, lipSync),
        stringResource(R.string.diag_video_decoder) to decoder(controller.videoDecoderName, defaultDecoders.video),
        stringResource(R.string.diag_audio_decoder) to decoder(controller.audioDecoderName, defaultDecoders.audio),
        stringResource(R.string.diag_app) to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        stringResource(R.string.diag_engine) to "UxPlay ${NativeBridge.UXPLAY_VERSION}",
        stringResource(R.string.diag_system) to "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        stringResource(R.string.diag_model) to listOf(Build.MANUFACTURER, Build.MODEL, Build.DEVICE).distinct().joinToString(" · "),
        stringResource(R.string.diag_abi) to stringResource(
            R.string.diag_abi_value,
            processAbi(),
            if (Process.is64Bit()) 64 else 32,
            Build.SUPPORTED_ABIS.joinToString(", "),
        ),
        stringResource(R.string.diag_perm_overlay) to allowed(canAppearOnTop),
        stringResource(R.string.diag_perm_notifications) to allowed(notifications),
    )
}

private fun phaseTitle(phase: Phase): Int = when (phase) {
    Phase.OFF -> R.string.status_off
    Phase.STARTING -> R.string.status_starting
    Phase.READY -> R.string.status_ready
    Phase.CONNECTED -> R.string.status_connected
    Phase.MIRRORING -> R.string.status_mirroring
    Phase.MUSIC -> R.string.status_music
    Phase.ERROR -> R.string.status_error
}

/** The ABI this process runs as, which on a 32-bit userspace differs from the CPU's best. */
private fun processAbi(): String {
    val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
    return abis.firstOrNull() ?: Build.SUPPORTED_ABIS.firstOrNull() ?: "?"
}

/** The decoders the system would pick for mirroring, shown until one was actually used. */
private class DefaultDecoders(val video: String?, val audio: String?) {
    companion object {
        fun find(): DefaultDecoders {
            val codecs = try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS)
            } catch (e: RuntimeException) {
                return DefaultDecoders(null, null)
            }
            fun pick(format: MediaFormat): String? = try {
                codecs.findDecoderForFormat(format)
            } catch (e: RuntimeException) {
                null
            }
            return DefaultDecoders(
                video = pick(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1920, 1080)),
                audio = pick(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 2)),
            )
        }
    }
}

/** Writes [report] to the app's own folder on shared storage; no permission is needed for it. */
private fun saveReport(context: Context, report: String): File? {
    val dir = context.getExternalFilesDir(null) ?: return null
    return try {
        File(dir, DiagnosticsReport.fileName(System.currentTimeMillis())).apply { writeText(report) }
    } catch (e: IOException) {
        EventLog.e("could not save the diagnostics report", e)
        null
    } catch (e: SecurityException) {
        EventLog.e("could not save the diagnostics report", e)
        null
    }
}

private const val LOG_REFRESH_MS = 1000L
private const val SHOWN_LOG_LINES = 200
private val SCROLL_STEP = 160.dp
