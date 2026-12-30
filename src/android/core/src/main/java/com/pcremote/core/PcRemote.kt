package com.pcremote.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

internal fun verificationCode(scope: String, key: String, nonce: String): String {
    val message = "pc-remote-v1:$scope:$key:$nonce"
    val digest = MessageDigest.getInstance("SHA-256").digest(message.toByteArray())
    return (ByteBuffer.wrap(digest).int.toUInt() % 1_000_000u).toString().padStart(6, '0')
}

/** HTTPS is only for discovery and enrollment. Granted requests must use the tunnel. */
internal class ConnectionManager(
    private val enrollment: HttpClient,
    private val locator: ServerLocator,
    val store: PairingStore,
    private val deviceName: String,
    private val settings: Settings,
    val scope: String,
    private val publicKey: () -> String,
    val gateway: HttpClient,
) {
    fun connect(
        lease: LocalNetwork.Lease,
        onStatus: (String) -> Unit = {},
        saved: String? = store.server?.url,
        approve: ((String) -> Unit)?,
    ): Server {
        val network = lease.network
        val previous = saved?.let { runCatching { URI(it).host }.getOrNull() }
        val server = previous?.let { locator.probe(network, it) } ?: run {
            onStatus("Searching the network…")
            try {
                locator.find(network, lease.subnetHosts())
            } catch (_: NotOnLanException) {
                throw IOException("Connect to your home Wi-Fi first")
            } ?: throw IOException("No PC Remote server found on this Wi-Fi")
        }

        val token = store.token
        if (token != null && store.hostKey != null) {
            val status = try {
                gateway.request(network, "GET", server.url + "/status", token = token,
                    connectTimeoutMs = settings.connectTimeoutMs, readTimeoutMs = settings.readTimeoutMs)
            } catch (_: PairingRevoked) {
                null
            }
            if (status != null && status.code != HttpResponse.UNAUTHORIZED) {
                if (!status.ok) throw IOException(status.detail)
                store.save(server, token, checkNotNull(store.hostKey))
                return server
            }
            store.clearToken()
        }

        if (approve == null) throw PairingRevoked()
        val key = publicKey()
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") {
            (it.toInt() and 255).toString(16).padStart(2, '0')
        }
        val code = verificationCode(scope, key, nonce)
        val access = scope
        approve("Verify on ${server.name}\n$access · $code")
        val name = deviceName.replace(Regex("[^A-Za-z0-9 _().-]"), " ").trim().take(80).ifBlank { "Android" }
        val reply = enrollment.request(network, "POST", server.url + "/pair",
            body = JSONObject().put("scope", scope).put("key", key).put("nonce", nonce).put("name", name),
            connectTimeoutMs = settings.connectTimeoutMs, readTimeoutMs = settings.pairReadTimeoutMs)
        if (!reply.ok) throw IOException(reply.detail)
        val host = reply.json.getString("host")
        val issued = reply.json.getString("token")
        if (!host.matches(HOST_KEY) || !issued.matches(Regex("[A-Za-z0-9_-]{43}"))) {
            throw IOException("Invalid PC Remote pairing response")
        }
        store.save(server, issued, host)
        return server
    }
}

internal val HOST_KEY = Regex("[A-Za-z0-9+/]{139}=")

private class WifiSockets(private val network: Network) : com.jcraft.jsch.SocketFactory {
    override fun createSocket(host: String, port: Int): Socket {
        val address = network.getAllByName(host).firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?: throw IOException("PC Remote needs a local Wi-Fi address")
        val socket = network.socketFactory.createSocket()
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(address, port), 10000)
            return socket
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }
    override fun getInputStream(socket: Socket) = socket.getInputStream()
    override fun getOutputStream(socket: Socket) = socket.getOutputStream()
}

internal class Gateway(private val store: PairingStore) : HttpClient {
    private var shared: Pair<Triple<Network, String, String>, SshTransport>? = null

    @Synchronized fun transport(network: Network?, url: String): SshTransport {
        val wifi = network ?: throw IOException("Connect to Wi-Fi first")
        val host = URI(url).host ?: throw IOException("Missing PC Remote address")
        val pin = store.hostKey ?: throw PairingRevoked()
        val id = Triple(wifi, host, pin)
        shared?.takeIf { it.first == id }?.let { return it.second }
        return SshTransport(host, pin, PhoneKey.identity, WifiSockets(wifi)).also { shared = id to it }
    }

    fun execute(network: Network?, url: String, path: String, method: String, body: JSONObject?,
                timeout: Int, token: String?, connectTimeout: Int = 10000): Response {
        val request = Request.Builder().url("http://$GATEWAY$path")
            .header("Authorization", "Bearer ${token ?: throw PairingRevoked()}")
            .method(method, body?.toString()?.toRequestBody("application/json".toMediaType()))
            .build()
        return transport(network, url).http.newBuilder()
            .connectTimeout(connectTimeout.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeout.toLong(), TimeUnit.MILLISECONDS)
            .build().newCall(request).execute()
    }

    override fun request(network: Network?, method: String, url: String, body: JSONObject?, token: String?,
                         connectTimeoutMs: Int, readTimeoutMs: Int): HttpResponse =
        execute(network, url, URI(url).rawPath, method, body, readTimeoutMs, token, connectTimeoutMs).use {
            val raw = it.body!!.string()
            HttpResponse(it.code, runCatching { JSONObject(raw) }.getOrDefault(JSONObject()))
        }
}

/** A client for one desktop service. */
class PcRemote private constructor(context: Context, private val scope: String, settings: Settings) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val pinned = PinnedHttpClient(PinnedTls.bundled(context))
    private val store = PrefsPairingStore(context.getSharedPreferences("pc_remote_ssh_$scope", Context.MODE_PRIVATE))
    private val gateway = Gateway(store)
    private val connections = ConnectionManager(
        pinned, ServerFinder(pinned, settings, nearby = { nearbyPc(context, settings.port) }),
        store, "${Build.MANUFACTURER} ${Build.MODEL}", settings, scope, { PhoneKey.identity.encoded }, gateway,
    )
    private val lan = WifiNetwork(cm, settings)

    val session = RemoteSession(connections, lan, OkHttpWebSockets(gateway, settings), settings)

    fun wifi(): Network = cm.allNetworks.firstOrNull {
        cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    } ?: throw IOException("Connect to Wi-Fi to reach PC Remote.")

    fun connect(saved: String, approve: ((String) -> Unit)?): Server =
        lan.acquire().use { lease ->
            if (lease.network == null) throw IOException("Connect to Wi-Fi first")
            connections.connect(lease, saved = saved.ifBlank { store.server?.url }, approve = approve)
        }

    fun request(base: String, path: String, method: String, body: JSONObject?, timeout: Int): Response {
        require(path.startsWith("/"))
        return gateway.execute(wifi(), base, "/proxy/$scope$path", method, body, timeout, store.token)
    }

    fun socketUri(path: String) = URI("ws://$GATEWAY/proxy/$scope$path")
    fun openChannel(base: String): Socket = gateway.transport(wifi(), base).openChannel()
    fun authHeaders() = mapOf("Authorization" to "Bearer ${store.token ?: throw PairingRevoked()}")

    companion object {
        private val services = mutableMapOf<String, PcRemote>()

        @Synchronized
        fun forService(context: Context, service: String): PcRemote {
            require(service.matches(Regex("[a-z][a-z0-9-]*")))
            return services.getOrPut(service) { PcRemote(context.applicationContext, service, Settings()) }
        }
    }
}
