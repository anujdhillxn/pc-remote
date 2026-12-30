package com.pcremote.core

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Identity
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory

private const val CONNECT_MS = 10000
private const val PORT = 8771
internal const val GATEWAY = "127.0.0.1:8771"

internal class PairingRevoked : IOException("PC Remote access revoked. Reconnect to pair again.")

/** HTTP and Live use independent direct-tcpip channels. No listening port on the phone. */
internal class SshTransport(
    private val host: String,
    private val pinnedKey: String,
    private val identity: Identity,
    private val network: com.jcraft.jsch.SocketFactory? = null,
    private val port: Int = 2222,
) : SocketFactory() {
    private var session: Session? = null
    private var channels = 0
    private var idle: ScheduledFuture<*>? = null

    val http = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .socketFactory(this)
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    private fun connect(): Session {
        val ssh = JSch()
        require(pinnedKey.matches(HOST_KEY)) { "Invalid SSH host identity" }
        ssh.setKnownHosts("pc-remote ecdsa-sha2-nistp256 $pinnedKey\n".byteInputStream())
        ssh.addIdentity(identity, null)
        val s = ssh.getSession("pc-remote", host, port)
        s.hostKeyAlias = "pc-remote"
        s.setConfig("StrictHostKeyChecking", "yes")
        s.setConfig("server_host_key", "ecdsa-sha2-nistp256")
        s.setConfig("PreferredAuthentications", "publickey")
        s.setConfig("PubkeyAcceptedAlgorithms", "rsa-sha2-512,rsa-sha2-256")
        s.setConfig("max_input_buffer_size", "1048576")
        if (network != null) s.setSocketFactory(network)
        s.serverAliveInterval = 15000
        try {
            s.connect(CONNECT_MS)
            return s
        } catch (e: JSchException) {
            val key = s.hostKey?.key
            s.disconnect()
            if (key != null && key != pinnedKey) throw IOException("SSH host key changed for $host. Connection blocked.", e)
            if (e.message?.contains("Auth fail") == true) {
                throw PairingRevoked()
            }
            throw IOException("SSH to $host failed: ${e.message}", e)
        }
    }

    @Synchronized private fun acquire(): Session {
        idle?.cancel(false)
        val connected = session?.takeIf { it.isConnected } ?: connect().also { session = it }
        channels++
        return connected
    }

    @Synchronized private fun release() {
        if (--channels == 0) idle = timer.schedule({
            synchronized(this) {
                if (channels == 0) {
                    session?.disconnect()
                    session = null
                }
            }
        }, 15, TimeUnit.SECONDS)
    }

    fun openChannel() = createSocket().apply { connect(InetSocketAddress("127.0.0.1", PORT), CONNECT_MS) }

    override fun createSocket(): Socket = object : Socket() {
        private val retired = AtomicBoolean()
        private var channel: ChannelDirectTCPIP? = null
        private lateinit var input: InputStream
        private lateinit var output: OutputStream

        @Synchronized override fun connect(endpoint: SocketAddress, timeout: Int) {
            require(endpoint is InetSocketAddress && endpoint.address?.hostAddress == "127.0.0.1" && endpoint.port == PORT)
            check(!retired.get() && channel == null)
            val ssh = acquire()
            try {
                val tcp = ssh.openChannel("direct-tcpip") as ChannelDirectTCPIP
                channel = tcp
                tcp.setHost("127.0.0.1")
                tcp.setPort(PORT)
                input = tcp.inputStream
                // OkHttp emits a frame without calling flush. JSch buffers writes,
                // so flush each emitted chunk for low-latency streams.
                val stream = tcp.outputStream
                output = object : OutputStream() {
                    override fun write(b: Int) {
                        stream.write(b)
                        stream.flush()
                    }
                    override fun write(bytes: ByteArray, offset: Int, count: Int) {
                        stream.write(bytes, offset, count)
                        stream.flush()
                    }
                    override fun close() = stream.close()
                }
                tcp.connect(timeout)
            } catch (e: Exception) {
                channel?.disconnect()
                channel = null
                release()
                throw IOException("Cannot reach PC Remote on $host. Check port 8771 and SSH forwarding.", e)
            }
        }

        override fun getInputStream() = input
        override fun getOutputStream() = output
        // These are SSH streams; socket options belong on the underlying Wi-Fi socket.
        override fun setTcpNoDelay(on: Boolean) = Unit
        override fun setSoTimeout(timeout: Int) = Unit
        override fun isConnected() = channel?.isConnected == true
        @Synchronized override fun close() {
            if (!retired.compareAndSet(false, true)) return
            super.close()
            channel?.let { it.disconnect(); release() }
        }
    }

    override fun createSocket(host: String, port: Int) = unsupported()
    override fun createSocket(address: InetAddress, port: Int) = unsupported()
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) = unsupported()
    override fun createSocket(address: InetAddress, port: Int, local: InetAddress, localPort: Int) = unsupported()
    private fun unsupported(): Socket = throw IOException("Use the PC Remote SSH channel")

    companion object {
        private val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "ssh-idle").apply { isDaemon = true } }
    }
}
