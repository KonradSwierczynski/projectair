package com.projectair.tv

import android.app.Application
import android.content.Context
import com.projectair.tv.data.Identity
import com.projectair.tv.data.SettingsStore
import com.projectair.tv.service.ServerController

/** Holds the objects that live as long as the process. */
class ProjectAirApp : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var identity: Identity
        private set
    lateinit var controller: ServerController
        private set

    /** Whether the app's own screen is currently showing. */
    @Volatile
    var uiVisible = false

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        identity = Identity(this)
        controller = ServerController(this, identity)
    }
}

val Context.app: ProjectAirApp
    get() = applicationContext as ProjectAirApp
