package com.igbot.mobile

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory

/**
 * Minimal RFC 6455 WebSocket client running over an externally supplied Socket
 * (so Android can bind directly to the Wi-Fi Network without third-party dependencies).
 */
class MonitorSocket(
    private val uri: URI,
    private val openSocket: (host: String, port: Int, tls: Boolean) -> Socket,
    private val onOpen: () -> Unit,
    private val onMessage: (String) -> Unit,
    private val onClosed: (code: Int, reason: String) -> Unit,
    private val onError: (Throwable) -> Unit,
    private val headers: Map<String, String> = emptyMap(),
) {
    private val closed = AtomicBoolean(false)
    private val random = SecureRandom()
    private val writer = Executors.newSingleThreadExecutor()
    private val writeLock = Any()
    @Volatile private var socket: Socket? = null
    @Volatile private var out: OutputStream? = null

    fun start() {
        Thread({ runLoop() }, "igbot-monitor-ws").start()
    }

    fun send(text: String) {
        if (closed.get()) return
        writer.execute {
            val stream = out ?: return@execute
            if (closed.get()) return@execute
            runCatching {
                synchronized(writeLock) {
                    writeFrame(stream, 0x1, text.toByteArray(Charsets.UTF_8), random)
                }
            }
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        val s = socket
        val stream = out
        writer.execute {
            runCatching {
                if (stream != null) synchronized(writeLock) { writeFrame(stream, 0x8, byteArrayOf(0x03, 0xE8.toByte()), random) }
            }
            runCatching { s?.close() }
        }
        writer.shutdown()
        runCatching { s?.close() }
    }

    private fun runLoop() {
        try {
            val tls = uri.scheme == "wss" || uri.scheme == "https"
            val host = uri.host ?: error("Missing WebSocket host")
            val port = if (uri.port > 0) uri.port else if (tls) 443 else 80
            val path = buildString {
                append(uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
                if (!uri.rawQuery.isNullOrEmpty()) append("?").append(uri.rawQuery)
            }
            val s = openSocket(host, port, tls)
            socket = s
            s.tcpNoDelay = true
            s.soTimeout = 0

            val input = BufferedInputStream(s.getInputStream(), 32 * 1024)
            val output = BufferedOutputStream(s.getOutputStream(), 8 * 1024)
            out = output

            val keyBytes = ByteArray(16).also { random.nextBytes(it) }
            val key = Base64.getEncoder().encodeToString(keyBytes)
            val hostHeader = if ((tls && port == 443) || (!tls && port == 80)) host else "$host:$port"
            val extraHeaders = headers.entries.joinToString("") { (k, v) -> "$k: $v\r\n" }
            val req = "GET $path HTTP/1.1\r\n" +
                "Host: $hostHeader\r\n" +
                extraHeaders +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
            output.write(req.toByteArray(Charsets.US_ASCII))
            output.flush()

            val status = readHeaderLine(input)
            check(status.startsWith("HTTP/1.1 101") || status.startsWith("HTTP/1.0 101")) {
                "Live view handshake failed: $status"
            }
            var acceptHeader: String? = null
            while (true) {
                val line = readHeaderLine(input)
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0 && line.substring(0, colon).trim().equals("Sec-WebSocket-Accept", ignoreCase = true)) {
                    acceptHeader = line.substring(colon + 1).trim()
                }
            }
            check(acceptHeader == expectedAccept(key)) { "Invalid WebSocket accept header" }
            if (closed.get()) return
            onOpen()

            var fragmented: ByteArrayOutputStream? = null
            while (!closed.get()) {
                val frame = readFrame(input) ?: break
                when (frame.opcode) {
                    0x1 -> { // text
                        if (frame.fin) {
                            onMessage(String(frame.payload, Charsets.UTF_8))
                        } else {
                            fragmented = ByteArrayOutputStream().apply { write(frame.payload) }
                        }
                    }
                    0x0 -> { // continuation
                        val buf = fragmented ?: continue
                        buf.write(frame.payload)
                        if (frame.fin) {
                            fragmented = null
                            onMessage(String(buf.toByteArray(), Charsets.UTF_8))
                        }
                    }
                    0x9 -> { // ping -> pong
                        writer.execute {
                            runCatching {
                                synchronized(writeLock) { writeFrame(output, 0xA, frame.payload, random) }
                            }
                        }
                    }
                    0x8 -> { // close
                        val code = if (frame.payload.size >= 2) {
                            ((frame.payload[0].toInt() and 0xFF) shl 8) or (frame.payload[1].toInt() and 0xFF)
                        } else 1000
                        val reason = if (frame.payload.size > 2) {
                            String(frame.payload, 2, frame.payload.size - 2, Charsets.UTF_8)
                        } else ""
                        if (closed.compareAndSet(false, true)) {
                            runCatching { synchronized(writeLock) { writeFrame(output, 0x8, frame.payload, random) } }
                            onClosed(code, reason)
                        }
                        break
                    }
                    0xA -> {} // pong
                }
            }
            if (closed.compareAndSet(false, true)) onClosed(1006, "Connection closed")
        } catch (t: Throwable) {
            if (closed.compareAndSet(false, true)) onError(t)
        } finally {
            runCatching { socket?.close() }
            writer.shutdown()
        }
    }

    companion object {
        private const val MAX_FRAME_BYTES = 16 * 1024 * 1024

        data class Frame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

        fun expectedAccept(key: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
            return Base64.getEncoder().encodeToString(sha1)
        }

        fun wrapTls(raw: Socket, host: String, port: Int, sslFactory: SSLSocketFactory? = null): Socket =
            (sslFactory ?: (SSLSocketFactory.getDefault() as SSLSocketFactory)).createSocket(raw, host, port, true)

        fun writeFrame(out: OutputStream, opcode: Int, payload: ByteArray, random: SecureRandom) {
            out.write(0x80 or (opcode and 0x0F))
            val len = payload.size
            when {
                len <= 125 -> out.write(0x80 or len)
                len <= 65535 -> {
                    out.write(0x80 or 126)
                    out.write((len shr 8) and 0xFF)
                    out.write(len and 0xFF)
                }
                else -> {
                    out.write(0x80 or 127)
                    val l = len.toLong()
                    for (shift in 56 downTo 0 step 8) out.write(((l shr shift) and 0xFF).toInt())
                }
            }
            val mask = ByteArray(4).also { random.nextBytes(it) }
            out.write(mask)
            val masked = ByteArray(len)
            for (i in 0 until len) masked[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            out.write(masked)
            out.flush()
        }

        fun readFrame(input: InputStream): Frame? {
            val b0 = input.read()
            if (b0 < 0) return null
            val b1 = input.read()
            if (b1 < 0) return null
            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                val h = readByte(input)
                val l = readByte(input)
                len = ((h shl 8) or l).toLong()
            } else if (len == 127L) {
                len = 0
                for (i in 0 until 8) len = (len shl 8) or readByte(input).toLong()
            }
            require(len in 0..MAX_FRAME_BYTES) { "WebSocket frame too large ($len bytes)" }
            val mask = if (masked) readFully(input, 4) else null
            val payload = readFully(input, len.toInt())
            if (mask != null) {
                for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
            return Frame(fin, opcode, payload)
        }

        private fun readByte(input: InputStream): Int {
            val b = input.read()
            if (b < 0) throw EOFException("Unexpected end of WebSocket stream")
            return b
        }

        private fun readFully(input: InputStream, size: Int): ByteArray {
            val buf = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val n = input.read(buf, offset, size - offset)
                if (n < 0) throw EOFException("Unexpected end of WebSocket stream")
                offset += n
            }
            return buf
        }

        private fun readHeaderLine(input: InputStream): String {
            val buf = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) throw EOFException("Unexpected end of HTTP headers")
                if (b == '\n'.code) break
                if (b != '\r'.code) buf.write(b)
            }
            return buf.toString("UTF-8")
        }
    }
}
