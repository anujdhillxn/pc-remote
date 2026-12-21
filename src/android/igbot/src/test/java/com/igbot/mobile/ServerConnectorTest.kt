package com.igbot.mobile

import org.junit.Assert.*
import org.junit.Test

class ServerConnectorTest {
    private val server = ServerConnection("http://192.168.0.14:5000", "computer")
    @Test fun savedServerConnectsWithoutScan() {
        val connector = ServerConnector({ if (it == server.url) server else null }, { error("Unnecessary scan") })
        assertEquals(server, connector.connect(server.url))
    }
    @Test fun firstLaunchFindsServerWithoutManualSetup() {
        val connector = ServerConnector({ if (it == server.url) server else null }, { listOf(server.url) })
        assertEquals(server, connector.connect(""))
    }
    @Test fun staleAddressFallsBackToDiscovery() {
        val checked = mutableListOf<String>()
        val connector = ServerConnector({ checked.add(it); if (it == server.url) server else null }, { listOf(server.url) })
        assertEquals(server, connector.connect("http://192.168.0.2:5000"))
        assertEquals(listOf("http://192.168.0.2:5000", server.url), checked)
    }
    @Test fun disappearingCandidateDoesNotPreventNextMatch() {
        val connector = ServerConnector({ if (it == server.url) server else null }, { listOf("http://192.168.0.3:5000", server.url) })
        assertEquals(server, connector.connect(""))
    }
    @Test fun failureCanBeRetriedWithoutStuckConnectingState() {
        var online = false
        val connector = ServerConnector({ if (online) server else null }, { if (online) listOf(server.url) else emptyList() })
        val failure = runCatching { connector.connect(server.url) }
        assertTrue(failure.exceptionOrNull()?.message?.contains("No igbot server found") == true)
        online = true
        assertEquals(server, connector.connect(server.url))
    }
}
