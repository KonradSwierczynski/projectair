package com.projectair.tv

import android.app.Application
import android.content.Context
import android.provider.Settings
import com.projectair.tv.data.Identity
import com.projectair.tv.data.KnownDevices
import com.projectair.tv.data.SettingsStore
import com.projectair.tv.service.ServerController
import java.io.File

/** Holds the objects that live as long as the process. */
class ProjectAirApp : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var identity: Identity
        private set
    lateinit var controller: ServerController
        private set
    lateinit var knownDevices: KnownDevices
        private set

    /** Whether the app's own screen is currently showing. */
    @Volatile
    var uiVisible = false

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        identity = Identity(this)
        knownDevices = KnownDevices(File(filesDir, "known_devices.txt"))
        // A prompt reaches the screen if the app is showing, or if the service
        // may bring it to the front (see AirPlayService).
        controller = ServerController(this, identity, knownDevices) {
            uiVisible || Settings.canDrawOverlays(this)
        }
    }
}

val Context.app: ProjectAirApp
    get() = applicationContext as ProjectAirApp
