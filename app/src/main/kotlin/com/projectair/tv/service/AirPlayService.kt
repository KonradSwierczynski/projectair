package com.projectair.tv.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.provider.Settings
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.projectair.tv.R
import com.projectair.tv.app
import com.projectair.tv.data.SettingsStore
import com.projectair.tv.diagnostics.EventLog
import com.projectair.tv.ui.MainActivity
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the AirPlay server alive while the app is not on screen.
 *
 * The server runs for as long as this service does: it starts with the
 * configured device name and picture settings, restarts when they change,
 * and stops when the service is destroyed.
 */
class AirPlayService : LifecycleService() {

    private val musicSession by lazy { MusicSession(this) { command -> app.controller.sendRemote(command) } }

    override fun onCreate() {
        super.onCreate()
        lifecycleScope.launch {
            combine(
                app.settings.deviceName.map { SettingsStore.sanitizeDeviceName(it) },
                app.settings.resolution,
                app.settings.frameRate,
                app.settings.requirePin,
            ) { name, resolution, fps, requirePin ->
                app.controller.configFor(name, resolution.width, resolution.height, fps, requirePin)
            }
                .distinctUntilChanged()
                .collect { config -> app.controller.start(config) }
        }
        lifecycleScope.launch {
            app.settings.lipSyncMs.collect { ms -> app.controller.setLipSync(ms) }
        }
        lifecycleScope.launch {
            app.settings.askBeforeConnecting.collect { ask -> app.controller.setAskBeforeConnecting(ask) }
        }
        lifecycleScope.launch {
            app.controller.state
                .map { it.phase }
                .distinctUntilChanged()
                .collect { phase ->
                    if (phase == Phase.MIRRORING && !app.uiVisible && app.settings.autoOpen.first()) {
                        bringAppToFront("mirroring started")
                    }
                }
        }
        // music gets the system's media session: the Now Playing card and media keys
        lifecycleScope.launch {
            app.controller.state
                .map { if (it.phase == Phase.MUSIC) it.nowPlaying else null }
                .distinctUntilChanged()
                .collect { playing -> musicSession.update(playing) }
        }
        // A PIN or a question must be seen to be of any use, whatever "open
        // when mirroring starts" says.
        lifecycleScope.launch {
            app.controller.state
                .map { it.pin != null || it.approval != null }
                .distinctUntilChanged()
                .collect { showing ->
                    if (showing && !app.uiVisible) bringAppToFront("a device wants to connect")
                }
        }
    }

    /**
     * Brings the app to the front for something that happened while it was
     * not showing; it steps back by itself afterwards (see MainActivity).
     */
    private fun bringAppToFront(reason: String) {
        // Android only lets a background service open a screen for apps that
        // may appear on top of others.
        if (!Settings.canDrawOverlays(this)) {
            EventLog.w("$reason, but the app may not appear on top of other apps")
            return
        }
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_AUTO_OPENED, true)
        try {
            startActivity(intent)
        } catch (e: RuntimeException) {
            EventLog.e("could not bring the app to the front ($reason)", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        promoteToForeground()
        return START_STICKY
    }

    override fun onDestroy() {
        musicSession.release()
        app.controller.stop()
        super.onDestroy()
    }

    private fun promoteToForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
    }

    companion object {
        private const val CHANNEL_ID = "airplay"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, AirPlayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AirPlayService::class.java))
        }
    }
}
