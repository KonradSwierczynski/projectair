package com.projectair.tv.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Opens the system screen where the user lets this app appear on top of
 * others. Android has no dialog for this permission: it can only be switched
 * on there. Returns false if this TV has no such screen.
 */
internal fun openOverlaySettings(context: Context): Boolean {
    val forThisApp = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    )
    // some TV builds only know the list of all apps
    val forAllApps = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
    for (intent in listOf(forThisApp, forAllApps)) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (e: ActivityNotFoundException) {
            // try the next one
        }
    }
    return false
}
