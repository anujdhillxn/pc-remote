package com.pcremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import javax.net.SocketFactory

class RemoteSessionTest {
    private val sockets = SocketFactory.getDefault()
    private val opened = mutableListOf<Boolean>()
    private var closed = 0
    private var failure: IOException? = null
    private val session = RemoteSession { mayPair, onStatus ->
        opened += mayPair
        failure?.let { throw it }
        onStatus("Searching")
        Tunnel("anuj-popos", sockets) { closed++ }
    }

    @Test fun connectMayPairAndLetsGoOfTheTunnel() {
        val status = mutableListOf<String>()
        assertNull(session.serverName)
        assertEquals("anuj-popos", session.connect { status += it })
        assertEquals("anuj-popos", session.serverName)
        assertEquals(listOf("Searching"), status)
        assertEquals(listOf(true), opened)
        assertEquals(1, closed)
    }

    @Test fun withTunnelRunsItsBlockOnceAndCloses() {
        var runs = 0
        assertThrows(IOException::class.java) {
            session.withTunnel {
                runs++
                assertSame(sockets, it)
                assertEquals(0, closed)
                throw IOException("dropped")
            }
        }
        assertEquals(1, runs)
        assertEquals(1, closed)
        assertEquals("answer", session.withTunnel { "answer" })
    }

    @Test fun onlyWorkThatShowsItsStatusMayPair() {
        session.withTunnel {}
        session.withTunnel(onStatus = null) {}
        session.openTunnel()
        assertEquals(listOf(true, false, false), opened)
        assertEquals(2, closed) // openTunnel's is the caller's to close
    }

    @Test fun failuresReachTheCaller() {
        failure = IOException("Install the PC Remote app first")
        assertSame(failure, assertThrows(IOException::class.java) { session.connect() })
        assertNull(session.serverName)
    }
}
