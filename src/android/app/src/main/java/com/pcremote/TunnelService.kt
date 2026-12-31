package com.pcremote

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.pcremote.core.IPcRemote
import com.pcremote.core.IStatus
import com.pcremote.core.ITunnel
import java.io.Closeable
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.thread

/** Gives each allowed app connections to its own port on the desktop, and no other. */
class TunnelService : Service() {
    private val remote by lazy { Remote.get(this) }

    override fun onBind(intent: Intent): IBinder = object : IPcRemote.Stub() {
        override fun connect(port: Int, status: IStatus, mayPair: Boolean): ITunnel = answer {
            remote.clients.check(Binder.getCallingUid(), port)
            val lease = remote.lan.acquire()
            try {
                val connection = remote.connections.connect(lease, port, mayPair) { runCatching { status.show(it) } }
                OpenTunnel(connection, port, lease).also { status.asBinder().linkToDeath(it, 0) }
            } catch (e: Exception) {
                lease.close()
                throw e
            }
        }
    }
}

/** Binder only carries some exceptions to the caller. */
private fun <T> answer(run: () -> T): T = try { run() } catch (e: IOException) { throw IllegalStateException(e.message, e) }

private class OpenTunnel(
    private val connection: Connection, private val port: Int, private val lease: LocalNetwork.Lease,
) : ITunnel.Stub(), IBinder.DeathRecipient {
    private val pipes = mutableSetOf<Closeable>()
    private var closed = false

    override fun desktop() = connection.server.name

    override fun open(): ParcelFileDescriptor = answer {
        val channel = connection.desktop.open(port)
        val (theirs, ours) = ParcelFileDescriptor.createSocketPair()
        val pipe = Pipe(channel, ours) { synchronized(this) { pipes -= it } }
        val refused = synchronized(this) { closed.also { if (!it) pipes += pipe } }
        if (refused) {
            pipe.close()
            theirs.close()
            throw IOException("Tunnel closed")
        }
        pipe.start()
        // Sending it as the reply closes this copy, so the app holds the only one.
        theirs
    }

    override fun close() {
        val open = synchronized(this) {
            if (closed) return
            closed = true
            pipes.toList()
        }
        open.forEach(Closeable::close)
        lease.close()
    }

    override fun binderDied() = close()
}

/** Copies both ways between an SSH channel and our end of an app's socket pair. */
private class Pipe(
    private val channel: Channel, private val app: ParcelFileDescriptor, private val onClose: (Pipe) -> Unit,
) : Closeable {
    private var closed = false

    fun start() {
        thread(name = "to-desktop") {
            copy(FileInputStream(app.fileDescriptor), channel.output)
            close()
        }
        thread(name = "to-app") {
            copy(channel.input, FileOutputStream(app.fileDescriptor))
            shutdown(OsConstants.SHUT_WR) // the app reads what's left, then sees the end and closes
        }
    }

    private fun copy(from: InputStream, to: OutputStream) = try {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = from.read(buffer)
            if (count < 0) break
            to.write(buffer, 0, count)
            to.flush()
        }
    } catch (_: IOException) {
        // One end is gone, which closes the other.
    }

    private fun shutdown(how: Int) = synchronized(this) {
        if (!closed) try { Os.shutdown(app.fileDescriptor, how) } catch (_: ErrnoException) {}
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            try { Os.shutdown(app.fileDescriptor, OsConstants.SHUT_RDWR) } catch (_: ErrnoException) {}
            closed = true
            app.close()
        }
        channel.close()
        onClose(this)
    }
}
