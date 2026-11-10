package com.projectair.tv.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import com.projectair.tv.diagnostics.EventLog
import java.net.InetAddress

/** Where a sender's remote-control (DACP) server listens. */
data class DacpEndpoint(val address: InetAddress, val port: Int)

/**
 * Finds the remote-control server of the device that streams to us. A
 * sender that allows remote control announces `_dacp._tcp` as
 * `iTunes_Ctrl_<DACP-ID>`, the DACP-ID it sent in its requests; the port
 * is only known from that announcement.
 *
 * Callbacks arrive on a system thread. At most one search runs.
 */
class DacpBrowser(context: Context) {
    private val nsdManager = context.applicationContext.getSystemService(NsdManager::class.java)

    private var discovery: NsdManager.DiscoveryListener? = null

    /** Only schedules the next resolve attempt; resolving itself does not block. */
    private val retryHandler = Handler(Looper.getMainLooper())

    /** Bumped by every [start] and [stop]; callbacks of an older search are ignored. */
    @Volatile
    private var generation = 0

    /**
     * Looks for the sender with [dacpId]. [onFound] reports where it
     * listens (again if it moves); [onLost] that its announcement went away.
     */
    @Synchronized
    fun start(dacpId: String, onFound: (DacpEndpoint) -> Unit, onLost: () -> Unit) {
        stop()
        val mine = ++generation
        val wanted = Dacp.serviceName(dacpId)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                EventLog.i("looking for the sender's remote control ($wanted)")
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (mine != generation || !service.serviceName.equals(wanted, ignoreCase = true)) return
                resolve(service, mine, onFound, attempt = 1)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                if (mine != generation || !service.serviceName.equals(wanted, ignoreCase = true)) return
                EventLog.i("the sender's remote control went away")
                onLost()
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                EventLog.w("could not look for the sender's remote control: $errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        try {
            nsdManager.discoverServices(TYPE_DACP, NsdManager.PROTOCOL_DNS_SD, listener)
            discovery = listener
        } catch (e: RuntimeException) {
            EventLog.e("could not look for the sender's remote control", e)
        }
    }

    @Synchronized
    fun stop() {
        generation++
        val listener = discovery ?: return
        discovery = null
        try {
            nsdManager.stopServiceDiscovery(listener)
        } catch (e: IllegalArgumentException) {
            // the search never started
        }
    }

    @Suppress("DEPRECATION") // its replacement needs API 34; this one still works there
    private fun resolve(service: NsdServiceInfo, mine: Int, onFound: (DacpEndpoint) -> Unit, attempt: Int) {
        val listener = object : NsdManager.ResolveListener {
            override fun onServiceResolved(resolved: NsdServiceInfo) {
                if (mine != generation) return
                val host = resolved.host
                if (host == null || resolved.port <= 0) {
                    EventLog.w("the sender's remote control has no address")
                    return
                }
                EventLog.i("the sender's remote control listens on ${host.hostAddress} port ${resolved.port}")
                onFound(DacpEndpoint(host, resolved.port))
            }

            override fun onResolveFailed(failed: NsdServiceInfo, errorCode: Int) {
                if (mine != generation) return
                // before Android 14 only one resolve may run at a time in the whole app
                if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && attempt < MAX_RESOLVE_ATTEMPTS) {
                    retryHandler.postDelayed({
                        if (mine == generation) resolve(service, mine, onFound, attempt + 1)
                    }, RESOLVE_RETRY_MS)
                } else {
                    EventLog.w("could not find the address of the sender's remote control: $errorCode")
                }
            }
        }
        try {
            nsdManager.resolveService(service, listener)
        } catch (e: RuntimeException) {
            EventLog.e("could not find the address of the sender's remote control", e)
        }
    }

    private companion object {
        const val TYPE_DACP = "_dacp._tcp"
        const val MAX_RESOLVE_ATTEMPTS = 5
        const val RESOLVE_RETRY_MS = 300L
    }
}
