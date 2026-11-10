package com.projectair.tv.ui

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.RadioButton
import androidx.tv.material3.Text
import com.projectair.tv.R
import com.projectair.tv.data.FrameRate
import com.projectair.tv.data.LipSync
import com.projectair.tv.data.PictureFit
import com.projectair.tv.data.SettingsStore
import com.projectair.tv.data.VideoResolution
import com.projectair.tv.service.ServerState

/**
 * Resolution, frame rate, fit / fill and lip sync. Every choice is a row; OK
 * picks it and the screen stays open so the next group can be changed too.
 * The lip-sync row is changed with left / right instead.
 */
@Composable
fun PictureScreen(
    state: ServerState,
    settings: SettingsStore,
    autoSize: Pair<Int, Int>,
    onSetResolution: (VideoResolution) -> Unit,
    onSetFrameRate: (Int) -> Unit,
    onSetFit: (PictureFit) -> Unit,
    onAdjustLipSync: (deltaMs: Int) -> Unit,
    onResetLipSync: () -> Unit,
    onBack: () -> Unit,
) {
    val resolution by settings.resolution.collectAsStateWithLifecycle(initialValue = null)
    val frameRate by settings.frameRate.collectAsStateWithLifecycle(initialValue = null)
    val fit by settings.pictureFit.collectAsStateWithLifecycle(initialValue = null)
    val lipSync by settings.lipSyncMs.collectAsStateWithLifecycle(initialValue = LipSync.DEFAULT)

    BackHandler(onBack = onBack)

    // wait for the stored values, so the initial focus lands on the active choice
    val currentResolution = resolution ?: return
    val currentFrameRate = frameRate ?: return
    val currentFit = fit ?: return

    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 64.dp, vertical = 48.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.setting_picture),
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 12.dp),
        )

        SectionHeader(
            title = stringResource(R.string.picture_resolution),
            detail = stringResource(
                if (state.restartPending) R.string.picture_restart_pending else R.string.picture_restart_note,
            ),
            highlight = state.restartPending,
        )
        for (option in VideoResolution.entries) {
            ChoiceRow(
                title = stringResource(
                    when (option) {
                        VideoResolution.AUTO -> R.string.resolution_auto
                        VideoResolution.P1080 -> R.string.resolution_1080
                        VideoResolution.P720 -> R.string.resolution_720
                    },
                ),
                detail = when (option) {
                    VideoResolution.AUTO -> stringResource(R.string.resolution_auto_detail, autoSize.first, autoSize.second)
                    VideoResolution.P1080 -> stringResource(R.string.resolution_1080_detail)
                    VideoResolution.P720 -> stringResource(R.string.resolution_720_detail)
                },
                selected = option == currentResolution,
                onClick = { onSetResolution(option) },
                modifier = if (option == currentResolution) Modifier.focusRequester(firstFocus) else Modifier,
            )
        }

        SectionHeader(title = stringResource(R.string.picture_frame_rate))
        for (fps in FrameRate.supported) {
            ChoiceRow(
                title = stringResource(R.string.frame_rate_value, fps),
                detail = stringResource(if (fps > FrameRate.DEFAULT) R.string.frame_rate_60_detail else R.string.frame_rate_30_detail),
                selected = fps == currentFrameRate,
                onClick = { onSetFrameRate(fps) },
            )
        }

        SectionHeader(title = stringResource(R.string.picture_fit))
        for (option in PictureFit.entries) {
            ChoiceRow(
                title = stringResource(if (option == PictureFit.FIT) R.string.fit_fit else R.string.fit_fill),
                detail = stringResource(if (option == PictureFit.FIT) R.string.fit_fit_detail else R.string.fit_fill_detail),
                selected = option == currentFit,
                onClick = { onSetFit(option) },
            )
        }

        SectionHeader(title = stringResource(R.string.lip_sync), detail = stringResource(R.string.lip_sync_hint))
        ListItem(
            selected = false,
            onClick = onResetLipSync,
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    val delta = lipSyncDelta(event) ?: return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown) onAdjustLipSync(delta)
                    true
                },
            headlineContent = { Text(lipSyncLabel(lipSync), style = MaterialTheme.typography.titleMedium) },
            supportingContent = {
                Text(stringResource(R.string.lip_sync_detail, LipSync.STEP_MS), style = MaterialTheme.typography.bodySmall)
            },
            trailingContent = { Text("◀  ▶", style = MaterialTheme.typography.titleMedium) },
        )
    }
}

/**
 * The lip-sync change a left / right key stands for, or null for other keys.
 * Right moves the picture later, left the sound.
 */
internal fun lipSyncDelta(event: KeyEvent): Int? = when (event.key) {
    Key.DirectionRight -> LipSync.STEP_MS
    Key.DirectionLeft -> -LipSync.STEP_MS
    else -> null
}

/** "No shift", "Picture 75 ms later" or "Sound 50 ms later". */
@Composable
internal fun lipSyncLabel(ms: Int): String = when {
    ms > 0 -> stringResource(R.string.lip_sync_picture_later, ms)
    ms < 0 -> stringResource(R.string.lip_sync_sound_later, -ms)
    else -> stringResource(R.string.lip_sync_none)
}

/** A short summary of the picture settings for the settings list. */
@Composable
fun pictureSummary(resolution: VideoResolution, frameRate: Int, fit: PictureFit, lipSyncMs: Int): String = listOfNotNull(
    stringResource(
        when (resolution) {
            VideoResolution.AUTO -> R.string.resolution_auto
            VideoResolution.P1080 -> R.string.resolution_1080
            VideoResolution.P720 -> R.string.resolution_720
        },
    ),
    stringResource(R.string.frame_rate_short, frameRate),
    stringResource(if (fit == PictureFit.FIT) R.string.fit_fit else R.string.fit_fill),
    if (lipSyncMs != 0) stringResource(R.string.lip_sync_short, lipSyncMs) else null,
).joinToString(" · ")

@Composable
internal fun SectionHeader(title: String, detail: String? = null, highlight: Boolean = false) {
    Column(modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 16.dp)) {
        Text(text = title, style = MaterialTheme.typography.titleLarge, color = Palette.Brand)
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = if (highlight) Palette.Warn else Palette.TextMuted,
            )
        }
    }
}

@Composable
internal fun ChoiceRow(
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        supportingContent = { Text(detail, style = MaterialTheme.typography.bodySmall) },
        // the row itself is the control; the radio button only shows the state
        trailingContent = { RadioButton(selected = selected, onClick = null) },
    )
}
