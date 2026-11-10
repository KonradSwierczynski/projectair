package com.projectair.tv.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** User settings, persisted across restarts. */
class SettingsStore(private val context: Context) {

    /** Name shown in the AirPlay list on Apple devices. */
    val deviceName: Flow<String> = context.dataStore.data
        .map { it[DEVICE_NAME] ?: DEFAULT_DEVICE_NAME }
        .distinctUntilChanged()

    /** Whether the receiver should be running at all. */
    val airPlayEnabled: Flow<Boolean> = context.dataStore.data
        .map { it[AIRPLAY_ENABLED] ?: true }
        .distinctUntilChanged()

    /** Whether the receiver starts by itself when the projector is switched on. */
    val startOnBoot: Flow<Boolean> = context.dataStore.data
        .map { it[START_ON_BOOT] ?: true }
        .distinctUntilChanged()

    /** Whether the app comes to the front by itself when a device starts mirroring. */
    val autoOpen: Flow<Boolean> = context.dataStore.data
        .map { it[AUTO_OPEN] ?: true }
        .distinctUntilChanged()

    suspend fun setDeviceName(name: String) {
        context.dataStore.edit { it[DEVICE_NAME] = name }
    }

    suspend fun setAirPlayEnabled(enabled: Boolean) {
        context.dataStore.edit { it[AIRPLAY_ENABLED] = enabled }
    }

    suspend fun setStartOnBoot(enabled: Boolean) {
        context.dataStore.edit { it[START_ON_BOOT] = enabled }
    }

    suspend fun setAutoOpen(enabled: Boolean) {
        context.dataStore.edit { it[AUTO_OPEN] = enabled }
    }

    companion object {
        const val DEFAULT_DEVICE_NAME = "ProjectAIR"

        /**
         * A DNS-SD instance name is limited to 63 bytes, and the audio service
         * is advertised as "<12 hex digits>@<name>", which leaves 50 for the name.
         */
        const val MAX_DEVICE_NAME_BYTES = 50

        private val DEVICE_NAME = stringPreferencesKey("device_name")
        private val AIRPLAY_ENABLED = booleanPreferencesKey("airplay_enabled")
        private val START_ON_BOOT = booleanPreferencesKey("start_on_boot")
        private val AUTO_OPEN = booleanPreferencesKey("auto_open")

        /** Trims [name] and cuts it to the advertised length limit without splitting a character. */
        fun sanitizeDeviceName(name: String): String {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return DEFAULT_DEVICE_NAME
            var result = trimmed
            while (result.toByteArray(Charsets.UTF_8).size > MAX_DEVICE_NAME_BYTES) {
                // drop a whole surrogate pair so no half character is left behind
                result = result.dropLast(if (result.last().isLowSurrogate() && result.length >= 2) 2 else 1)
            }
            return result.trim().ifEmpty { DEFAULT_DEVICE_NAME }
        }
    }
}
