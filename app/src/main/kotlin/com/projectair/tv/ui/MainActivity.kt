package com.projectair.tv.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.projectair.tv.app
import com.projectair.tv.service.AirPlayService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Opening the app brings the receiver up if it is switched on.
        lifecycleScope.launch {
            if (app.settings.airPlayEnabled.first()) {
                AirPlayService.start(this@MainActivity)
            }
        }

        setContent {
            ProjectAirTheme {
                HomeScreen(
                    controller = app.controller,
                    settings = app.settings,
                    onSetEnabled = { enabled -> setAirPlayEnabled(enabled) },
                )
            }
        }
    }

    private fun setAirPlayEnabled(enabled: Boolean) {
        lifecycleScope.launch {
            app.settings.setAirPlayEnabled(enabled)
            if (enabled) {
                AirPlayService.start(this@MainActivity)
            } else {
                AirPlayService.stop(this@MainActivity)
            }
        }
    }
}
