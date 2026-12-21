package com.igbot.mobile

/** Saved address first; discovery is a fallback, never a prerequisite for reconnecting. */
data class ServerConnection(val url: String, val name: String)

class ServerConnector(
    private val probe: (String) -> ServerConnection?,
    private val discover: () -> List<String>,
) {
    fun connect(saved: String): ServerConnection {
        if (saved.isNotBlank()) probe(saved)?.let { return it }
        for (url in discover()) probe(url)?.let { return it }
        error("No igbot server found on this Wi-Fi. Make sure your computer is awake and igbot is running.")
    }
}
