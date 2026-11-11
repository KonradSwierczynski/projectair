package com.projectair.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.projectair.tv.R
import com.projectair.tv.service.ApprovalAnswer
import com.projectair.tv.service.ApprovalRequest
import com.projectair.tv.service.PinPrompt
import kotlinx.coroutines.delay

/*
 * Prompts shown on top of whatever screen is open, the mirrored picture
 * included. They are dialog windows of their own, so the screen underneath
 * keeps its focus and gets it back when the prompt closes.
 */

/** The PIN a pairing device must enter, large enough to read across the room. Back or OK hides it. */
@Composable
fun PinDialog(prompt: PinPrompt, onHide: () -> Unit) {
    val hideFocus = remember { FocusRequester() }
    LaunchedEffect(prompt) { hideFocus.requestFocus() }

    PromptWindow(onBack = onHide) {
        Text(
            text = stringResource(R.string.pin_title),
            style = MaterialTheme.typography.headlineMedium,
            color = Palette.Text,
        )
        Text(
            // spaced out so each digit stands on its own
            text = prompt.pin.toCharArray().joinToString(" "),
            fontSize = 120.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = Palette.Brand,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Text(
            text = stringResource(R.string.pin_detail),
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.TextMuted,
        )
        Button(onClick = onHide, modifier = Modifier.focusRequester(hideFocus)) {
            Text(stringResource(R.string.action_hide))
        }
    }
}

/**
 * Asks whether a device may connect. The device waits meanwhile, so the
 * question counts down to an automatic refusal; Back refuses this time.
 */
@Composable
fun ApprovalDialog(request: ApprovalRequest, onAnswer: (ApprovalAnswer) -> Unit) {
    val allowFocus = remember { FocusRequester() }
    LaunchedEffect(request.id) { allowFocus.requestFocus() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(request.id) {
        while (true) {
            delay(250)
            now = System.currentTimeMillis()
        }
    }
    val secondsLeft = ((request.deadlineMs - now + 999) / 1000).coerceAtLeast(0)
    val name = request.name.ifEmpty { stringResource(R.string.device_unknown_name) }

    PromptWindow(onBack = { onAnswer(ApprovalAnswer.REFUSE) }) {
        Text(
            text = stringResource(R.string.approval_title, name),
            style = MaterialTheme.typography.headlineMedium,
            color = Palette.Text,
        )
        Text(
            text = listOf(request.model, stringResource(R.string.approval_detail)).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.TextMuted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = { onAnswer(ApprovalAnswer.ALLOW_ONCE) }, modifier = Modifier.focusRequester(allowFocus)) {
                Text(stringResource(R.string.action_allow_once))
            }
            Button(onClick = { onAnswer(ApprovalAnswer.ALWAYS_ALLOW) }) {
                Text(stringResource(R.string.action_always_allow))
            }
            Button(onClick = { onAnswer(ApprovalAnswer.BLOCK) }) {
                Text(stringResource(R.string.action_block))
            }
        }
        Text(
            text = stringResource(R.string.approval_countdown, secondsLeft.toInt()) + " · " +
                stringResource(R.string.approval_back_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Warn,
        )
    }
}

/**
 * Asks for the permission to appear on top of other apps, without which the
 * app cannot show mirroring, a PIN or a question unless it is already open.
 * Android has no dialog of its own for this permission, so this one explains
 * it and leads to the system screen. [onOpenSettings] returns false if that
 * screen does not exist; the text then says where to look instead.
 */
@Composable
fun OnTopPermissionDialog(onOpenSettings: () -> Boolean, onNotNow: () -> Unit) {
    val openFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { openFocus.requestFocus() }
    var screenMissing by rememberSaveable { mutableStateOf(false) }

    PromptWindow(onBack = onNotNow) {
        Text(
            text = stringResource(R.string.overlay_prompt_title),
            style = MaterialTheme.typography.headlineMedium,
            color = Palette.Text,
        )
        Text(
            text = stringResource(
                if (screenMissing) R.string.overlay_prompt_no_screen else R.string.overlay_prompt_detail,
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.TextMuted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = { screenMissing = !onOpenSettings() }, modifier = Modifier.focusRequester(openFocus)) {
                Text(stringResource(R.string.action_open_settings))
            }
            Button(onClick = onNotNow) {
                Text(stringResource(R.string.action_not_now))
            }
        }
    }
}

/** A dimmed full-screen window with a centred panel; Back calls [onBack]. */
@Composable
internal fun PromptWindow(onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 900.dp)
                    .background(Palette.Panel, RoundedCornerShape(20.dp))
                    .padding(horizontal = 48.dp, vertical = 36.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                content = content,
            )
        }
    }
}
