package com.pcremote.core

import android.net.Network
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

interface WebSocketClient {
    /**
     * Opens a WebSocket to [url] over [network] (or the default one). Messages sent before it's
     * open wait for it. [onClosed] gets why, if it closes or fails to open other than by [WebSocketConnection.close].
     */
    fun open(network: Network?, url: String, token: String?, onClosed: (reason: String) -> Unit): WebSocketConnection
}

interface WebSocketConnection : AutoCloseable {
    fun send(text: String)
}

internal class OkHttpWebSockets(private val gateway: Gateway, private val settings: Settings) : WebSocketClient {
    override fun open(network: Network?, url: String, token: String?, onClosed: (String) -> Unit): WebSocketConnection {
        val http = gateway.transport(network, url).http.newBuilder()
            .connectTimeout(settings.connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .pingInterval(settings.pingSeconds, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder().url("ws://$GATEWAY${java.net.URI(url).rawPath}")
            .header("Authorization", "Bearer ${token ?: throw PairingRevoked()}").build()
        val closedByUs = AtomicBoolean(false)
        val socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (!closedByUs.get()) onClosed(reason.ifEmpty { "Disconnected" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!closedByUs.get()) onClosed(response?.let { "Server error ${it.code}" } ?: t.message ?: "Disconnected")
            }
        })
        return object : WebSocketConnection {
            override fun send(text: String) {
                socket.send(text)
            }

            override fun close() {
                closedByUs.set(true)
                socket.close(1000, null)
            }
        }
    }
}
