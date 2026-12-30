@file:Suppress("DEPRECATION") // Callbacks available on Android 8 and later.
package com.pcremote.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.Inet4Address
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** Avahi supplies an address hint, never an identity. ServerFinder still requires pinned TLS. */
internal fun nearbyPc(context: Context, port: Int): String? {
    val nsd = context.getSystemService(NsdManager::class.java)
    val result = CompletableFuture<String?>()
    val resolving = AtomicBoolean(false)
    val discovery = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            if (result.isDone || !resolving.compareAndSet(false, true)) return
            try {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, error: Int) {
                        resolving.set(false)
                    }
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        val host = serviceInfo.host
                        if (host is Inet4Address && host.isSiteLocalAddress && serviceInfo.port == port) {
                            result.complete(host.hostAddress)
                        }
                        resolving.set(false)
                    }
                })
            } catch (_: RuntimeException) {
                result.complete(null)
            }
        }
        override fun onStartDiscoveryFailed(type: String, error: Int) { result.complete(null) }
        override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onServiceLost(info: NsdServiceInfo) = Unit
    }
    return try {
        nsd.discoverServices("_pc-remote._tcp", NsdManager.PROTOCOL_DNS_SD, discovery)
        result.get(2500, TimeUnit.MILLISECONDS)
    } catch (_: RuntimeException) {
        null
    } catch (_: TimeoutException) {
        null
    } finally {
        result.cancel(false)
        runCatching { nsd.stopServiceDiscovery(discovery) }
    }
}
