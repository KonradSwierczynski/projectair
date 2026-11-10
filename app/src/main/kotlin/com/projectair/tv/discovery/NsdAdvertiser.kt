package com.projectair.tv.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log

/** One DNS-SD service to announce on the local network. */
data class MdnsService(
    val name: String,
    val type: String,
    val port: Int,
    val txt: Map<String, String>,
)

/**
 * Announces the AirPlay services with Android's [NsdManager], which is what
 * makes the projector show up on Apple devices.
 */
class NsdAdvertiser(context: Context) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(NsdManager::class.java)
    private val registrations = mutableListOf<NsdManager.RegistrationListener>()
    private var multicastLock: WifiManager.MulticastLock? = null

    /**
     * Registers [services]. [onRegistered] reports the name each service ended
     * up with (the system renames on a conflict); [onFailed] reports an
     * NsdManager error code. Both are called on a system callback thread.
     */
    @Synchronized
    fun register(
        services: List<MdnsService>,
        onRegistered: (type: String, name: String) -> Unit,
        onFailed: (type: String, errorCode: Int) -> Unit,
    ) {
        unregister()
        acquireMulticastLock()
        for (service in services) {
            val info = NsdServiceInfo().apply {
                serviceName = service.name
                serviceType = service.type
                port = service.port
                service.txt.forEach { (key, value) -> setAttribute(key, value) }
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(registered: NsdServiceInfo) {
                    Log.i(TAG, "${service.type} registered as \"${registered.serviceName}\"")
                    onRegistered(service.type, registered.serviceName)
                }

                override fun onRegistrationFailed(failed: NsdServiceInfo, errorCode: Int) {
                    Log.e(TAG, "${service.type} registration failed: $errorCode")
                    onFailed(service.type, errorCode)
                }

                override fun onServiceUnregistered(unregistered: NsdServiceInfo) {
                    Log.i(TAG, "${service.type} unregistered")
                }

                override fun onUnregistrationFailed(failed: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "${service.type} unregistration failed: $errorCode")
                }
            }
            try {
                nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
                registrations += listener
            } catch (e: RuntimeException) {
                Log.e(TAG, "${service.type} could not be registered", e)
                onFailed(service.type, NsdManager.FAILURE_INTERNAL_ERROR)
            }
        }
    }

    @Synchronized
    fun unregister() {
        for (listener in registrations) {
            try {
                nsdManager.unregisterService(listener)
            } catch (e: IllegalArgumentException) {
                // the registration never completed
            }
        }
        registrations.clear()
        multicastLock?.let { if (it.isHeld) it.release() }
        multicastLock = null
    }

    private fun acquireMulticastLock() {
        val wifi = appContext.getSystemService(WifiManager::class.java) ?: return
        multicastLock = wifi.createMulticastLock("projectair-mdns").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    companion object {
        const val TYPE_AIRPLAY = "_airplay._tcp"
        const val TYPE_RAOP = "_raop._tcp"
        private const val TAG = "ProjectAIR"
    }
}
