package com.igbot.mobile

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors

class Api(context: Context, val base: String) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    fun wifi(): Network = cm.allNetworks.firstOrNull {
        cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    } ?: error("Connect to your Wi-Fi to reach igbot.")

    private fun connection(path: String, timeout: Int): HttpURLConnection {
        val network = wifi()
        val url = URL(base + path)
        require(url.protocol in listOf("http", "https")) { "Use an http:// or https:// server address." }
        require(network.getAllByName(url.host).all { it.isSiteLocalAddress || it.isLinkLocalAddress }) {
            "Use your computer's local Wi-Fi address. Internet servers aren't supported."
        }
        return (network.openConnection(url) as HttpURLConnection).apply {
            connectTimeout = timeout
            readTimeout = timeout
            instanceFollowRedirects = false
        }
    }

    fun json(path: String, method: String = "GET", body: JSONObject? = null, timeout: Int = 10000): JSONObject {
        val conn = connection(path, timeout)
        try {
            conn.requestMethod = method
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val ok = conn.responseCode in 200..299
            val stream = if (ok) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val data = runCatching { JSONObject(raw) }.getOrNull()
            if (!ok) error(data?.optString("message")?.takeIf { it.isNotBlank() } ?: "Server returned ${conn.responseCode}. Refresh and try again.")
            return data ?: error("This server didn't return an igbot response.")
        } finally { conn.disconnect() }
    }

    fun postText(path: String, body: JSONObject, timeout: Int = 60000): String {
        val conn = connection(path, timeout)
        try {
            conn.requestMethod = "POST"
            conn.setRequestProperty("Accept", "application/json")
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val ok = conn.responseCode in 200..299
            val stream = if (ok) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty().trim()
            val message = runCatching { JSONObject(raw).optString("message").takeIf { it.isNotBlank() } }.getOrNull()
                ?: raw.removeSurrounding("\"")
            if (!ok) error(message.ifBlank { "Server returned ${conn.responseCode}." })
            return message.ifBlank { "OK" }
        } finally { conn.disconnect() }
    }

    fun openLocalSocket(host: String, port: Int, tls: Boolean): java.net.Socket {
        val network = wifi()
        require(network.getAllByName(host).all { it.isSiteLocalAddress || it.isLinkLocalAddress }) {
            "Use your computer's local Wi-Fi address. Internet servers aren't supported."
        }
        val raw = network.socketFactory.createSocket(host, port)
        return if (tls) MonitorSocket.wrapTls(raw, host, port) else raw
    }

    fun image(path: String): ByteArray {
        val conn = connection(path, 15000)
        try {
            check(conn.responseCode == 200) { "Preview unavailable" }
            return conn.inputStream.use { input ->
                val bytes = input.readBytesLimited(12 * 1024 * 1024)
                bytes
            }
        } finally { conn.disconnect() }
    }

    fun discover(port: Int = 5000): List<String> {
        val network = wifi()
        val local = cm.getLinkProperties(network)?.linkAddresses?.firstOrNull {
            it.address is Inet4Address && it.address.isSiteLocalAddress
        } ?: error("No local IPv4 Wi-Fi address. Enter the server address manually.")
        val ip = local.address.address.fold(0L) { n, b -> (n shl 8) or (b.toLong() and 255) }
        val prefix = maxOf(local.prefixLength, 24)
        val start = ip and ((0xffffffffL shl (32 - prefix)) and 0xffffffffL)
        val size = 1L shl (32 - prefix)
        val pool = Executors.newFixedThreadPool(12)
        try {
            val pending = ExecutorCompletionService<String?>(pool)
            val hosts = (1 until size - 1).map { start + it }.filter { it != ip }
            hosts.forEach { n -> pending.submit(java.util.concurrent.Callable {
                val host = "${(n shr 24) and 255}.${(n shr 16) and 255}.${(n shr 8) and 255}.${n and 255}"
                val url = "http://$host:$port"
                runCatching {
                    val conn = network.openConnection(URL("$url/mobile/discover")) as HttpURLConnection
                    try {
                        conn.connectTimeout = 400; conn.readTimeout = 600; conn.instanceFollowRedirects = false
                        val data = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        if (data.optString("service") == "igbot" && data.optInt("apiVersion") == 1) url else null
                    } finally { conn.disconnect() }
                }.getOrNull()
            }) }
            return hosts.mapNotNull { pending.take().get() }.distinct()
        } finally { pool.shutdownNow() }
    }

    companion object {
        fun connect(context: Context, saved: String): ServerConnection {
            val port = runCatching { URI(saved).port }.getOrDefault(-1).takeIf { it > 0 } ?: 5000
            return ServerConnector(
                probe = { url -> runCatching {
                    val data = Api(context, url).json("/mobile/discover", timeout = 2500)
                    if (data.optString("service") == "igbot" && data.optInt("apiVersion") == 1)
                        ServerConnection(url, data.optString("name", "igbot")) else null
                }.getOrNull() },
                discover = { Api(context, "").discover(port) },
            ).connect(saved)
        }

        fun segment(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
        fun normalize(value: String): String {
            val input = value.trim().trimEnd('/')
            val uri = URI(if (input.contains("://")) input else "http://$input")
            require(uri.scheme in listOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null && uri.path.isNullOrEmpty() && uri.port in -1..65535 && uri.port != 0) {
                "Enter a local server address such as http://192.168.1.20:5000"
            }
            return uri.toString()
        }
    }
}

private fun java.io.InputStream.readBytesLimited(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        require(out.size() + count <= limit) { "Preview is too large. Open the original instead." }
        out.write(buffer, 0, count)
    }
    return out.toByteArray()
}
