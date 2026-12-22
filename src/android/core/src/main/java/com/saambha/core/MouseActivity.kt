package com.saambha.core

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/**
 * The desktop's mouse, as an air mouse: pointing the phone or the arm wearing the watch moves the
 * pointer (see [AirMouse]). The screen has the two buttons; the phone's has a wheel between them,
 * the watch's crown is its wheel. Connects like the main screen; leaving it lets go of the mouse.
 */
class MouseActivity : Activity() {

    private val settings = Settings()
    private lateinit var saambha: SaambhaClient
    private lateinit var connectScreen: ConnectScreen
    private lateinit var pad: FrameLayout
    private var mouse: MouseConnection? = null
    private var sensors: SensorEventListener? = null
    private val watch by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH) }

    // Keeps Wi-Fi from saving power between packets, which holds the moves back and sends them in bunches.
    @Suppress("DEPRECATION")  // WIFI_MODE_FULL_HIGH_PERF: what's left below Android 10
    private val fastWifi by lazy {
        getSystemService(WifiManager::class.java).createWifiLock(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else WifiManager.WIFI_MODE_FULL_HIGH_PERF,
            "saambha:mouse",
        )
    }

    // The watch turns its screen off when it faces away from you, as it does whenever you point, and
    // keeping the window on doesn't stop that; a screen wake lock does.
    @Suppress("DEPRECATION")  // SCREEN_BRIGHT_WAKE_LOCK: there's nothing else that outlasts it
    private val screenOn by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "saambha:mouse")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        saambha = Saambha.create(this, settings)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (watch) screenOn.acquire()
        fastWifi.acquire()
        setContentView(buildLayout())
        connectScreen.connect()
    }

    override fun onStop() {
        super.onStop()
        finish()
    }

    override fun onDestroy() {
        sensors?.let { getSystemService(SensorManager::class.java).unregisterListener(it) }
        mouse?.close()
        fastWifi.release()
        if (screenOn.isHeld) screenOn.release()
        super.onDestroy()
    }

    private fun openMouse() = thread {
        val result = runCatching {
            saambha.openMouse(onClosed = { reason -> runOnUiThread { leave(reason) } })
        }
        runOnUiThread {
            result.onSuccess { opened ->
                if (isFinishing) opened.close() else {
                    mouse = opened
                    pad.addView(airMouse(opened), MATCH_PARENT, MATCH_PARENT)
                }
            }
            result.onFailure { leave(it.message ?: "Couldn't reach Saambha") }
        }
    }

    private fun leave(reason: String) {
        if (isFinishing) return
        Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun airMouse(mouse: Mouse): View {
        val air = AirMouse(mouse, settings, points = if (watch) WATCH_POINTS else PHONE_POINTS)
        // The gyroscope times its readings since boot; the buttons, since boot minus deep sleep.
        val sleptNs = SystemClock.elapsedRealtimeNanos() - SystemClock.uptimeMillis() * 1_000_000
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val (x, y, z) = event.values
                if (event.sensor.type == Sensor.TYPE_GRAVITY) air.gravity(x, y, z)
                else air.turn(x, y, z, event.timestamp - sleptNs)
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
        }
        val sensorManager = getSystemService(SensorManager::class.java)
        for (type in listOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_GYROSCOPE)) {
            sensorManager.registerListener(listener, sensorManager.getDefaultSensor(type), settings.gyroPeriodUs)
        }
        sensors = listener

        val wheel = Wheel(mouse, settings)
        val gap = dp(if (watch) 4 else 8)
        val buttons = LinearLayout(this).apply {
            addView(button("Left", MouseButton.LEFT, mouse), LinearLayout.LayoutParams(0, MATCH_PARENT, 3f))
            if (!watch) {
                addView(wheelStrip(wheel), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                    setMargins(gap, 0, gap, 0)
                })
            }
            addView(button("Right", MouseButton.RIGHT, mouse), LinearLayout.LayoutParams(0, MATCH_PARENT, 3f).apply {
                if (watch) leftMargin = gap
            })
            // The crown's turns go to the focused view.
            isFocusable = true
            isFocusableInTouchMode = true
            setOnGenericMotionListener { _, event ->
                val crown = event.action == MotionEvent.ACTION_SCROLL &&
                    event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
                if (crown) wheel.turn(event.getAxisValue(MotionEvent.AXIS_SCROLL), event.eventTime)
                crown
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (watch) setPadding(dp(28), dp(20), dp(28), dp(28)) else setPadding(gap, gap, gap, gap)
            addView(hint(
                if (watch) "Point your arm to move.\nTurn the crown to scroll."
                else "Point the phone to move.\nHold a button to drag, slide the middle to scroll.",
                if (watch) 12f else 15f,
            ).apply { setPadding(0, dp(if (watch) 4 else 24), 0, dp(if (watch) 8 else 24)) })
            addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            buttons.post { buttons.requestFocus() }
        }
    }

    /** Held down while a finger's on it, so it drags. */
    @SuppressLint("ClickableViewAccessibility")
    private fun button(label: String, button: MouseButton, mouse: Mouse) = TextView(this).apply {
        text = label
        setTextColor(Color.LTGRAY)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        gravity = Gravity.CENTER
        background = panel(UP)
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    mouse.press(button, event.eventTime)
                    view.background = panel(DOWN)
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mouse.release(button, event.eventTime)
                    view.background = panel(UP)
                }
            }
            true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun wheelStrip(wheel: Wheel) = View(this).apply {
        background = panel(WHEEL)
        var lastY = 0f
        setOnTouchListener { _, event ->
            val y = event.y / resources.displayMetrics.density
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> wheel.slide(y - lastY, event.eventTime)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> wheel.stop()
            }
            lastY = y
            true
        }
    }

    private fun panel(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(20).toFloat()
    }

    private fun hint(text: String, sizeSp: Float) = TextView(this).apply {
        this.text = text
        setTextColor(Color.GRAY)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        gravity = Gravity.CENTER
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun buildLayout(): View {
        pad = FrameLayout(this).apply { visibility = View.GONE }
        connectScreen = ConnectScreen(
            this, saambha, pad,
            spinner = ProgressBar(this),
            message = TextView(this).apply {
                setTextColor(Color.LTGRAY)
                gravity = Gravity.CENTER
            },
            sidePaddingPx = dp(24),
            onConnected = { openMouse() },
        )
        return FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(pad, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(connectScreen.view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }
}

// Which way the user points, along the device's axes: a phone, out of its top edge; the watch,
// worn on the right wrist with the crown towards the elbow, away from the crown along the forearm.
private val PHONE_POINTS = Vector(0f, 1f, 0f)
private val WATCH_POINTS = Vector(-1f, 0f, 0f)

private const val UP = 0xFF1E1E1E.toInt()
private const val DOWN = 0xFF4A4A4A.toInt()
private const val WHEEL = 0xFF141414.toInt()
