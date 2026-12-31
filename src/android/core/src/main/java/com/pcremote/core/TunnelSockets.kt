package com.pcremote.core

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import javax.net.SocketFactory

/** Sockets whose connections to 127.0.0.1:[port] are what [open] returns. */
internal class TunnelSockets(private val port: Int, private val open: () -> ParcelFileDescriptor) : SocketFactory() {
    override fun createSocket(): Socket = object : Socket() {
        private var pipe: ParcelFileDescriptor? = null
        private var closed = false

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            require(endpoint is InetSocketAddress && endpoint.address?.hostAddress == "127.0.0.1" && endpoint.port == port)
            val opened = open()
            synchronized(this) {
                if (closed) {
                    opened.close()
                    throw SocketException("Socket closed")
                }
                pipe = opened
            }
        }

        private fun connected() = synchronized(this) { pipe } ?: throw SocketException("Socket is not connected")

        override fun getInputStream(): InputStream = FileInputStream(connected().fileDescriptor)
        override fun getOutputStream(): OutputStream = FileOutputStream(connected().fileDescriptor)
        override fun isConnected() = synchronized(this) { pipe != null }
        override fun isClosed() = synchronized(this) { closed }
        override fun getInetAddress(): InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        override fun getPort() = this@TunnelSockets.port
        // Options belong on PC Remote's Wi-Fi socket.
        override fun setTcpNoDelay(on: Boolean) = Unit
        override fun setSoTimeout(timeout: Int) = Unit
        override fun getSoTimeout() = 0

        override fun close() = synchronized(this) {
            if (closed) return
            closed = true
            pipe?.let {
                // Closing alone doesn't wake a thread that's reading.
                try { Os.shutdown(it.fileDescriptor, OsConstants.SHUT_RDWR) } catch (_: ErrnoException) {}
                it.close()
            }
            Unit
        }
    }

    override fun createSocket(host: String, port: Int) = unsupported()
    override fun createSocket(address: InetAddress, port: Int) = unsupported()
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) = unsupported()
    override fun createSocket(address: InetAddress, port: Int, local: InetAddress, localPort: Int) = unsupported()
    private fun unsupported(): Socket = throw IOException("Use createSocket() and connect")
}
