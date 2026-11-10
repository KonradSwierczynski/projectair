package com.projectair.tv.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.projectair.tv.app
import com.projectair.tv.service.AirPlayService
import com.projectair.tv.service.Phase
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
                val state by app.controller.state.collectAsStateWithLifecycle()
                if (state.phase == Phase.MIRRORING) {
                    MirrorScreen(controller = app.controller, state = state)
                } else {
                    HomeScreen(
                        state = state,
                        settings = app.settings,
                        onSetEnabled = { enabled -> setAirPlayEnabled(enabled) },
                    )
                }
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
