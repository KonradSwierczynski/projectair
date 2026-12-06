package com.projectair.tv.data

import android.util.AtomicFile
import com.projectair.tv.diagnostics.EventLog
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the user decided about a device. */
enum class Trust {
    /** No decision: seen, or allowed once. */
    NONE,

    /** Admitted without asking. */
    TRUSTED,

    /** Refused without asking. */
    BLOCKED,
}

/** An Apple device that has asked to connect. */
data class KnownDevice(
    /** The ID the device sends when it connects; stable for one device. */
    val deviceId: String,
    val name: String,
    val model: String,
    val trust: Trust = Trust.NONE,
    /**
     * The device's public key (base64) once it has paired by entering the
     * code; UxPlay asks for it on every later connection to skip the code.
     */
    val pairedKey: String? = null,
    val lastSeenMs: Long = 0,
)

/** What happens to a device that asks to start a session. */
enum class Admission { ADMIT, REFUSE, ASK }

/** The rules for the device list, kept free of Android so they can be tested. */
object DeviceRules {
    /** Devices nobody decided anything about are dropped beyond this many, the longest unseen first. */
    const val MAX_UNDECIDED = 30

    /**
     * Whether [device] (null if it was never seen) is let in. A block always
     * holds; otherwise only an untrusted device is asked about, and only if
     * the user wants to be asked. Entering the PIN is as good as being
     * allowed: UxPlay reports the pairing first ([paired] makes the device
     * trusted), then asks.
     */
    fun admission(device: KnownDevice?, askBeforeConnecting: Boolean): Admission = when {
        device?.trust == Trust.BLOCKED -> Admission.REFUSE
        !askBeforeConnecting -> Admission.ADMIT
        device?.trust == Trust.TRUSTED -> Admission.ADMIT
        else -> Admission.ASK
    }

    /**
     * Whether the key a client proved when it connected ([publicKey], null
     * when no PIN is required) belongs to [deviceId], the ID it claims.
     * Without this check, a device that paired once (even a blocked one)
     * could claim another device's ID and be treated as that device.
     */
    fun keyMatches(devices: List<KnownDevice>, deviceId: String, publicKey: String?): Boolean =
        publicKey == null || devices.any { it.deviceId == deviceId && it.pairedKey == publicKey }

    /** Records that [deviceId] asked to connect; adds it, or refreshes its name, model and time. */
    fun seen(devices: List<KnownDevice>, deviceId: String, name: String, model: String, nowMs: Long): List<KnownDevice> {
        if (deviceId.isEmpty()) return devices
        val existing = devices.firstOrNull { it.deviceId == deviceId }
        val updated = (existing ?: KnownDevice(deviceId, name, model)).copy(
            name = name.ifEmpty { existing?.name.orEmpty() },
            model = model.ifEmpty { existing?.model.orEmpty() },
            lastSeenMs = nowMs,
        )
        return prune(devices.filter { it.deviceId != deviceId } + updated)
    }

    /**
     * Records that [deviceId] paired with [publicKey]. Whoever entered the code
     * could read it off the projector, so the device becomes trusted, unless
     * the user has blocked it. A key belongs to one device only.
     */
    fun paired(devices: List<KnownDevice>, deviceId: String, publicKey: String, name: String, nowMs: Long): List<KnownDevice> {
        if (deviceId.isEmpty() || publicKey.isEmpty()) return devices
        val others = devices
            .filter { it.deviceId != deviceId }
            .map { if (it.pairedKey == publicKey) it.copy(pairedKey = null) else it }
        val existing = devices.firstOrNull { it.deviceId == deviceId }
        val updated = (existing ?: KnownDevice(deviceId, name, model = "")).copy(
            name = name.ifEmpty { existing?.name.orEmpty() },
            trust = if (existing?.trust == Trust.BLOCKED) Trust.BLOCKED else Trust.TRUSTED,
            pairedKey = publicKey,
            lastSeenMs = nowMs,
        )
        return prune(others + updated)
    }

    /**
     * Whether a device with [publicKey] has paired before. A blocked device
     * counts too: it is refused a moment later anyway, without the code
     * popping up on the projector first.
     */
    fun isPaired(devices: List<KnownDevice>, publicKey: String): Boolean =
        publicKey.isNotEmpty() && devices.any { it.pairedKey == publicKey }

    fun setTrust(devices: List<KnownDevice>, deviceId: String, trust: Trust): List<KnownDevice> =
        devices.map { if (it.deviceId == deviceId) it.copy(trust = trust) else it }

    /** Removes [deviceId] entirely: it is asked again, and enters the code again if one is required. */
    fun forget(devices: List<KnownDevice>, deviceId: String): List<KnownDevice> =
        devices.filter { it.deviceId != deviceId }

    /** Most recently seen first, as the device list shows them. */
    fun sorted(devices: List<KnownDevice>): List<KnownDevice> = devices.sortedByDescending { it.lastSeenMs }

    /** Keeps every device the user decided about or that paired, and the newest undecided ones. */
    fun prune(devices: List<KnownDevice>): List<KnownDevice> {
        val undecided = devices.filter { it.trust == Trust.NONE && it.pairedKey == null }
        if (undecided.size <= MAX_UNDECIDED) return devices
        val dropped = undecided.sortedBy { it.lastSeenMs }.take(undecided.size - MAX_UNDECIDED).toSet()
        return devices.filter { it !in dropped }
    }

    // ---- file format: a version line, then one device per line, tab-separated, each field escaped ----

    private const val HEADER = "projectair-devices 1"

    fun encode(devices: List<KnownDevice>): String = buildString {
        append(HEADER).append('\n')
        for (device in devices) {
            listOf(
                device.deviceId,
                device.name,
                device.model,
                device.trust.name,
                device.pairedKey.orEmpty(),
                device.lastSeenMs.toString(),
            ).joinTo(this, "\t") { escape(it) }
            append('\n')
        }
    }

    /** Reads what [encode] wrote; unreadable lines are skipped rather than losing the whole list. */
    fun decode(text: String): List<KnownDevice> {
        val lines = text.split('\n')
        if (lines.firstOrNull() != HEADER) return emptyList()
        return lines.drop(1).mapNotNull { line ->
            val fields = line.split('\t').map(::unescape)
            if (fields.size < 6 || fields[0].isEmpty()) return@mapNotNull null
            KnownDevice(
                deviceId = fields[0],
                name = fields[1],
                model = fields[2],
                trust = Trust.entries.firstOrNull { it.name == fields[3] } ?: Trust.NONE,
                pairedKey = fields[4].ifEmpty { null },
                lastSeenMs = fields[5].toLongOrNull() ?: 0,
            )
        }.distinctBy { it.deviceId }
    }

    private fun escape(value: String): String = buildString {
        for (c in value) {
            when (c) {
                '%' -> append("%25")
                '\t' -> append("%09")
                '\n' -> append("%0A")
                '\r' -> append("%0D")
                else -> append(c)
            }
        }
    }

    private fun unescape(value: String): String {
        if ('%' !in value) return value
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val code = if (value[i] == '%' && i + 3 <= value.length) value.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (code != null) {
                out.append(code.toChar())
                i += 3
            } else {
                out.append(value[i])
                i++
            }
        }
        return out.toString()
    }
}

/**
 * The device list, kept in memory for the UxPlay callbacks, which must answer
 * at once, and written to a file in the background after every change.
 */
class KnownDevices(private val file: File) {
    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "known-devices").apply { isDaemon = true } }
    private val _devices = MutableStateFlow(load())

    /** In no particular order; see [DeviceRules.sorted]. */
    val devices: StateFlow<List<KnownDevice>> = _devices.asStateFlow()

    fun find(deviceId: String): KnownDevice? = _devices.value.firstOrNull { it.deviceId == deviceId }

    fun isPaired(publicKey: String): Boolean = DeviceRules.isPaired(_devices.value, publicKey)

    fun keyMatches(deviceId: String, publicKey: String?): Boolean = DeviceRules.keyMatches(_devices.value, deviceId, publicKey)

    fun seen(deviceId: String, name: String, model: String) =
        update { DeviceRules.seen(it, deviceId, name, model, System.currentTimeMillis()) }

    fun paired(deviceId: String, publicKey: String, name: String) =
        update { DeviceRules.paired(it, deviceId, publicKey, name, System.currentTimeMillis()) }

    fun setTrust(deviceId: String, trust: Trust) = update { DeviceRules.setTrust(it, deviceId, trust) }

    fun forget(deviceId: String) = update { DeviceRules.forget(it, deviceId) }

    private fun update(change: (List<KnownDevice>) -> List<KnownDevice>) {
        synchronized(lock) {
            val before = _devices.value
            val after = change(before)
            if (after == before) return
            _devices.value = after
            // one writer thread keeps the writes in order, so the last one wins
            val text = DeviceRules.encode(after)
            writer.execute { save(text) }
        }
    }

    private fun load(): List<KnownDevice> {
        if (!file.exists()) return emptyList()
        return try {
            DeviceRules.decode(String(AtomicFile(file).readFully(), Charsets.UTF_8))
        } catch (e: IOException) {
            EventLog.w("could not read the device list", e)
            emptyList()
        }
    }

    private fun save(text: String) {
        val atomic = AtomicFile(file)
        val stream = try {
            atomic.startWrite()
        } catch (e: IOException) {
            EventLog.w("could not write the device list", e)
            return
        }
        try {
            stream.write(text.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (e: IOException) {
            atomic.failWrite(stream)
            EventLog.w("could not write the device list", e)
        }
    }
}
