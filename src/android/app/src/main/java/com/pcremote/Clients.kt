package com.pcremote

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

private const val PORT = "com.pcremote.PORT"

/** An installed app that needs a desktop port. */
data class Client(val packageName: String, val name: String, val port: Int)

/** The apps signed with this app's key that declare a port in their manifest, and which the user lets in. */
class Clients(private val context: Context) {
    private val packages = context.packageManager
    private val off = context.getSharedPreferences("apps_off", Context.MODE_PRIVATE)

    fun all(): List<Client> = packages.getInstalledApplications(PackageManager.GET_META_DATA)
        .mapNotNull(::client).sortedBy { it.name.lowercase() }

    fun allowed(client: Client) = !off.contains(client.packageName)

    fun allow(client: Client, allowed: Boolean) =
        off.edit().apply { if (allowed) remove(client.packageName) else putBoolean(client.packageName, true) }.apply()

    fun ports(): Set<Int> = all().filter(::allowed).mapTo(mutableSetOf()) { it.port }

    /** Throws SecurityException unless the app running as [uid] may use [port]. Android vouches for the uid. */
    fun check(uid: Int, port: Int) {
        val client = packages.getPackagesForUid(uid).orEmpty().firstNotNullOfOrNull {
            client(packages.getApplicationInfo(it, PackageManager.GET_META_DATA))
        } ?: throw SecurityException("PC Remote doesn't know this app")
        if (client.port != port) throw SecurityException("${client.name} declares port ${client.port}, not $port")
        if (!allowed(client)) throw SecurityException("${client.name} is turned off in PC Remote")
    }

    private fun client(app: ApplicationInfo): Client? {
        val port = app.metaData?.getInt(PORT, 0)?.takeIf { it in 1024..65535 } ?: return null
        if (packages.checkSignatures(app.packageName, context.packageName) != PackageManager.SIGNATURE_MATCH) return null
        return Client(app.packageName, packages.getApplicationLabel(app).toString(), port)
    }
}
