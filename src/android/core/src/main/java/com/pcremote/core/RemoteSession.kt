package com.pcremote.core

import org.json.JSONObject
import java.io.IOException

/** Blocking operations. Only a foreground connection can ask to pair. */
class RemoteSession internal constructor(
    private val connections: ConnectionManager,
    private val localNetwork: LocalNetwork,
    private val webSockets: WebSocketClient,
    private val settings: Settings,
) {
    private val store get() = connections.store
    val serverName: String? get() = store.server?.name

    fun connect(onAwaitingApproval: (String) -> Unit = {}): String =
        localNetwork.acquire().use { connections.connect(it, approve = onAwaitingApproval).name }

    private fun endpoint(server: Server, path: String): String {
        require(path.startsWith("/"))
        return "${server.url}/proxy/${connections.scope}$path"
    }

    fun post(path: String, body: JSONObject, timeoutMs: Int, onStatus: (String) -> Unit = {}): JSONObject =
        localNetwork.acquire().use { lease ->
            fun send(): HttpResponse {
                val server = connections.connect(lease, onStatus, approve = onStatus)
                return connections.gateway.request(
                    lease.network, "POST", endpoint(server, path), body, store.token,
                    settings.connectTimeoutMs, timeoutMs,
                )
            }
            var res = send()
            if (res.code == HttpResponse.UNAUTHORIZED) {
                store.clearToken()
                res = send()
            }
            if (!res.ok) throw IOException(res.detail)
            res.json
        }

    /** Call after connect. The socket owns the Wi-Fi lease until close. */
    fun openSocket(path: String, onClosed: (String) -> Unit): WebSocketConnection {
        val lease = localNetwork.acquire()
        try {
            val server = connections.connect(lease, approve = null)
            val url = endpoint(server, path).replaceFirst("https://", "wss://")
            val socket = webSockets.open(lease.network, url, store.token, onClosed)
            return object : WebSocketConnection by socket {
                override fun close() {
                    try { socket.close() } finally { lease.close() }
                }
            }
        } catch (e: Exception) {
            lease.close()
            throw e
        }
    }
}
