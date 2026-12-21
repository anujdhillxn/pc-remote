package com.igbot.mobile

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MonitorSocketTest {
    @Test fun expectedAcceptMatchesRfc6455Vector() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", MonitorSocket.expectedAccept("dGhlIHNhbXBsZSBub25jZQ=="))
    }

    @Test fun maskedFrameRoundTripsSmallAndExtendedPayloads() {
        for (size in listOf(0, 12, 200, 70000)) {
            val data = ByteArray(size) { (it % 251).toByte() }
            val out = ByteArrayOutputStream()
            MonitorSocket.writeFrame(out, 0x1, data, SecureRandom())
            val frame = MonitorSocket.readFrame(ByteArrayInputStream(out.toByteArray()))!!
            assertTrue(frame.fin)
            assertEquals(0x1, frame.opcode)
            assertArrayEquals(data, frame.payload)
        }
    }

    @Test fun fullHandshakeReceivesTextAndCloseReason() {
        val server = ServerSocket(0)
        val received = mutableListOf<String>()
        val clientEchoed = CountDownLatch(1)
        val closed = CountDownLatch(1)
        var closeCode = -1
        var closeReason = ""

        val serverThread = Thread {
            server.accept().use { s ->
                val input = s.getInputStream()
                val out = s.getOutputStream()
                val headers = buildString {
                    while (true) {
                        val b = input.read()
                        if (b < 0) break
                        append(b.toChar())
                        if (endsWith("\r\n\r\n")) break
                    }
                }
                val key = headers.lines().first { it.startsWith("Sec-WebSocket-Key:") }.substringAfter(":").trim()
                val accept = MonitorSocket.expectedAccept(key)
                out.write(
                    ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n")
                        .toByteArray(Charsets.US_ASCII),
                )
                // Send an unmasked text frame from server -> client
                val msg = """{"data":"abc","width":1280,"height":900}""".toByteArray(Charsets.UTF_8)
                out.write(0x81)
                out.write(msg.size)
                out.write(msg)
                out.flush()

                // Read client's masked text frame
                val clientMsg = MonitorSocket.readFrame(input)!!
                assertEquals("""{"type":"click","x":10,"y":20}""", String(clientMsg.payload, Charsets.UTF_8))
                clientEchoed.countDown()

                // Close with 1008 "Agent not running"
                val reasonBytes = "Agent not running".toByteArray(Charsets.UTF_8)
                out.write(0x88)
                out.write(2 + reasonBytes.size)
                out.write(0x03)
                out.write(0xF0)
                out.write(reasonBytes)
                out.flush()
            }
        }
        serverThread.start()

        val gotFrame = CountDownLatch(1)
        lateinit var client: MonitorSocket
        client = MonitorSocket(
            uri = URI("ws://127.0.0.1:${server.localPort}/monitor/test"),
            openSocket = { host, port, _ -> Socket(host, port) },
            onOpen = { client.send("""{"type":"click","x":10,"y":20}""") },
            onMessage = { received.add(it); gotFrame.countDown() },
            onClosed = { code, reason -> closeCode = code; closeReason = reason; closed.countDown() },
            onError = { fail("Unexpected error: $it") },
        )
        client.start()

        assertTrue(gotFrame.await(5, TimeUnit.SECONDS))
        assertTrue(clientEchoed.await(5, TimeUnit.SECONDS))
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("""{"data":"abc","width":1280,"height":900}"""), received)
        assertEquals(1008, closeCode)
        assertEquals("Agent not running", closeReason)
        server.close()
    }
}
