package com.projectair.tv.discovery

import java.io.IOException
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.Socket

/** What the projector's remote can ask the sender to do. */
enum class RemoteCommand(val path: String) {
    PLAY_PAUSE("playpause"),
    PAUSE("pause"),
    NEXT("nextitem"),
    PREVIOUS("previtem"),
}

/**
 * DACP, the protocol a receiver uses to control the sender: a plain HTTP
 * GET of `/ctrl-int/1/<command>` on the port the sender announces under
 * `_dacp._tcp`, with the `Active-Remote` value it sent in its own requests
 * as the only credential. The sender answers 204 No Content.
 *
 * A raw socket rather than HttpURLConnection: the platform refuses
 * cleartext HTTP for apps targeting API 28 and later, and opening it for
 * the whole app for this one request would be the wrong trade.
 */
object Dacp {
    /** The DNS-SD service name a sender with [dacpId] announces. */
    fun serviceName(dacpId: String): String = "iTunes_Ctrl_$dacpId"

    /** The request for [command], to the sender at [host] (an address literal) and [port]. */
    fun request(command: RemoteCommand, host: String, port: Int, activeRemote: String): String {
        val hostHeader = if (':' in host) "[$host]:$port" else "$host:$port"
        return "GET /ctrl-int/1/${command.path} HTTP/1.1\r\n" +
            "Host: $hostHeader\r\n" +
            "Active-Remote: $activeRemote\r\n" +
            "Connection: close\r\n" +
            "\r\n"
    }

    /** The status code of an HTTP status line, or null if it is not one. */
    fun statusCode(statusLine: String): Int? {
        val parts = statusLine.trim().split(' ')
        if (parts.size < 2 || !parts[0].startsWith("HTTP/")) return null
        return parts[1].toIntOrNull()
    }

    /**
     * Sends [command] and returns the status code, or null if the sender
     * could not be reached or gave no answer. Blocks for up to two timeouts.
     */
    fun send(endpoint: DacpEndpoint, activeRemote: String, command: RemoteCommand): Int? {
        val address = endpoint.address
        // the scope of a link-local IPv6 address is not part of the Host header
        val host = (if (address is Inet6Address) address.hostAddress?.substringBefore('%') else address.hostAddress)
            ?: return null
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(address, endpoint.port), TIMEOUT_MS)
                socket.soTimeout = TIMEOUT_MS
                socket.getOutputStream().apply {
                    write(request(command, host, endpoint.port, activeRemote).toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val line = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine() ?: return null
                statusCode(line)
            }
        } catch (e: IOException) {
            null
        }
    }

    private const val TIMEOUT_MS = 1500
}
