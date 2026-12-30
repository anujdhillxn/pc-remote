package com.pcremote.core

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ConnectionManagerTest {
    private val server = Server("https://192.168.1.2:8770", "computer")
    private val locator = FakeLocator(mapOf("192.168.1.2" to server))
    private val lan = FakeLocalNetwork(listOf("192.168.1.2"))
    private val pin = "K".repeat(139) + "="
    private val token = "T".repeat(43)
    private val store = MemoryPairingStore()
    private val pinned = FakeHttp { response(200, "host" to pin, "token" to token) }
    private val ssh = FakeHttp { response(200) }
    private val manager = ConnectionManager(pinned, locator, store, "Phone", Settings(), "igbot", { "client" }, ssh)

    @Test fun firstLaunchDisplaysCodeAndRequestsOnlyInboxScope() {
        var message = ""
        val found = manager.connect(lan.acquire(), approve = { message = it })
        assertEquals(server, found)
        val pair = pinned.requests.single()
        assertEquals(server.url + "/pair", pair.url)
        val body = pair.body!!
        assertEquals("igbot", body.getString("scope"))
        val code = verificationCode("igbot", "client", body.getString("nonce"))
        assertTrue(message.endsWith(code))
        assertEquals(pin, store.hostKey)
        assertEquals(token, store.token)
    }

    @Test fun backgroundWorkerNeverInitiatesEnrollment() {
        assertThrows(PairingRevoked::class.java) { manager.connect(lan.acquire(), approve = null) }
        assertTrue(pinned.requests.isEmpty())
    }

    @Test fun savedAddressReconnectsOverSshOnly() {
        store.save(server, token, pin)
        manager.connect(lan.acquire(), approve = null)
        assertNull(locator.scanned)
        assertEquals(token, ssh.requests.single().token)
        assertTrue(pinned.requests.isEmpty())
    }

    @Test fun newAddressPreservesGrant() {
        store.save(Server("https://192.168.1.9:8770", "computer"), token, pin)
        assertEquals(server, manager.connect(lan.acquire(), approve = null))
        assertEquals(server, store.server)
        assertEquals(pin, store.hostKey)
        assertTrue(pinned.requests.isEmpty())
    }

    @Test fun transportFailureNeverReplacesTheHostPin() {
        store.save(server, token, pin)
        ssh.handler = { throw IOException("host changed") }
        assertThrows(IOException::class.java) { manager.connect(lan.acquire(), approve = { fail() }) }
        assertEquals(pin, store.hostKey)
        assertTrue(pinned.requests.isEmpty())
    }

    @Test fun invalidResponseStoresNothing() {
        pinned.handler = { response(200, "token" to token, "host" to "invalid") }
        assertThrows(IOException::class.java) { manager.connect(lan.acquire(), approve = {}) }
        assertNull(store.token)
        assertNull(store.hostKey)
    }
}
