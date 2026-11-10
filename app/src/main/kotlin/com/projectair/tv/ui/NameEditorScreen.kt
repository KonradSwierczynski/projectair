package com.projectair.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.projectair.tv.R
import com.projectair.tv.data.SettingsStore

/** Lets the user type a new device name with the on-screen keyboard. */
@Composable
fun NameEditorScreen(
    currentName: String,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var value by remember {
        mutableStateOf(TextFieldValue(currentName, selection = TextRange(currentName.length)))
    }
    var fieldFocused by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    val atLimit = value.text.toByteArray(Charsets.UTF_8).size >= SettingsStore.MAX_DEVICE_NAME_BYTES
    val canSave = value.text.isNotBlank()

    LaunchedEffect(Unit) {
        fieldFocus.requestFocus()
        keyboard?.show()
    }
    BackHandler(onBack = onCancel)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 64.dp, vertical = 48.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(
            text = stringResource(R.string.setting_name),
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.name_editor_detail),
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.TextMuted,
        )

        BasicTextField(
            value = value,
            onValueChange = { new ->
                // refuse input beyond what can be announced on the network
                if (new.text.toByteArray(Charsets.UTF_8).size <= SettingsStore.MAX_DEVICE_NAME_BYTES) {
                    value = new.copy(text = new.text.replace("\n", ""))
                }
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.headlineMedium.copy(color = Palette.Text),
            cursorBrush = SolidColor(Palette.Brand),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { if (canSave) onSave(value.text) }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(fieldFocus)
                .onFocusChanged { fieldFocused = it.isFocused }
                .background(Palette.Panel, RoundedCornerShape(12.dp))
                .border(
                    width = 2.dp,
                    color = if (fieldFocused) Palette.Brand else Color.Transparent,
                    shape = RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 24.dp, vertical = 18.dp),
        )

        if (atLimit) {
            Text(
                text = stringResource(R.string.name_editor_limit),
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Warn,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = { onSave(value.text) }, enabled = canSave) {
                Text(stringResource(R.string.action_save))
            }
            Button(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}
