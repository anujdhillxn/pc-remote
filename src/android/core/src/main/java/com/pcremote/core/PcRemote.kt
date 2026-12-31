package com.pcremote.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.DeadObjectException
import android.os.IBinder
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private const val APP = "com.pcremote"

/** This app's way to the desktop port it declares, through the PC Remote app. */
class PcRemote private constructor(context: Context, port: Int) {
    val session = RemoteSession(PcRemoteApp(context, port))

    companion object {
        /** [port] has to be the com.pcremote.PORT in this app's manifest, which PC Remote goes by. */
        fun forPort(context: Context, port: Int) = PcRemote(context.applicationContext, port)
    }
}

/** Binds to the PC Remote app for as long as a tunnel is open. */
private class PcRemoteApp(private val context: Context, private val port: Int) : Connector {
    override fun open(mayPair: Boolean, onStatus: (String) -> Unit): Tunnel {
        if (context.packageManager.checkSignatures(context.packageName, APP) != PackageManager.SIGNATURE_MATCH) {
            throw IOException("Install the PC Remote app first")
        }
        val bound = CompletableFuture<IBinder>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { bound.complete(service) }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        val intent = Intent().setClassName(APP, "$APP.TunnelService")
        try {
            if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                throw IOException("Can't start the PC Remote app")
            }
            val status = object : IStatus.Stub() {
                override fun show(text: String) = onStatus(text)
            }
            val tunnel = IPcRemote.Stub.asInterface(bound.get(10, TimeUnit.SECONDS)).connect(port, status, mayPair)
            return Tunnel(tunnel.desktop(), TunnelSockets(port) { asked { tunnel.open() } }) {
                runCatching { tunnel.close() }
                context.unbindService(connection)
            }
        } catch (e: Exception) {
            context.unbindService(connection)
            throw failure(e)
        }
    }

    private fun <T> asked(ask: () -> T): T = try { ask() } catch (e: Exception) { throw failure(e) }

    private fun failure(e: Exception) = when (e) {
        is IOException -> e
        is DeadObjectException, is TimeoutException -> IOException("PC Remote stopped. Try again.", e)
        else -> IOException(e.message ?: "PC Remote failed", e)
    }
}
