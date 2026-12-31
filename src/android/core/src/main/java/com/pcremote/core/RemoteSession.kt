package com.pcremote.core

import javax.net.SocketFactory

internal fun interface Connector {
    /** Finds the desktop, pairing first if needed and [mayPair]. [onStatus] can be called from any thread. */
    fun open(mayPair: Boolean, onStatus: (String) -> Unit): Tunnel
}

/**
 * A way to the approved port of [desktop]. [sockets] makes unconnected sockets that only connect to
 * 127.0.0.1 and that port, as seen from the desktop. They ignore SO_TIMEOUT, which OkHttp needs to
 * check a pooled connection: give it an empty pool. Closing the tunnel closes its connections.
 */
class Tunnel internal constructor(
    val desktop: String, val sockets: SocketFactory, private val onClose: () -> Unit,
) : AutoCloseable {
    override fun close() = onClose()
}

/** Blocking operations, not for the main thread. */
class RemoteSession internal constructor(private val connector: Connector) {
    /** The desktop last connected to by this session. */
    @Volatile var serverName: String? = null
        private set

    /** Finds the desktop, and pairs with it if needed, showing the code through [onAwaitingApproval]. */
    fun connect(onAwaitingApproval: (String) -> Unit = {}): String = open(onAwaitingApproval).use { it.desktop }

    /**
     * Runs [block] once with sockets to the desktop port, finding and pairing with the desktop first if
     * needed. Without [onStatus] it never asks to pair, for work in the background.
     */
    fun <T> withTunnel(onStatus: ((String) -> Unit)? = {}, block: (SocketFactory) -> T): T =
        open(onStatus).use { block(it.sockets) }

    /** For a connection that lasts. Call after [connect]: it never asks to pair. Close it when done. */
    fun openTunnel(): Tunnel = open(null)

    private fun open(onStatus: ((String) -> Unit)?): Tunnel =
        connector.open(onStatus != null, onStatus ?: {}).also { serverName = it.desktop }
}
