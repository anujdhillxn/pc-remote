package com.igbot.mobile

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import com.saambha.core.R as CoreR
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

class Api(private val context: Context, val base: String) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val prefs = context.getSharedPreferences("pc_remote_igbot", Context.MODE_PRIVATE)
    private val sslFactory: SSLSocketFactory get() = sharedSslFactory(context)

    fun wifi(): Network = cm.allNetworks.firstOrNull {
        cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    } ?: error("Connect to your Wi-Fi to reach pc-remote.")

    private fun token(): String? = prefs.getString("token:$base", null)?.takeIf { it.isNotBlank() }

    private fun saveToken(token: String) {
        prefs.edit().putString("token:$base", token).apply()
    }

    fun authHeaders(): Map<String, String> =
        token()?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()

    private fun rawConnection(fullUrl: String, timeout: Int, withAuth: Boolean): HttpURLConnection {
        val network = wifi()
        val url = URL(fullUrl)
        require(url.protocol in listOf("http", "https")) { "Use an http:// or https:// server address." }
        require(network.getAllByName(url.host).all { it.isSiteLocalAddress || it.isLinkLocalAddress }) {
            "Use your computer's local Wi-Fi address. Internet servers aren't supported."
        }
        return (network.openConnection(url) as HttpURLConnection).apply {
            connectTimeout = timeout
            readTimeout = timeout
            instanceFollowRedirects = false
            if (this is HttpsURLConnection) {
                sslSocketFactory = sslFactory
                hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
            }
            if (withAuth) {
                token()?.let { setRequestProperty("Authorization", "Bearer $it") }
            }
        }
    }

    private fun connection(path: String, timeout: Int): HttpURLConnection =
        rawConnection("$base/proxy/igbot$path", timeout, withAuth = true)

    private fun ensurePaired() {
        if (token() != null) return
        val name = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" }
        val conn = rawConnection("$base/pair", timeout = 75_000, withAuth = false)
        try {
            conn.requestMethod = "POST"
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true
            conn.outputStream.use {
                it.write(JSONObject().put("name", name).toString().toByteArray(Charsets.UTF_8))
            }
            val ok = conn.responseCode in 200..299
            val raw = (if (ok) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            val data = runCatching { JSONObject(raw) }.getOrNull()
            if (!ok) {
                val msg = data?.optString("detail")?.takeIf { it.isNotBlank() }
                    ?: "Pairing failed (${conn.responseCode}). Click Allow on your computer."
                error(msg)
            }
            val issued = data?.optString("token").orEmpty()
            check(issued.isNotBlank()) { "pc-remote did not return a pairing token." }
            saveToken(issued)
        } finally {
            conn.disconnect()
        }
    }

    fun json(path: String, method: String = "GET", body: JSONObject? = null, timeout: Int = 10000): JSONObject {
        ensurePaired()
        val conn = connection(path, timeout)
        try {
            conn.requestMethod = method
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            if (conn.responseCode == 401) {
                prefs.edit().remove("token:$base").apply()
                error("Device unpaired. Swipe down to pair again.")
            }
            val ok = conn.responseCode in 200..299
            val stream = if (ok) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val data = runCatching { JSONObject(raw) }.getOrNull()
            if (!ok) error(data?.optString("message")?.takeIf { it.isNotBlank() } ?: "Server returned ${conn.responseCode}. Refresh and try again.")
            return data ?: error("This server didn't return an igbot response.")
        } finally { conn.disconnect() }
    }

    private fun jsonArray(path: String, timeout: Int = 10000): JSONArray {
        ensurePaired()
        val conn = connection(path, timeout)
        try {
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode == 401) {
                prefs.edit().remove("token:$base").apply()
                error("Device unpaired. Swipe down to pair again.")
            }
            val ok = conn.responseCode in 200..299
            val stream = if (ok) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (!ok) error("Server returned ${conn.responseCode}. Refresh and try again.")
            return runCatching { JSONArray(raw) }.getOrNull() ?: error("This server didn't return an igbot response.")
        } finally { conn.disconnect() }
    }

    /** Builds the inbox summary from /accounts + /review/<username> in parallel through pc-remote. */
    fun inbox(): JSONObject {
        val accounts = jsonArray("/accounts")
        val usernames = (0 until accounts.length())
            .map { accounts.getJSONObject(it).optString("username") }
            .filter { it.isNotBlank() }
        val pool = Executors.newFixedThreadPool(usernames.size.coerceIn(1, 6))
        val summaries = try {
            val futures = usernames.map { username ->
                pool.submit(java.util.concurrent.Callable {
                    val review = json("/review/${segment(username)}")
                    val status = review.optString("agentStatus", "STOPPED")
                    val threads = review.optJSONArray("threads") ?: JSONArray()
                    val comments = review.optJSONArray("comments") ?: JSONArray()
                    val suggestions = review.optJSONArray("suggestions") ?: JSONArray()
                    val queue = review.optJSONArray("queue") ?: JSONArray()
                    val queuedKeys = HashSet<String>()
                    for (q in 0 until queue.length()) {
                        val key = queue.optJSONObject(q)?.optString("key").orEmpty()
                        if (key.isNotBlank()) queuedKeys.add(key)
                    }
                    var posts = 0
                    for (t in 0 until threads.length()) {
                        val st = threads.optJSONObject(t)?.optString("status")
                        if (st == "pending" || st == "uncertain") posts++
                    }
                    var replies = 0
                    for (c in 0 until comments.length()) {
                        val st = comments.optJSONObject(c)?.optString("status")
                        if (st == "pending" || st == "uncertain") replies++
                    }
                    var follows = 0
                    for (s in 0 until suggestions.length()) {
                        val obj = suggestions.optJSONObject(s) ?: continue
                        val st = obj.optString("status")
                        val u = obj.optString("username")
                        if ((st.isBlank() || st == "pending") && "follow:$u" !in queuedKeys) follows++
                    }
                    val needsHuman = status == "NEEDS_HUMAN"
                    val total = posts + replies + follows + if (needsHuman) 1 else 0
                    JSONObject()
                        .put("username", username)
                        .put("status", status)
                        .put("posts", posts)
                        .put("comments", replies)
                        .put("follows", follows)
                        .put("needsHuman", needsHuman)
                        .put("total", total)
                })
            }
            futures.map { it.get() }
        } finally {
            pool.shutdownNow()
        }
        val summaryAccounts = JSONArray()
        var grandTotal = 0
        for (item in summaries) {
            grandTotal += item.getInt("total")
            summaryAccounts.put(item)
        }
        return JSONObject()
            .put("service", "igbot")
            .put("apiVersion", 1)
            .put("total", grandTotal)
            .put("accounts", summaryAccounts)
    }

    fun postText(path: String, body: JSONObject, timeout: Int = 60000): String {
        ensurePaired()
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
        return if (tls) MonitorSocket.wrapTls(raw, host, port, sslFactory) else raw
    }

    fun image(path: String): ByteArray {
        ensurePaired()
        val conn = connection(path, 15000)
        try {
            check(conn.responseCode == 200) { "Preview unavailable" }
            return conn.inputStream.use { input -> input.readBytesLimited(12 * 1024 * 1024) }
        } finally { conn.disconnect() }
    }

    fun downloadToFile(path: String, dest: java.io.File) {
        ensurePaired()
        val conn = connection(path, 30000)
        try {
            check(conn.responseCode in 200..299) { "Video unavailable (${conn.responseCode})" }
            conn.inputStream.use { input ->
                dest.outputStream().use { output -> input.copyTo(output, 16 * 1024) }
            }
        } finally { conn.disconnect() }
    }

    fun discover(port: Int = 8770): List<String> {
        val network = wifi()
        val local = cm.getLinkProperties(network)?.linkAddresses?.firstOrNull {
            it.address is Inet4Address && it.address.isSiteLocalAddress
        } ?: error("No local IPv4 Wi-Fi address. Enter the server address manually.")
        val ip = local.address.address.fold(0L) { n, b -> (n shl 8) or (b.toLong() and 255) }
        val prefix = maxOf(local.prefixLength, 24)
        val start = ip and ((0xffffffffL shl (32 - prefix)) and 0xffffffffL)
        val size = 1L shl (32 - prefix)
        val pool = Executors.newFixedThreadPool(48)
        try {
            val pending = ExecutorCompletionService<String?>(pool)
            val hosts = (1 until size - 1).map { start + it }.filter { it != ip }
            hosts.forEach { n ->
                pending.submit(java.util.concurrent.Callable {
                    val host = "${(n shr 24) and 255}.${(n shr 16) and 255}.${(n shr 8) and 255}.${n and 255}"
                    val open = runCatching {
                        network.socketFactory.createSocket().use { s ->
                            s.connect(java.net.InetSocketAddress(host, port), 350)
                            true
                        }
                    }.getOrDefault(false)
                    if (!open) return@Callable null
                    val url = "https://$host:$port"
                    runCatching {
                        val conn = rawConnection("$url/discover", timeout = 1500, withAuth = false)
                        try {
                            val data = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                            if (data.optString("service") == "pc-remote") url else null
                        } finally { conn.disconnect() }
                    }.getOrNull()
                })
            }
            for (i in hosts.indices) {
                val found = pending.take().get()
                if (found != null) return listOf(found)
            }
            return emptyList()
        } finally { pool.shutdownNow() }
    }

    companion object {
        @Volatile private var cachedSslFactory: SSLSocketFactory? = null

        private fun sharedSslFactory(context: Context): SSLSocketFactory =
            cachedSslFactory ?: synchronized(this) {
                cachedSslFactory ?: caSslFactory(context.applicationContext).also { cachedSslFactory = it }
            }

        private fun caSslFactory(context: Context): SSLSocketFactory {
            val cf = CertificateFactory.getInstance("X.509")
            val ca = context.resources.openRawResource(CoreR.raw.saambha_ca).use { cf.generateCertificate(it) }
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("pc-remote", ca)
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
            return SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }.socketFactory
        }

        fun connect(context: Context, saved: String): ServerConnection {
            val port = runCatching { URI(saved).port }.getOrDefault(-1).takeIf { it > 0 && it != 5000 } ?: 8770
            val savedHttps = saved.takeIf { it.startsWith("https://") }.orEmpty()
            val server = ServerConnector(
                probe = { url ->
                    runCatching {
                        val api = Api(context, url)
                        val conn = api.rawConnection("$url/discover", timeout = 2500, withAuth = false)
                        try {
                            val data = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                            if (data.optString("service") == "pc-remote") {
                                ServerConnection(url, data.optString("name", "pc-remote"))
                            } else null
                        } finally { conn.disconnect() }
                    }.getOrNull()
                },
                discover = { Api(context, "").discover(port) },
            ).connect(savedHttps)
            Api(context, server.url).ensurePaired()
            return server
        }

        fun segment(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        fun normalize(value: String): String {
            val input = value.trim().trimEnd('/')
            val uri = URI(if (input.contains("://")) input else "https://$input")
            require(
                uri.scheme in listOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null &&
                    uri.rawQuery == null && uri.rawFragment == null && uri.path.isNullOrEmpty() && uri.port in -1..65535 && uri.port != 0
            ) {
                "Enter a local server address such as https://192.168.1.20:8770"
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
