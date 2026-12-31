package com.pcremote

import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import kotlin.concurrent.thread

/** The paired desktop, and which app may use which of its ports. */
class MainActivity : Activity() {
    private val remote by lazy { Remote.get(this) }
    private lateinit var status: TextView
    private lateinit var apps: LinearLayout
    private lateinit var pair: Button
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val watch = packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH)
        status = text(16f)
        apps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pair = Button(this).apply { setOnClickListener { pair() } }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = dp(24)
            val top = dp(if (watch) 36 else 48)
            setPadding(side, top, side, top)
            addView(text(if (watch) 18f else 24f).apply { text = "PC Remote" })
            addView(status)
            addView(apps)
            addView(pair, LinearLayout.LayoutParams(MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onResume() {
        super.onResume()
        if (!busy) show()
    }

    private fun show(problem: String? = null) {
        val clients = remote.clients.all()
        val pairing = remote.store.pairing
        val ports = remote.clients.ports()
        val waiting = ports - pairing?.ports.orEmpty()
        status.text = problem ?: when {
            clients.isEmpty() -> "No app here needs your PC yet."
            ports.isEmpty() -> "Every app is off. Turn on the ones that may use your PC."
            pairing == null -> "Not paired. Tap Pair to ask your PC for the apps that are on."
            waiting.isNotEmpty() -> "Paired with ${pairing.server.name}, which hasn't approved port ${waiting.sorted().joinToString()} yet."
            else -> "Paired with ${pairing.server.name}"
        }
        pair.text = if (pairing == null) "Pair" else if (waiting.isNotEmpty()) "Ask for access" else "Pair again"
        pair.isEnabled = ports.isNotEmpty()
        apps.removeAllViews()
        for (client in clients) {
            apps.addView(Switch(this).apply {
                text = "${client.name}\nPort ${client.port}"
                isChecked = remote.clients.allowed(client)
                thumbTintList = SWITCH
                trackTintList = SWITCH
                setPadding(0, dp(12), 0, dp(12))
                setOnCheckedChangeListener { _, on ->
                    remote.clients.allow(client, on)
                    if (!busy) show()
                }
            })
        }
    }

    private fun pair() {
        busy = true
        pair.isEnabled = false
        status.text = "Looking for your PC…"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            val result = runCatching {
                remote.lan.acquire().use { lease ->
                    remote.connections.pair(lease) { runOnUiThread { status.text = it } }
                }
            }
            runOnUiThread {
                busy = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                show(result.exceptionOrNull()?.let { it.message ?: "Couldn't pair" })
            }
        }
    }

    private fun text(size: Float) = TextView(this).apply {
        textSize = size
        gravity = Gravity.CENTER
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

// The device's own accent can be too dark to tell on from off.
private val SWITCH = ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
    intArrayOf(0xFF8AB4F8.toInt(), 0xFF6E6E6E.toInt()),
)
