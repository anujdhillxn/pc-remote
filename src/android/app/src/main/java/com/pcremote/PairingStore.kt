package com.pcremote

import android.content.SharedPreferences

/** The desktop this device is paired with, its SSH host key, and the ports it approved. */
data class Pairing(val server: Server, val hostKey: String, val ports: Set<Int>)

interface PairingStore {
    var pairing: Pairing?
}

class PrefsPairingStore(private val prefs: SharedPreferences) : PairingStore {
    override var pairing: Pairing?
        get() {
            val url = prefs.getString("url", null) ?: return null
            return Pairing(
                Server(url, prefs.getString("name", null) ?: url),
                prefs.getString("host_key", null) ?: return null,
                prefs.getStringSet("ports", null).orEmpty().map(String::toInt).toSortedSet(),
            )
        }
        set(value) {
            val edit = prefs.edit().clear()
            if (value != null) {
                edit.putString("url", value.server.url).putString("name", value.server.name)
                    .putString("host_key", value.hostKey)
                    .putStringSet("ports", value.ports.map(Int::toString).toSet())
            }
            edit.apply()
        }
}
