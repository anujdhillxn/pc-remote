package com.pcremote.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RemoteSessionTest {

    private val desktop = Server("https://192.168.0.14:8765", "anuj-popos")
    private val newToken = "n".repeat(43)
    private val hostKey = "H".repeat(139) + "="
    private val validTokens = mutableSetOf("old-token")

    /** The server's side: /status checks the token, /pair issues newToken, /commands echoes. */
    private val http = FakeHttp { req ->
        val path = req.url.substringAfter("8765")
        when {
            path == "/pair" -> response(200, "token" to newToken, "host" to hostKey, "name" to "anuj-popos").also { validTokens += newToken }
            req.token !in validTokens -> response(401, "detail" to "Not paired")
            path == "/status" -> response(200, "ok" to true)
            path == "/proxy/demo/commands" -> response(200, "text" to "You said: ${req.body!!.getString("text")}")
            else -> response(404)
        }
    }
    private val locator = FakeLocator(mapOf("192.168.0.14" to desktop))
    private val lan = FakeLocalNetwork()
    private val store = MemoryPairingStore()
    private val sockets = FakeWebSockets()
    private val manager = ConnectionManager(http, locator, store, "Pixel Watch 4", Settings(), "demo", { "public" }, http)
    private val remote = RemoteSession(manager, lan, sockets, Settings())

    private fun pairedWith(server: Server, token: String = "old-token") {
        store.save(server, token, hostKey)
    }

    // connect()

    @Test
    fun `paired with a reachable server - no scan, no pairing`() {
        pairedWith(desktop)

        assertEquals("anuj-popos", remote.connect())

        assertNull(locator.scanned)
        assertEquals(listOf("GET https://192.168.0.14:8765/status"), http.paths())
        assertEquals("old-token", http.requests.single().token)
    }

    @Test
    fun `desktop changed address - rescans and keeps the token`() {
        pairedWith(Server("https://192.168.0.7:8765", "anuj-popos"))

        remote.connect()

        assertEquals(listOf("192.168.0.11", "192.168.0.14"), locator.scanned)
        assertEquals(desktop, store.server)
        assertEquals("old-token", store.token)
        assertTrue(http.paths().none { it.endsWith("/pair") })
    }

    @Test
    fun `first launch - scans, asks the desktop and saves the token`() {
        val awaiting = mutableListOf<String>()

        assertEquals("anuj-popos", remote.connect(onAwaitingApproval = { awaiting += it }))

        val pair = http.requests.single { it.url.endsWith("/pair") }
        val body = pair.body!!
        assertEquals("Pixel Watch 4", body.getString("name"))
        assertEquals("demo", body.getString("scope"))
        val code = verificationCode("demo", "public", body.getString("nonce"))
        assertEquals("Verify on anuj-popos\ndemo · $code", awaiting.single())
        assertEquals(hostKey, store.hostKey)
        assertEquals(desktop, store.server)
        assertEquals(newToken, store.token)
    }

    @Test
    fun `token revoked - pairs again`() {
        pairedWith(desktop, token = "revoked")

        remote.connect()

        assertEquals(newToken, store.token)
    }

    @Test
    fun `denied on the desktop`() {
        http.handler = { response(403, "detail" to "Denied on the desktop") }

        val error = assertThrows(IOException::class.java) { remote.connect() }

        assertEquals("Denied on the desktop", error.message)
        assertNull(store.token)
    }

    @Test
    fun `not on Wi-Fi`() {
        lan.hosts = null

        val error = assertThrows(IOException::class.java) { remote.connect() }

        assertEquals("Connect to your home Wi-Fi first", error.message)
    }

    @Test
    fun `no server on this Wi-Fi`() {
        locator.servers = emptyMap()

        val error = assertThrows(IOException::class.java) { remote.connect() }

        assertEquals("No PC Remote server found on this Wi-Fi", error.message)
    }

    @Test
    fun `the network is released even when connecting fails`() {
        locator.servers = emptyMap()

        runCatching { remote.connect() }
        runCatching { remote.connect() }

        assertEquals(2, lan.acquired)
        assertEquals(2, lan.closed)
    }

    @Test
    fun `server name comes from the pairing`() {
        assertNull(remote.serverName)
        pairedWith(desktop)

        assertEquals("anuj-popos", remote.serverName)
    }

    private fun post(text: String, onStatus: (String) -> Unit = {}) =
        remote.post("/commands", JSONObject().put("text", text), 1000, onStatus).getString("text")


    @Test
    fun `post sends the command with the token and returns the reply`() {
        pairedWith(desktop)

        assertEquals("You said: what time is it", post("what time is it"))

        val command = http.requests.last()
        assertEquals("POST https://192.168.0.14:8765/proxy/demo/commands", "${command.method} ${command.url}")
        assertEquals("old-token", command.token)
    }

    @Test
    fun `token revoked between the check and the command - pairs again once and retries`() {
        pairedWith(desktop)
        var commands = 0
        val server = http.handler
        http.handler = { req ->
            if (req.url.endsWith("/commands") && commands++ == 0) {
                validTokens.remove("old-token")
                response(401, "detail" to "Not paired")
            } else server(req)
        }

        assertEquals("You said: hi", post("hi"))

        assertEquals(newToken, store.token)
        assertEquals(newToken, http.requests.last().token)
    }

    @Test
    fun `server error is reported with its detail`() {
        pairedWith(desktop)
        val server = http.handler
        http.handler = { req -> if (req.url.endsWith("/commands")) response(400, "detail" to "Empty command") else server(req) }

        val error = assertThrows(IOException::class.java) { post(" ") }

        assertEquals("Empty command", error.message)
    }

    @Test
    fun `post shows progress while it has to search`() {
        val status = mutableListOf<String>()

        post("hi", onStatus = { status += it })

        assertEquals("Searching the network…", status.first())
        assertTrue(status.last().startsWith("Verify on anuj-popos"))
    }

    @Test fun socketUsesTheServicePathAndToken() {
        pairedWith(desktop)
        remote.openSocket("/stream") {}.close()
        assertEquals("wss://192.168.0.14:8765/proxy/demo/stream", sockets.opened.single().url)
        assertEquals("old-token", sockets.opened.single().token)
    }

    @Test
    fun `socket - pairing must happen visibly on the connect screen`() {
        assertThrows(PairingRevoked::class.java) { remote.openSocket("/stream", onClosed = {}) }
        assertTrue(http.requests.isEmpty())
        remote.connect()
        remote.openSocket("/stream", onClosed = {})

        assertEquals(newToken, sockets.opened.single().token)
    }

    @Test
    fun `socket - keeps the network until it's closed`() {
        pairedWith(desktop)

        val socket = remote.openSocket("/stream", onClosed = {})
        assertEquals(0, lan.closed)
        socket.close()

        assertEquals(1, lan.closed)
        assertTrue(sockets.opened.single().closed)
    }

    @Test
    fun `socket - no server lets go of the network`() {
        locator.servers = emptyMap()

        assertThrows(IOException::class.java) { remote.openSocket("/stream", onClosed = {}) }

        assertEquals(lan.acquired, lan.closed)
        assertTrue(sockets.opened.isEmpty())
    }

    @Test
    fun `socket - hears why the server ended it`() {
        pairedWith(desktop)
        val reasons = mutableListOf<String>()

        remote.openSocket("/stream", onClosed = { reasons += it })
        sockets.opened.single().onClosed("Can't control the mouse: Permission denied")

        assertEquals(listOf("Can't control the mouse: Permission denied"), reasons)
    }
}
