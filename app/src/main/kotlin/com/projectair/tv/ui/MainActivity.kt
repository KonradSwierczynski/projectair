package com.projectair.tv.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.projectair.tv.app
import com.projectair.tv.data.LipSync
import com.projectair.tv.data.PictureFit
import com.projectair.tv.data.SettingsStore
import com.projectair.tv.data.Trust
import com.projectair.tv.service.AirPlayService
import com.projectair.tv.service.Phase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private enum class Screen { HOME, SETTINGS, NAME_EDITOR, LANGUAGE, PICTURE, DIAGNOSTICS, DEVICES }

    /**
     * True while the app is on screen only because a device started mirroring
     * or something had to be shown (a PIN, a question); it steps back when that is over.
     */
    private var autoOpened = false

    /** Whether mirroring has started since the app came to the front by itself. */
    private var mirroredSinceOpened = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        autoOpened = intent?.getBooleanExtra(EXTRA_AUTO_OPENED, false) == true
        mirroredSinceOpened = false

        // Opening the app brings the receiver up if it is switched on.
        lifecycleScope.launch {
            if (app.settings.airPlayEnabled.first()) {
                AirPlayService.start(this@MainActivity)
            }
        }

        // An app that opened itself steps back when mirroring has ended and
        // nothing is waiting to be seen.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.controller.state
                    .map { it.phase to (it.pin != null || it.approval != null) }
                    .distinctUntilChanged()
                    .collectLatest { (phase, prompting) ->
                        if (!autoOpened) return@collectLatest
                        if (phase == Phase.MIRRORING) mirroredSinceOpened = true
                        if (prompting || phase == Phase.MIRRORING) return@collectLatest
                        // A device that has just paired or been let in usually
                        // starts mirroring a moment later (it may not even have
                        // connected yet); stepping back in between would flicker.
                        if (!mirroredSinceOpened) delay(SETTLE_MS)
                        autoOpened = false
                        mirroredSinceOpened = false
                        moveTaskToBack(true)
                    }
            }
        }

        setContent {
            ProjectAirTheme {
                val state by app.controller.state.collectAsStateWithLifecycle()
                var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                val fit by app.settings.pictureFit.collectAsStateWithLifecycle(initialValue = PictureFit.DEFAULT)
                val lipSync by app.settings.lipSyncMs.collectAsStateWithLifecycle(initialValue = LipSync.DEFAULT)

                when {
                    state.phase == Phase.MIRRORING -> MirrorScreen(
                        controller = app.controller,
                        state = state,
                        fit = fit,
                        lipSyncMs = lipSync,
                        onAdjustLipSync = { delta -> lifecycleScope.launch { app.settings.adjustLipSyncMs(delta) } },
                    )

                    screen == Screen.SETTINGS -> SettingsScreen(
                        state = state,
                        settings = app.settings,
                        knownDevices = app.knownDevices,
                        onEditName = { screen = Screen.NAME_EDITOR },
                        onSetEnabled = ::setAirPlayEnabled,
                        onSetStartOnBoot = { enabled ->
                            lifecycleScope.launch { app.settings.setStartOnBoot(enabled) }
                        },
                        onSetAutoOpen = { enabled ->
                            lifecycleScope.launch { app.settings.setAutoOpen(enabled) }
                        },
                        onSetRequirePin = { enabled ->
                            lifecycleScope.launch { app.settings.setRequirePin(enabled) }
                        },
                        onSetAskBeforeConnecting = { enabled ->
                            lifecycleScope.launch { app.settings.setAskBeforeConnecting(enabled) }
                        },
                        onOpenDevices = { screen = Screen.DEVICES },
                        onChooseLanguage = { screen = Screen.LANGUAGE },
                        onOpenPicture = { screen = Screen.PICTURE },
                        onOpenDiagnostics = { screen = Screen.DIAGNOSTICS },
                        onBack = { screen = Screen.HOME },
                    )

                    screen == Screen.PICTURE -> PictureScreen(
                        state = state,
                        settings = app.settings,
                        autoSize = remember { app.controller.autoSize() },
                        onSetResolution = { value -> lifecycleScope.launch { app.settings.setResolution(value) } },
                        onSetFrameRate = { value -> lifecycleScope.launch { app.settings.setFrameRate(value) } },
                        onSetFit = { value -> lifecycleScope.launch { app.settings.setPictureFit(value) } },
                        onAdjustLipSync = { delta -> lifecycleScope.launch { app.settings.adjustLipSyncMs(delta) } },
                        onResetLipSync = { lifecycleScope.launch { app.settings.setLipSyncMs(LipSync.DEFAULT) } },
                        onBack = { screen = Screen.SETTINGS },
                    )

                    screen == Screen.DIAGNOSTICS -> DiagnosticsScreen(
                        state = state,
                        controller = app.controller,
                        settings = app.settings,
                        onBack = { screen = Screen.SETTINGS },
                    )

                    screen == Screen.DEVICES -> DevicesScreen(
                        knownDevices = app.knownDevices,
                        onSetTrust = { id, trust ->
                            app.knownDevices.setTrust(id, trust)
                            if (trust == Trust.BLOCKED) app.controller.disconnectDevice(id)
                        },
                        onForget = { id ->
                            app.knownDevices.forget(id)
                            app.controller.disconnectDevice(id)
                        },
                        onBack = { screen = Screen.SETTINGS },
                    )

                    screen == Screen.LANGUAGE -> LanguageScreen(onDone = { screen = Screen.SETTINGS })

                    screen == Screen.NAME_EDITOR -> {
                        val name by app.settings.deviceName.collectAsStateWithLifecycle(initialValue = null)
                        // wait for the stored name so the editor starts with it
                        name?.let { current ->
                            NameEditorScreen(
                                currentName = current,
                                onSave = { newName ->
                                    lifecycleScope.launch {
                                        app.settings.setDeviceName(SettingsStore.sanitizeDeviceName(newName))
                                    }
                                    screen = Screen.SETTINGS
                                },
                                onCancel = { screen = Screen.SETTINGS },
                            )
                        }
                    }

                    // what plays takes the home screen's place; the other screens stay reachable
                    state.phase == Phase.MUSIC && screen == Screen.HOME -> NowPlayingScreen(
                        state = state,
                        onCommand = { command -> app.controller.sendRemote(command) },
                        onOpenSettings = { screen = Screen.SETTINGS },
                        onDisconnect = { app.controller.disconnectClient() },
                    )

                    else -> HomeScreen(
                        state = state,
                        settings = app.settings,
                        onSetEnabled = ::setAirPlayEnabled,
                        onOpenSettings = { screen = Screen.SETTINGS },
                    )
                }

                // on top of whichever screen is showing
                state.pin?.let { pin ->
                    PinDialog(prompt = pin, onHide = { app.controller.hidePin() })
                }
                state.approval?.let { request ->
                    ApprovalDialog(request = request, onAnswer = { answer -> app.controller.answerApproval(request.id, answer) })
                }

                // Mirroring, a PIN and a question can only come to the front by
                // themselves if the app may appear on top of others. Ask for
                // that on the home screen while a setting needs it; "not now"
                // holds until the app is opened afresh.
                val needsOnTop by remember {
                    combine(
                        app.settings.autoOpen,
                        app.settings.requirePin,
                        app.settings.askBeforeConnecting,
                    ) { autoOpen, requirePin, ask -> autoOpen || requirePin || ask }
                }.collectAsStateWithLifecycle(initialValue = false)
                var canAppearOnTop by remember { mutableStateOf(Settings.canDrawOverlays(this@MainActivity)) }
                // re-checked whenever the app comes back, e.g. from the system settings
                LifecycleResumeEffect(Unit) {
                    canAppearOnTop = Settings.canDrawOverlays(this@MainActivity)
                    onPauseOrDispose { }
                }
                var onTopPromptDeclined by rememberSaveable { mutableStateOf(false) }
                if (needsOnTop && !canAppearOnTop && !onTopPromptDeclined &&
                    screen == Screen.HOME && state.phase != Phase.MIRRORING &&
                    state.pin == null && state.approval == null
                ) {
                    OnTopPermissionDialog(
                        onOpenSettings = { openOverlaySettings(this@MainActivity) },
                        onNotNow = { onTopPromptDeclined = true },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Opened from the launcher while already running: the user is in charge now.
        autoOpened = intent.getBooleanExtra(EXTRA_AUTO_OPENED, false)
        mirroredSinceOpened = false
    }

    override fun onStart() {
        super.onStart()
        app.uiVisible = true
    }

    override fun onStop() {
        app.uiVisible = false
        super.onStop()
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

    companion object {
        /** Set by the service when it opens the app for an incoming mirroring session. */
        const val EXTRA_AUTO_OPENED = "auto_opened"

        /** How long the app waits for mirroring to start after a device was let in. */
        private const val SETTLE_MS = 5_000L
    }
}
