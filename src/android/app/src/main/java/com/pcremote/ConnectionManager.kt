package com.pcremote

import android.net.Network
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom

internal fun verificationCode(ports: Collection<Int>, key: String, nonce: String): String {
    val message = "pc-remote-v2:${ports.joinToString(",")}:$key:$nonce"
    val digest = MessageDigest.getInstance("SHA-256").digest(message.toByteArray())
    return (ByteBuffer.wrap(digest).int.toUInt() % 1_000_000u).toString().padStart(6, '0')
}

/** A paired desktop, reached over SSH. */
interface Desktop {
    val connected: Boolean
    fun open(port: Int): Channel
}

fun interface Tunnels {
    /** The desktop at [server], authenticated. Throws [PairingNeeded] if it refuses this device's key. */
    fun to(network: Network?, server: Server, hostKey: String): Desktop
}

class Connection(val server: Server, val desktop: Desktop)

/** HTTPS is only for discovery and pairing. Everything else goes through SSH. */
class ConnectionManager(
    private val http: HttpClient,
    private val locator: ServerLocator,
    private val store: PairingStore,
    private val deviceName: String,
    private val settings: Settings,
    /** The ports this device's apps need, which a pairing asks for. */
    private val ports: () -> Set<Int>,
    private val publicKey: () -> String,
    private val tunnels: Tunnels,
) {
    private var last: Connection? = null
    private var lastNetwork: Network? = null

    /** The desktop, for [port] if there's one. Pairs, showing the code in [onStatus], only if [mayPair]. */
    @Synchronized fun connect(
        lease: LocalNetwork.Lease, port: Int?, mayPair: Boolean, onStatus: (String) -> Unit = {},
    ): Connection {
        val network = lease.network
        val approved = store.pairing?.takeIf { port == null || port in it.ports }
        if (approved == null && !mayPair) throw PairingNeeded()
        if (approved != null) last?.takeIf { lastNetwork == network && it.desktop.connected }?.let { return it }

        val server = locate(lease, onStatus)
        if (approved != null) {
            try {
                return open(network, server, approved.hostKey, approved.ports)
            } catch (needed: PairingNeeded) {
                if (!mayPair) throw needed
            }
        }
        return pair(network, server, onStatus)
    }

    /** Asks the desktop to approve the ports the apps need now, in place of those it approved before. */
    @Synchronized fun pair(lease: LocalNetwork.Lease, onStatus: (String) -> Unit): Connection =
        pair(lease.network, locate(lease, onStatus), onStatus)

    private fun locate(lease: LocalNetwork.Lease, onStatus: (String) -> Unit): Server {
        val network = lease.network
        val previous = store.pairing?.let { runCatching { URI(it.server.url).host }.getOrNull() }
        previous?.let { locator.probe(network, it) }?.let { return it }
        onStatus("Searching the network…")
        return try {
            locator.find(network, lease.subnetHosts())
        } catch (_: NotOnLanException) {
            throw IOException("Connect to your home Wi-Fi first")
        } ?: throw IOException("No PC Remote desktop found on this Wi-Fi")
    }

    private fun open(network: Network?, server: Server, hostKey: String, ports: Set<Int>): Connection {
        val connection = Connection(server, tunnels.to(network, server, hostKey))
        store.pairing = Pairing(server, hostKey, ports)
        last = connection
        lastNetwork = network
        return connection
    }

    private fun pair(network: Network?, server: Server, onStatus: (String) -> Unit): Connection {
        val wanted = ports().toSortedSet()
        if (wanted.isEmpty()) throw IOException("No app is turned on in PC Remote")
        val key = publicKey()
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        onStatus("Verify on ${server.name}\n${verificationCode(wanted, key, nonce)}")
        val name = deviceName.replace(Regex("[^A-Za-z0-9 _().-]"), " ").trim().take(80).ifBlank { "Android" }
        val reply = http.request(network, "POST", server.url + "/pair",
            body = JSONObject().put("ports", JSONArray(wanted)).put("key", key).put("nonce", nonce).put("name", name),
            connectTimeoutMs = settings.connectTimeoutMs, readTimeoutMs = settings.pairReadTimeoutMs)
        if (!reply.ok) throw IOException(reply.detail)
        val host = reply.json.optString("host")
        if (!host.matches(HOST_KEY)) throw IOException("Invalid PC Remote pairing response")
        return open(network, server, host, wanted)
    }
}
