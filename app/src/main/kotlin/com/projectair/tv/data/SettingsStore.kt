package com.projectair.tv.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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

    /** Picture size requested from senders. Changing it restarts the server. */
    val resolution: Flow<VideoResolution> = context.dataStore.data
        .map { VideoResolution.parse(it[RESOLUTION]) }
        .distinctUntilChanged()

    /** Highest frame rate senders are asked for. Changing it restarts the server. */
    val frameRate: Flow<Int> = context.dataStore.data
        .map { FrameRate.parse(it[FRAME_RATE]) }
        .distinctUntilChanged()

    /** Fit or fill the screen; applies immediately. */
    val pictureFit: Flow<PictureFit> = context.dataStore.data
        .map { PictureFit.parse(it[PICTURE_FIT]) }
        .distinctUntilChanged()

    /** Lip-sync shift in milliseconds, see [LipSync]; applies immediately. */
    val lipSyncMs: Flow<Int> = context.dataStore.data
        .map { LipSync.clamp(it[LIP_SYNC_MS] ?: LipSync.DEFAULT) }
        .distinctUntilChanged()

    /**
     * Whether new devices must enter a PIN shown on the projector, once. On
     * unless the user turned it off: a receiver that anyone on the network can
     * use without being seen should be a choice. Changing it restarts the server.
     */
    val requirePin: Flow<Boolean> = context.dataStore.data
        .map { it[REQUIRE_PIN] ?: true }
        .distinctUntilChanged()

    /** Whether a device that is not trusted waits for the user's answer on the projector. Applies immediately. */
    val askBeforeConnecting: Flow<Boolean> = context.dataStore.data
        .map { it[ASK_BEFORE_CONNECTING] ?: false }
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

    suspend fun setResolution(resolution: VideoResolution) {
        context.dataStore.edit { it[RESOLUTION] = resolution.name }
    }

    suspend fun setFrameRate(fps: Int) {
        context.dataStore.edit { it[FRAME_RATE] = FrameRate.parse(fps) }
    }

    suspend fun setPictureFit(fit: PictureFit) {
        context.dataStore.edit { it[PICTURE_FIT] = fit.name }
    }

    suspend fun setRequirePin(enabled: Boolean) {
        context.dataStore.edit { it[REQUIRE_PIN] = enabled }
    }

    suspend fun setAskBeforeConnecting(enabled: Boolean) {
        context.dataStore.edit { it[ASK_BEFORE_CONNECTING] = enabled }
    }

    suspend fun setLipSyncMs(ms: Int) {
        context.dataStore.edit { it[LIP_SYNC_MS] = LipSync.clamp(ms) }
    }

    /**
     * Changes the lip-sync shift by [deltaMs]. Read and write happen in one
     * transaction, so quick key presses add up instead of overwriting each other.
     */
    suspend fun adjustLipSyncMs(deltaMs: Int) {
        context.dataStore.edit { it[LIP_SYNC_MS] = LipSync.clamp((it[LIP_SYNC_MS] ?: LipSync.DEFAULT) + deltaMs) }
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
        private val RESOLUTION = stringPreferencesKey("resolution")
        private val FRAME_RATE = intPreferencesKey("frame_rate")
        private val PICTURE_FIT = stringPreferencesKey("picture_fit")
        private val LIP_SYNC_MS = intPreferencesKey("lip_sync_ms")
        private val REQUIRE_PIN = booleanPreferencesKey("require_pin")
        private val ASK_BEFORE_CONNECTING = booleanPreferencesKey("ask_before_connecting")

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
