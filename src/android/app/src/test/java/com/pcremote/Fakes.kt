package com.pcremote

import android.net.Network
import org.json.JSONObject

/** One request as the fake server saw it. */
data class Request(val method: String, val url: String, val body: JSONObject?)

/** An HttpClient answered by [handler], recording every request. */
class FakeHttp(var handler: (Request) -> HttpResponse) : HttpClient {
    val requests = mutableListOf<Request>()

    override fun request(
        network: Network?, method: String, url: String, body: JSONObject?,
        connectTimeoutMs: Int, readTimeoutMs: Int,
    ): HttpResponse {
        val request = Request(method, url, body)
        requests += request
        return handler(request)
    }
}

fun response(code: Int, vararg fields: Pair<String, Any>) =
    HttpResponse(code, JSONObject().apply { fields.forEach { (k, v) -> put(k, v) } })

/** A ServerLocator where [servers] maps each host that has a server to it. */
class FakeLocator(var servers: Map<String, Server> = emptyMap()) : ServerLocator {
    var scanned: List<String>? = null

    override fun probe(network: Network?, host: String) = servers[host]

    override fun find(network: Network?, hosts: List<String>): Server? {
        scanned = hosts
        return hosts.firstNotNullOfOrNull { servers[it] }
    }
}

/** A LAN of [hosts]; null means not on a LAN at all. */
class FakeLocalNetwork(var hosts: List<String>? = listOf("192.168.0.11", "192.168.0.14")) : LocalNetwork {
    var acquired = 0
    var closed = 0

    override fun acquire(): LocalNetwork.Lease {
        acquired++
        return object : LocalNetwork.Lease {
            override val network: Network? = null
            override fun subnetHosts() = hosts ?: throw NotOnLanException()
            override fun close() {
                closed++
            }
        }
    }
}

class MemoryPairingStore(override var pairing: Pairing? = null) : PairingStore

/** A desktop that lets this device's key in while [allowed], recording each server and host key tried. */
class FakeTunnels(var allowed: Boolean) : Tunnels {
    val opened = mutableListOf<Pair<Server, String>>()
    var failure: Exception? = null
    var connected = true

    override fun to(network: Network?, server: Server, hostKey: String): Desktop {
        opened += server to hostKey
        failure?.let { throw it }
        if (!allowed) throw PairingNeeded()
        return object : Desktop {
            override val connected get() = this@FakeTunnels.connected
            override fun open(port: Int): Channel = throw UnsupportedOperationException()
        }
    }
}
