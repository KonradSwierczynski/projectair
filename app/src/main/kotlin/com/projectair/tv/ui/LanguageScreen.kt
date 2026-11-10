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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.RadioButton
import androidx.tv.material3.Text
import com.projectair.tv.R
import com.projectair.tv.data.AppLanguage

/**
 * Lets the user pick the app's language. Each language is listed under its
 * own name so it can be found whatever language is currently showing.
 */
@Composable
fun LanguageScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val current = remember { AppLanguage.current(context) }
    // null stands for "follow the system language"
    val options: List<String?> = remember { listOf<String?>(null) + AppLanguage.supported }
    // start on the active choice; an unlisted language falls back to the first row
    val focused = if (current in options) current else null
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    BackHandler(onBack = onDone)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 64.dp, vertical = 48.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.setting_language),
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 12.dp),
        )

        for (language in options) {
            val selected = language == current
            ListItem(
                selected = false,
                onClick = {
                    if (!selected) AppLanguage.set(context, language)
                    onDone()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (language == focused) Modifier.focusRequester(focusRequester) else Modifier),
                headlineContent = {
                    Text(
                        text = language?.let(AppLanguage::displayName)
                            ?: stringResource(R.string.language_system),
                        style = MaterialTheme.typography.titleMedium,
                    )
                },
                // the row itself is the control; the radio button only shows the state
                trailingContent = { RadioButton(selected = selected, onClick = null) },
            )
        }
    }
}
