package com.pcremote

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ConnectionManagerTest {
    private val server = Server("https://192.168.1.2:8770", "computer")
    private val locator = FakeLocator(mapOf("192.168.1.2" to server))
    private val lan = FakeLocalNetwork(listOf("192.168.1.2"))
    private val pin = "K".repeat(139) + "="
    private val store = MemoryPairingStore()
    private val tunnels = FakeTunnels(allowed = false)
    private var ports = setOf(8765, 5000)
    private val status = mutableListOf<String>()
    private val http = FakeHttp {
        tunnels.allowed = true
        response(200, "host" to pin)
    }
    private val manager = ConnectionManager(http, locator, store, "Phone/1", Settings(), { ports }, { "client" }, tunnels)

    private fun connect(port: Int = 5000, mayPair: Boolean = true) =
        manager.connect(lan.acquire(), port, mayPair) { status += it }

    private fun paired(at: Server = server, approved: Set<Int> = setOf(5000)) {
        store.pairing = Pairing(at, pin, approved)
        tunnels.allowed = true
    }

    private fun asked() = http.requests.map { request ->
        assertEquals("POST ${server.url}/pair", "${request.method} ${request.url}")
        request.body!!.getJSONArray("ports").map { it as Int }
    }

    @Test fun onePairingAsksForEveryAppsPort() {
        assertEquals(server, connect().server)
        assertEquals(listOf(listOf(5000, 8765)), asked())
        val body = http.requests.single().body!!
        assertEquals(setOf("ports", "key", "nonce", "name"), body.keySet())
        assertEquals("client", body.getString("key"))
        assertEquals("Phone 1", body.getString("name"))
        assertTrue(body.getString("nonce").matches(Regex("[0-9a-f]{32}")))
        val code = verificationCode(listOf(5000, 8765), "client", body.getString("nonce"))
        assertEquals(listOf("Searching the network…", "Verify on computer\n$code"), status)
        assertEquals(Pairing(server, pin, setOf(5000, 8765)), store.pairing)
        connect(8765)
        assertEquals(1, http.requests.size)
    }

    @Test fun anAppInstalledLaterAsksAgainWithEveryPort() {
        paired()
        connect(8765)
        assertEquals(listOf(listOf(5000, 8765)), asked())
        assertEquals(setOf(5000, 8765), store.pairing!!.ports)
    }

    @Test fun workInTheBackgroundNeverPairs() {
        assertThrows(PairingNeeded::class.java) { connect(mayPair = false) }
        paired()
        assertThrows(PairingNeeded::class.java) { connect(8765, mayPair = false) }
        tunnels.allowed = false
        assertThrows(PairingNeeded::class.java) { connect(mayPair = false) }
        assertTrue(http.requests.isEmpty())
    }

    @Test fun aPairedDesktopReconnectsOverSshAlone() {
        paired()
        connect(mayPair = false)
        assertNull(locator.scanned)
        assertEquals(listOf(server to pin), tunnels.opened)
        assertTrue(http.requests.isEmpty())
    }

    @Test fun aLiveConnectionIsSharedAndADeadOneReplaced() {
        paired()
        val first = connect()
        assertSame(first, connect())
        assertEquals(1, tunnels.opened.size)
        tunnels.connected = false
        assertNotSame(first, connect())
        assertEquals(2, tunnels.opened.size)
    }

    @Test fun aNewAddressKeepsThePairing() {
        paired(at = Server("https://192.168.1.9:8770", "computer"))
        assertEquals(server, connect(mayPair = false).server)
        assertEquals(Pairing(server, pin, setOf(5000)), store.pairing)
    }

    @Test fun aRevokedKeyPairsAgain() {
        paired()
        tunnels.allowed = false
        connect()
        assertEquals(1, asked().size)
    }

    @Test fun pairAsksEvenWhenApproved() {
        paired(approved = setOf(5000, 8765))
        ports = setOf(5000)
        manager.pair(lan.acquire()) {}
        assertEquals(listOf(listOf(5000)), asked())
        assertEquals(setOf(5000), store.pairing!!.ports)
    }

    @Test fun anSshFailureNeverReplacesTheHostKey() {
        paired()
        tunnels.failure = IOException("SSH host key changed")
        assertThrows(IOException::class.java) { connect() }
        assertEquals(pin, store.pairing!!.hostKey)
        assertTrue(http.requests.isEmpty())
    }

    @Test fun aRefusalOrAnInvalidReplyStoresNothing() {
        http.handler = { response(403, "detail" to "Denied on the desktop") }
        assertEquals("Denied on the desktop", assertThrows(IOException::class.java) { connect() }.message)
        http.handler = { response(200, "host" to "invalid") }
        assertThrows(IOException::class.java) { connect() }
        assertNull(store.pairing)
    }

    @Test fun noDesktopToBeFound() {
        locator.servers = emptyMap()
        assertEquals("No PC Remote desktop found on this Wi-Fi", assertThrows(IOException::class.java) { connect() }.message)
        lan.hosts = null
        assertEquals("Connect to your home Wi-Fi first", assertThrows(IOException::class.java) { connect() }.message)
    }
}
