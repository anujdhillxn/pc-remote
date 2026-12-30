package com.pcremote.core

import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class SshTransportTest {
    private fun identity(): RsaIdentity {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        return RsaIdentity(pair.public as RSAPublicKey, pair.private)
    }

    @Test fun verificationMatchesDesktop() {
        assertEquals("750821", verificationCode("igbot", "public", "1".repeat(32)))
        assertNotEquals("750821", verificationCode("air-mouse", "public", "1".repeat(32)))
        assertEquals(372, identity().encoded.length)
    }

    @Test fun refusesOtherDestinations() {
        val transport = SshTransport("localhost", "H".repeat(139) + "=", identity())
        for (address in listOf(InetSocketAddress("127.0.0.1", 5000), InetSocketAddress("192.168.1.1", 8771))) {
            transport.createSocket().use { socket ->
                assertThrows(IllegalArgumentException::class.java) { socket.connect(address, 100) }
            }
        }
    }

    @Test fun pinnedTunnelCarriesHttpAndMouse() {
        val python = System.getenv("PC_TEST_PYTHON")
        assumeNotNull(python)
        val phone = identity()
        val fixture = ProcessBuilder(python, "src/test/resources/ssh.py", phone.encoded)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val (port, pin) = fixture.inputStream.bufferedReader().readLine().split(' ')
            fun tunnel(key: String, client: RsaIdentity = phone) =
                SshTransport("127.0.0.1", key, client, port = port.toInt())
            val request = Request.Builder().url("http://$GATEWAY/proxy/igbot/accounts")
                .header("Authorization", "Bearer test").build()
            fun fetch(ssh: SshTransport) = ssh.http.newCall(request).execute().use { it.body!!.string() }
            val changed = pin.dropLast(5) + if (pin.endsWith("AAAA=")) "BBBA=" else "AAAA="
            val failure = assertThrows(IOException::class.java) { fetch(tunnel(changed)) }
            assertTrue(failure.message.orEmpty(), failure.message!!.contains("changed"))
            assertThrows(PairingRevoked::class.java) { fetch(tunnel(pin, identity())) }
            val ssh = tunnel(pin)
            assertEquals("[]", fetch(ssh))
            val ack = CompletableFuture<String>()
            val socket = ssh.http.newWebSocket(request.newBuilder().url("ws://$GATEWAY/proxy/air-mouse/mouse").build(),
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) { ack.complete(text) }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                        ack.completeExceptionally(t)
                    }
                })
            try {
                socket.send("move")
                assertEquals("ack", ack.get(5, TimeUnit.SECONDS))
            } finally {
                socket.cancel()
            }
        } finally {
            fixture.destroyForcibly()
        }
    }
}
