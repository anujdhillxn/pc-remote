package com.pcremote

import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey

class SshTransportTest {
    private fun identity(): RsaIdentity {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        return RsaIdentity(pair.public as RSAPublicKey, pair.private)
    }

    @Test fun verificationMatchesDesktop() {
        assertEquals("854281", verificationCode(listOf(5000, 12345), "public", "1".repeat(32)))
        assertNotEquals("854281", verificationCode(listOf(5000), "public", "1".repeat(32)))
        assertEquals(372, identity().encoded.length)
    }

    @Test fun onePinnedConnectionReachesTheApprovedPorts() {
        val python = System.getenv("PC_TEST_PYTHON")
        assumeNotNull(python)
        val phone = identity()
        val fixture = ProcessBuilder(python, "src/test/resources/ssh.py", phone.encoded)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val (sshPort, pin) = fixture.inputStream.bufferedReader().readLine().split(' ')
            fun to(key: String = pin, client: RsaIdentity = phone) =
                SshTransport("127.0.0.1", key, client, sshPort = sshPort.toInt())

            val changed = pin.dropLast(5) + if (pin.endsWith("AAAA=")) "BBBA=" else "AAAA="
            val failure = assertThrows(IOException::class.java) { to(key = changed).authenticate() }
            assertTrue(failure.message.orEmpty(), failure.message!!.contains("changed"))
            assertThrows(PairingNeeded::class.java) { to(client = identity()).authenticate() }

            val desktop = to()
            assertFalse(desktop.connected)
            desktop.authenticate()
            assertTrue(desktop.connected)
            val channels = listOf(12345, 12346).map(desktop::open)
            for ((channel, text) in channels.zip(listOf("move", "talk"))) {
                channel.output.write(text.toByteArray())
                channel.output.flush()
                assertEquals(text, String(ByteArray(4) { channel.input.read().toByte() }))
            }
            assertThrows(IOException::class.java) { desktop.open(12347) }
            channels.forEach { it.close() }
            assertEquals(-1, channels[0].input.read())
        } finally {
            fixture.destroyForcibly()
        }
    }
}
