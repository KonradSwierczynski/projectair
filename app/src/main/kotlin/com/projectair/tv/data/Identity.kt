package com.projectair.tv.data

import android.content.Context
import java.io.File
import java.security.SecureRandom

/**
 * The identity Apple devices recognise this receiver by: a stable device ID
 * (in MAC address form) and the file holding the pairing key. Both are created
 * on first use and kept, so senders keep recognising the projector.
 */
class Identity(context: Context) {
    private val prefs = context.getSharedPreferences("identity", Context.MODE_PRIVATE)

    /** PEM file UxPlay stores its Ed25519 pairing key in. */
    val keyFile: File = File(context.filesDir, "airplay_key.pem")

    /** Six bytes in MAC address form. Android hides the real MAC, so it is random. */
    val hwAddress: ByteArray by lazy { loadOrCreateHwAddress() }

    val deviceId: String
        get() = hwAddress.joinToString(":") { "%02X".format(it) }

    private fun loadOrCreateHwAddress(): ByteArray {
        parse(prefs.getString(KEY_HW_ADDRESS, null))?.let { return it }
        val bytes = ByteArray(6)
        SecureRandom().nextBytes(bytes)
        // locally administered, unicast
        bytes[0] = ((bytes[0].toInt() and 0xFC) or 0x02).toByte()
        prefs.edit().putString(KEY_HW_ADDRESS, bytes.joinToString("") { "%02x".format(it) }).apply()
        return bytes
    }

    private fun parse(hex: String?): ByteArray? {
        if (hex == null || hex.length != 12) return null
        return runCatching {
            ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }

    private companion object {
        const val KEY_HW_ADDRESS = "hw_address"
    }
}
