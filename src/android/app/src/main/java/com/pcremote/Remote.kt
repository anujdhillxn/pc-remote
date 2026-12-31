package com.pcremote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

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

/** What the service and the screen share. */
class Remote private constructor(context: Context) {
    val clients = Clients(context)
    val store: PairingStore = PrefsPairingStore(context.getSharedPreferences("pairing", Context.MODE_PRIVATE))
    private val settings = Settings()
    val lan: LocalNetwork = WifiNetwork(context.getSystemService(ConnectivityManager::class.java), settings)
    val connections = run {
        val pinned = PinnedHttpClient(PinnedTls.bundled(context))
        ConnectionManager(
            pinned, ServerFinder(pinned, settings, nearby = { nearbyPc(context, settings.port) }),
            store, "${Build.MANUFACTURER} ${Build.MODEL}", settings, clients::ports, { PhoneKey.identity.encoded },
            { network, server, hostKey ->
                val wifi = WifiSockets(network ?: throw IOException("Connect to Wi-Fi first"))
                SshTransport(URI(server.url).host, hostKey, PhoneKey.identity, wifi).apply { authenticate() }
            },
        )
    }

    companion object {
        private var instance: Remote? = null

        @Synchronized fun get(context: Context) =
            instance ?: Remote(context.applicationContext).also { instance = it }
    }
}
