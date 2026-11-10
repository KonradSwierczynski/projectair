package com.projectair.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import com.projectair.tv.service.PinPrompt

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
