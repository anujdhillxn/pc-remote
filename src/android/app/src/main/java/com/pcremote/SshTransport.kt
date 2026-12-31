package com.pcremote

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Identity
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

private const val CONNECT_MS = 10000
private const val IDLE_MS = 15000L
internal val HOST_KEY = Regex("[A-Za-z0-9+/]{139}=")

class PairingNeeded : IOException("Open PC Remote and pair with your PC first.")

/** One SSH connection to a desktop, shared by its channels and closed when idle. */
internal class SshTransport(
    private val host: String,
    private val pinnedKey: String,
    private val identity: Identity,
    private val network: com.jcraft.jsch.SocketFactory? = null,
    private val sshPort: Int = 2222,
) : Desktop {
    private var session: Session? = null
    private var channels = 0
    private var idle: ScheduledFuture<*>? = null
    private var idleSince = 0L

    private fun connect(): Session {
        val ssh = JSch()
        require(pinnedKey.matches(HOST_KEY)) { "Invalid SSH host identity" }
        ssh.setKnownHosts("pc-remote ecdsa-sha2-nistp256 $pinnedKey\n".byteInputStream())
        ssh.addIdentity(identity, null)
        val s = ssh.getSession("pc-remote", host, sshPort)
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
            if (e.message?.contains("Auth fail") == true) throw PairingNeeded()
            throw IOException("SSH to $host failed: ${e.message}", e)
        }
    }

    /** The connection, unless it's gone or sat idle while Android had the app frozen. */
    private fun live() = session?.takeIf {
        it.isConnected && (channels > 0 || System.currentTimeMillis() - idleSince < IDLE_MS)
    }

    @get:Synchronized override val connected get() = live() != null

    @Synchronized private fun acquire(): Session {
        idle?.cancel(false)
        val connected = live() ?: run {
            session?.disconnect()
            connect().also { session = it }
        }
        channels++
        return connected
    }

    @Synchronized private fun release() {
        if (--channels > 0) return
        idleSince = System.currentTimeMillis()
        idle = timer.schedule({
            synchronized(this) {
                if (channels == 0) {
                    session?.disconnect()
                    session = null
                }
            }
        }, IDLE_MS, TimeUnit.MILLISECONDS)
    }

    /** Connects now if needed, so a refused key is known before a channel is used. */
    fun authenticate() {
        acquire()
        release()
    }

    override fun open(port: Int): Channel {
        val tcp = acquire().let { ssh ->
            try {
                ssh.openChannel("direct-tcpip") as ChannelDirectTCPIP
            } catch (e: JSchException) {
                release()
                throw IOException("Lost the connection to $host. Try again.", e)
            }
        }
        tcp.setHost("127.0.0.1")
        tcp.setPort(port)
        val input = tcp.inputStream
        val output = tcp.outputStream
        try {
            tcp.connect(CONNECT_MS)
        } catch (e: JSchException) {
            tcp.disconnect()
            release()
            throw IOException("Nothing answers on port $port of your PC.", e)
        }
        return object : Channel(input, output) {
            private var closed = false
            override fun close() {
                synchronized(this) {
                    if (closed) return
                    closed = true
                }
                tcp.disconnect()
                release()
            }
        }
    }

    private companion object {
        val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "ssh-idle").apply { isDaemon = true } }
    }
}

/** A connection to one port. JSch buffers [output]: flush each chunk. */
abstract class Channel(val input: InputStream, val output: OutputStream) : Closeable
