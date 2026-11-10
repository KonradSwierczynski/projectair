package com.projectair.tv.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.projectair.tv.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Brings the receiver up without the app being opened: when the projector
 * starts, and after the app was updated (an update stops the running service).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val afterBoot = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == ACTION_QUICKBOOT_POWERON
        val afterUpdate = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!afterBoot && !afterUpdate) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val settings = context.app.settings
                val wanted = settings.airPlayEnabled.first() &&
                    (afterUpdate || settings.startOnBoot.first())
                if (wanted) {
                    Log.i(TAG, "starting the receiver (${intent.action})")
                    AirPlayService.start(context)
                }
            } catch (e: RuntimeException) {
                // e.g. the system refused a background start
                Log.e(TAG, "could not start the receiver from ${intent.action}", e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "ProjectAIR"

        /** Sent instead of BOOT_COMPLETED by some TV firmware when waking from standby. */
        const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}
