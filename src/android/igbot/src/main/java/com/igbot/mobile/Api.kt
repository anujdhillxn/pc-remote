package com.igbot.mobile

import android.content.Context
import com.pcremote.core.PcRemote
import com.pcremote.core.Server
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.Executors

class Api(context: Context, private val base: String) {
    private val remote = PcRemote.forService(context, "igbot")

    fun wifi() = remote.wifi()
    fun monitorUri(name: String) = remote.socketUri("/monitor/${segment(name)}")
    fun monitor() = remote.openChannel(base)
    fun authHeaders() = remote.authHeaders()

    private fun request(path: String, method: String = "GET", body: JSONObject? = null, timeout: Int): Response {
        val response = remote.request(base, path, method, body, timeout)
        if (!response.isSuccessful) response.use {
            val message = runCatching { JSONObject(it.body!!.string()).optString("message") }.getOrNull()
            error(message?.takeIf(String::isNotBlank) ?: "igbot returned ${it.code}.")
        }
        return response
    }

    fun json(path: String, method: String = "GET", body: JSONObject? = null, timeout: Int = 10000): JSONObject =
        request(path, method, body, timeout).use { JSONObject(it.body!!.string()) }

    private fun jsonArray(path: String): JSONArray =
        request(path, timeout = 10000).use { JSONArray(it.body!!.string()) }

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
                        .put("needs", if (review.isNull("needs")) "" else review.optString("needs"))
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
        val raw = request(path, "POST", body, timeout).use { it.body!!.string().trim() }
        return runCatching { JSONObject(raw).optString("message").takeIf(String::isNotBlank) }.getOrNull()
            ?: raw.removeSurrounding("\"").ifBlank { "OK" }
    }

    fun image(path: String): ByteArray = request(path, timeout = 15000).use {
        it.body!!.byteStream().readBytesLimited(12 * 1024 * 1024)
    }

    fun downloadToFile(path: String, dest: java.io.File) {
        request(path, timeout = 30000).use { response ->
            dest.outputStream().use { output -> response.body!!.byteStream().copyTo(output, 16 * 1024) }
        }
    }

    companion object {
        fun connect(context: Context, saved: String, approve: ((String) -> Unit)? = null): Server =
            PcRemote.forService(context, "igbot").connect(saved, approve)

        fun normalize(value: String): String {
            val input = value.trim().trimEnd('/')
            val uri = URI(if (input.contains("://")) input else "https://$input")
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null && uri.path.isNullOrEmpty() &&
                (uri.port == -1 || uri.port == 8770)) { "Enter your PC Remote address, e.g. https://192.168.1.20:8770" }
            return uri.toString()
        }

        fun segment(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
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
