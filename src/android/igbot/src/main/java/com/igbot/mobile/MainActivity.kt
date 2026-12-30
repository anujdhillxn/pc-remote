package com.igbot.mobile

import com.pcremote.core.Server

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Base64
import android.util.LruCache
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.Future

class MainActivity : Activity() {
    private lateinit var settings: Settings
    private lateinit var backButton: ImageButton
    private lateinit var headingDot: View
    private lateinit var heading: TextView
    private lateinit var headingMeta: TextView
    private lateinit var headerBadge: TextView
    private lateinit var runsBtn: ImageButton
    private lateinit var inboxActionsBar: HorizontalScrollView
    private lateinit var inboxActionsRow: LinearLayout
    private lateinit var tabBarScroll: HorizontalScrollView
    private lateinit var tabBar: LinearLayout
    private lateinit var tabButtons: Map<ReviewTab, TabViews>
    private lateinit var queueBar: HorizontalScrollView
    private lateinit var queueChips: LinearLayout
    private lateinit var tabMetaBar: LinearLayout
    private lateinit var tabMetaText: TextView
    private lateinit var showDoneChip: TextView
    private lateinit var statusBanner: TextView
    private lateinit var list: RecyclerView
    private lateinit var livePanel: LinearLayout
    private lateinit var liveDot: View
    private lateinit var liveStatus: TextView
    private lateinit var liveManualButton: TextView
    private lateinit var liveStopButton: TextView
    private lateinit var liveImage: ImageView
    private lateinit var liveTapDot: View
    private lateinit var liveOverlay: LinearLayout
    private lateinit var liveSpinner: ProgressBar
    private lateinit var liveOverlayMessage: TextView
    private lateinit var liveActionButton: TextView
    private lateinit var liveInput: EditText
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var content: View
    private lateinit var connectionScreen: LinearLayout
    private lateinit var connectionSpinner: ProgressBar
    private lateinit var connectionMessage: TextView
    private val adapter = Cards()
    private val io = Executors.newSingleThreadExecutor()
    private val agentOps = Executors.newCachedThreadPool()
    private val images = Executors.newFixedThreadPool(3)
    private val imageJobs = mutableMapOf<ImageView, Future<*>>()
    private val cache = object : LruCache<String, Bitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val drafts = mutableMapOf<String, String>()
    private val editDrafts = mutableMapOf<String, String>()
    private val variants = mutableMapOf<String, String>()
    private val startingAccounts = mutableSetOf<String>()
    private var account: String? = null
    private var activeTab: ReviewTab? = null
    private var showDone = false
    private var statsWindow = StatsWindow.D7
    private var busy = false
    private var generation = 0
    private var data: JSONObject? = null
    private var lastServerName: String = "igbot"
    private var liveSocket: MonitorSocket? = null
    private var liveReady = false
    private var liveManual = false
    private var liveGeneration = 0
    private var livePageW = 0
    private var livePageH = 0
    private var liveZoom = 1f
    private var livePanX = 0f
    private var livePanY = 0f
    private val liveMatrix = Matrix()
    private var liveConnectedAccount: String? = null
    private var editPollRunning = false
    private val editPollTask = Runnable { pollEdits() }

    private data class TabViews(val container: LinearLayout, val title: TextView, val count: TextView)

    // Color palette
    private val bgColor = Color.parseColor("#0D1117")
    private val surfaceColor = Color.parseColor("#161B22")
    private val surfaceAltColor = Color.parseColor("#0F141B")
    private val borderColor = Color.parseColor("#262F3D")
    private val textPrimary = Color.parseColor("#F0F4F8")
    private val textSecondary = Color.parseColor("#9AA5B4")
    private val textMuted = Color.parseColor("#6E7B8C")
    private val accent = Color.parseColor("#7CB3FF")
    private val accentBg = Color.parseColor("#182C46")
    private val accentBorder = Color.parseColor("#2E5584")
    private val approveBg = Color.parseColor("#173B2A")
    private val approveBorder = Color.parseColor("#2D6E4E")
    private val approveText = Color.parseColor("#8FF0B3")
    private val rejectBg = Color.parseColor("#2D191E")
    private val rejectBorder = Color.parseColor("#5A2A34")
    private val rejectText = Color.parseColor("#F5989D")
    private val warnBg = Color.parseColor("#332611")
    private val warnBorder = Color.parseColor("#66491C")
    private val warnText = Color.parseColor("#F7C670")
    private val queuedBg = Color.parseColor("#232445")
    private val queuedBorder = Color.parseColor("#444780")
    private val queuedText = Color.parseColor("#BFC2FF")
    private val ghostBg = Color.parseColor("#1F2633")
    private val ghostBorder = Color.parseColor("#303B4D")
    private val ghostText = Color.parseColor("#D7E0EC")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        account = savedInstanceState?.getString("account")
        activeTab = ReviewTab.fromKind(savedInstanceState?.getString("activeTab"))
        showDone = savedInstanceState?.getBoolean("showDone", false) ?: false
        statsWindow = StatsWindow.fromKey(savedInstanceState?.getString("statsWindow"))
        savedInstanceState?.getBundle("drafts")?.let { bundle -> bundle.keySet().forEach { drafts[it] = bundle.getString(it).orEmpty() } }
        savedInstanceState?.getBundle("editDrafts")?.let { bundle -> bundle.keySet().forEach { editDrafts[it] = bundle.getString(it).orEmpty() } }
        savedInstanceState?.getBundle("variants")?.let { bundle -> bundle.keySet().forEach { variants[it] = bundle.getString(it).orEmpty() } }

        val root = column().apply {
            setBackgroundColor(bgColor)
        }

        // Top app bar
        val topBar = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        backButton = iconButton(R.drawable.ic_back, "Back to inbox") {
            if (!busy && account != null) goInbox()
        }.apply {
            visibility = View.GONE
            (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dp(10)
        }
        topBar.addView(backButton, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) })

        val titleStack = column().apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        val titleRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        headingDot = View(this).apply { visibility = View.GONE }
        titleRow.addView(headingDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(7) })
        heading = TextView(this).apply {
            text = "igbot"
            textSize = 20f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleRow.addView(heading, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { weight = 0f })
        headerBadge = pill("", accentBg, accentBorder, accent).apply {
            visibility = View.GONE
        }
        titleRow.addView(headerBadge, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        titleStack.addView(titleRow)

        headingMeta = TextView(this).apply {
            textSize = 12.5f
            setTextColor(textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        titleStack.addView(headingMeta, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) })
        topBar.addView(titleStack)

        runsBtn = iconButton(R.drawable.ic_bolt, "Run tasks") {
            if (!busy && account != null) runsDialog()
        }.apply { visibility = View.GONE }
        val refreshBtn = iconButton(R.drawable.ic_refresh, "Refresh") {
            if (!busy) {
                if (activeTab == ReviewTab.LIVE && account != null) {
                    disconnectLive()
                    connectLive(account!!)
                }
                refresh()
            }
        }
        val settingsBtn = iconButton(R.drawable.ic_settings, "Settings") {
            if (!busy) {
                if (account != null && data != null) accountSettingsDialog()
                else settingsDialog()
            }
        }
        topBar.addView(runsBtn, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(6) })
        topBar.addView(settingsBtn, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(6) })
        topBar.addView(refreshBtn, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(6) })
        root.addView(topBar)

        // Inbox quick actions bar (Start all / Run all / Stop all; hidden inside an account)
        inboxActionsRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        inboxActionsBar = HorizontalScrollView(this).apply {
            visibility = View.GONE
            isHorizontalScrollBarEnabled = false
            addView(inboxActionsRow)
        }
        root.addView(inboxActionsBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(16), dp(2), dp(16), dp(8))
        })

        // Segmented review tab bar (Posts / Comments / Follows / Stats / Live)
        tabBar = row().apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val tabsMap = linkedMapOf<ReviewTab, TabViews>()
        for (tab in ReviewTab.values()) {
            val container = row().apply {
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(9), dp(9), dp(9))
                isClickable = true
                isFocusable = true
                setOnClickListener { if (!busy) selectTab(tab) }
            }
            val titleView = TextView(this).apply {
                text = tab.label
                textSize = 12.5f
                setTextColor(textSecondary)
                maxLines = 1
            }
            val countView = TextView(this).apply {
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(5), dp(1), dp(5), dp(1))
                visibility = View.GONE
            }
            container.addView(titleView)
            container.addView(countView, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(4) })
            tabBar.addView(container, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, 1f))
            tabsMap[tab] = TabViews(container, titleView, countView)
        }
        tabButtons = tabsMap
        tabBarScroll = HorizontalScrollView(this).apply {
            visibility = View.GONE
            isFillViewport = true
            isHorizontalScrollBarEnabled = false
            background = roundedBox(surfaceAltColor, borderColor, 12)
            addView(tabBar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        root.addView(tabBarScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(16), dp(2), dp(16), dp(6))
        })

        // Active job queue strip (hidden when empty)
        queueChips = row().apply { gravity = Gravity.CENTER_VERTICAL }
        queueBar = HorizontalScrollView(this).apply {
            visibility = View.GONE
            isHorizontalScrollBarEnabled = false
            addView(queueChips)
        }
        root.addView(queueBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(16), 0, dp(16), dp(6))
        })

        // Compact per-tab context + Show done toggle (only on review tabs)
        tabMetaText = TextView(this).apply {
            textSize = 12.5f
            setTextColor(textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        showDoneChip = compactButton("Show done", surfaceAltColor, borderColor, textSecondary) {
            showDone = !showDone
            val name = account ?: return@compactButton
            val currentData = data ?: return@compactButton
            renderReview(currentData, name)
        }
        tabMetaBar = row().apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            addView(tabMetaText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            addView(showDoneChip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        root.addView(tabMetaBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(16), 0, dp(16), dp(6))
        })

        // Status / error banner
        statusBanner = TextView(this).apply {
            textSize = 13f
            setTextColor(textSecondary)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        root.addView(statusBanner, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(16), 0, dp(16), dp(8))
        })

        // Main card list
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            itemAnimator = null
            clipToPadding = false
            setPadding(dp(16), dp(4), dp(16), dp(24))
        }
        root.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Native live browser panel (shown when Live tab is selected)
        livePanel = buildLivePanel().apply { visibility = View.GONE }
        root.addView(livePanel, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        content = root

        // First-load connection screen
        connectionSpinner = ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(accent)
        }
        connectionMessage = TextView(this).apply {
            text = "Connecting to igbot…"
            textSize = 16f
            setTextColor(textSecondary)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(20), 0, dp(20))
        }
        val connectionTitle = TextView(this).apply {
            text = "igbot"
            textSize = 28f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(16))
        }
        connectionScreen = column().apply {
            setBackgroundColor(bgColor)
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), 0)
            addView(connectionTitle)
            addView(connectionSpinner)
            addView(connectionMessage)
            addView(styledButton("Server settings", ghostBg, ghostBorder, ghostText) { if (!busy) settingsDialog() },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        }

        val frame = FrameLayout(this).apply {
            setBackgroundColor(bgColor)
            addView(root, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(connectionScreen, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        swipe = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(accent)
            setProgressBackgroundColorSchemeColor(surfaceColor)
            addView(frame, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            setOnChildScrollUpCallback { _, _ ->
                busy ||
                    (content.visibility == View.VISIBLE && (livePanel.visibility == View.VISIBLE || list.canScrollVertically(-1)))
            }
            setOnRefreshListener { refresh() }
        }
        setContentView(swipe)
        refresh()
    }

    override fun onStart() {
        super.onStart()
        InboxWorker.foreground = true
        val acc = account
        if (acc != null && activeTab == ReviewTab.LIVE && settings.server.isNotBlank() && liveSocket == null) {
            connectLive(acc)
        }
        if (acc != null && hasRunningEdits(data)) scheduleEditPoll()
    }
    override fun onStop() {
        InboxWorker.foreground = false
        stopEditPoll()
        disconnectLive()
        super.onStop()
    }
    override fun onDestroy() {
        generation++
        stopEditPoll()
        disconnectLive()
        io.shutdownNow()
        agentOps.shutdownNow()
        images.shutdownNow()
        super.onDestroy()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Do not discard a draft or an in-flight approval when a notification is tapped.
        if (!busy && account == null) refresh()
    }
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("account", account)
        out.putString("activeTab", activeTab?.kind)
        out.putBoolean("showDone", showDone)
        out.putString("statsWindow", statsWindow.key)
        out.putBundle("drafts", Bundle().apply { drafts.forEach { (k, v) -> putString(k, v) } })
        out.putBundle("editDrafts", Bundle().apply { editDrafts.forEach { (k, v) -> putString(k, v) } })
        out.putBundle("variants", Bundle().apply { variants.forEach { (k, v) -> putString(k, v) } })
        super.onSaveInstanceState(out)
    }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (busy) return
        if (account != null) goInbox() else super.onBackPressed()
    }

    private fun goInbox() {
        stopEditPoll()
        disconnectLive()
        account = null
        activeTab = null
        adapter.submitList(emptyList())
        refresh()
    }

    private fun openAccount(username: String, initialTab: ReviewTab? = null) {
        if (busy) return
        stopEditPoll()
        disconnectLive()
        account = username
        activeTab = initialTab
        adapter.submitList(emptyList())
        refresh()
    }

    private fun selectTab(tab: ReviewTab) {
        if (activeTab == tab) return
        if (tab != ReviewTab.LIVE) disconnectLive()
        activeTab = tab
        val name = account ?: return
        val currentData = data ?: return
        renderReview(currentData, name)
        if (tab != ReviewTab.LIVE) list.scrollToPosition(0)
    }

    private enum class BannerKind { MUTED, INFO, WARN, ERROR }

    private fun showBanner(text: String?, kind: BannerKind = BannerKind.MUTED) {
        if (text.isNullOrBlank()) {
            statusBanner.visibility = View.GONE
            return
        }
        statusBanner.visibility = View.VISIBLE
        statusBanner.text = text
        when (kind) {
            BannerKind.MUTED -> {
                statusBanner.background = null
                statusBanner.setPadding(dp(2), 0, dp(2), dp(2))
                statusBanner.setTextColor(textMuted)
            }
            BannerKind.INFO -> {
                statusBanner.background = roundedBox(accentBg, accentBorder, 10)
                statusBanner.setPadding(dp(12), dp(8), dp(12), dp(8))
                statusBanner.setTextColor(accent)
            }
            BannerKind.WARN -> {
                statusBanner.background = roundedBox(warnBg, warnBorder, 10)
                statusBanner.setPadding(dp(12), dp(8), dp(12), dp(8))
                statusBanner.setTextColor(warnText)
            }
            BannerKind.ERROR -> {
                statusBanner.background = roundedBox(rejectBg, rejectBorder, 10)
                statusBanner.setPadding(dp(12), dp(8), dp(12), dp(8))
                statusBanner.setTextColor(rejectText)
            }
        }
    }

    private fun <T> request(
        message: String,
        work: () -> T,
        onFailure: (Throwable) -> Unit = {
            showBanner("${it.message ?: "Couldn't reach igbot."}\nYour drafts are safe. Swipe down to reconnect before retrying.", BannerKind.ERROR)
        },
        done: (T) -> Unit,
    ) {
        if (busy) return
        val token = ++generation
        busy = true
        if (data != null) showBanner(message, BannerKind.INFO)
        io.execute {
            val result = runCatching(work)
            runOnUiThread {
                if (isDestroyed || token != generation) return@runOnUiThread
                busy = false
                swipe.isEnabled = true
                swipe.isRefreshing = false
                result.onSuccess(done).onFailure(onFailure)
            }
        }
    }

    private data class Loaded(val server: Server, val account: String?, val data: JSONObject)

    private fun refresh() {
        if (busy) return
        val saved = settings.server
        val name = account
        if (data == null) {
            content.visibility = View.GONE
            connectionScreen.visibility = View.VISIBLE
            connectionSpinner.visibility = if (swipe.isRefreshing) View.GONE else View.VISIBLE
            connectionMessage.text = "Finding igbot on your Wi-Fi…"
        } else {
            swipe.isRefreshing = true
        }
        request("Refreshing…", {
            val server = Api.connect(this, saved) { message ->
                runOnUiThread {
                    if (!isDestroyed) {
                        if (data == null) connectionMessage.text = message
                        else showBanner(message, BannerKind.WARN)
                    }
                }
            }
            val selected = if (saved.isNotBlank() && saved != server.url) null else name
            val result = if (selected == null) Api(this, server.url).inbox() else Api(this, server.url).json("/review/${Api.segment(selected)}")
            Loaded(server, selected, result)
        }, onFailure = {
            connectionSpinner.visibility = View.GONE
            val message = "${it.message ?: "Couldn't connect to igbot."}\n\nSwipe down to retry"
            if (data == null) connectionMessage.text = message else showBanner(message, BannerKind.ERROR)
        }) { loaded ->
            if (saved != loaded.server.url) {
                synchronized(InboxWorker.lock) { settings.save(loaded.server.url, settings.threshold, settings.enabled) }
                cache.evictAll()
                adapter.submitList(emptyList())
            }
            lastServerName = loaded.server.name
            account = loaded.account
            val selected = loaded.account
            val result = loaded.data
            data = result
            connectionScreen.visibility = View.GONE
            content.visibility = View.VISIBLE
            InboxWorker.schedule(this)
            if (settings.enabled && Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !settings.prefs.getBoolean("notificationAsked", false)
            ) {
                settings.prefs.edit().putBoolean("notificationAsked", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
            if (selected == null) renderInbox(result) else renderReview(result, selected)
        }
    }

    private fun renderInbox(result: JSONObject) {
        disconnectLive()
        livePanel.visibility = View.GONE
        list.visibility = View.VISIBLE
        backButton.visibility = View.GONE
        headingDot.visibility = View.GONE
        runsBtn.visibility = View.GONE
        tabBarScroll.visibility = View.GONE
        queueBar.visibility = View.GONE
        tabMetaBar.visibility = View.GONE
        if (result.optString("service") != "igbot" || result.optInt("apiVersion") != 1) {
            heading.text = "igbot"
            headerBadge.visibility = View.GONE
            headingMeta.visibility = View.GONE
            showBanner("Update the igbot server to use the Android app.", BannerKind.ERROR)
            return
        }
        val total = result.getInt("total")
        heading.text = "igbot"
        headerBadge.visibility = View.VISIBLE
        if (total > 0) {
            headerBadge.text = "$total waiting"
            headerBadge.background = roundedBox(accentBg, accentBorder, 999)
            headerBadge.setTextColor(accent)
        } else {
            headerBadge.text = "All caught up"
            headerBadge.background = roundedBox(approveBg, approveBorder, 999)
            headerBadge.setTextColor(approveText)
        }
        headingMeta.visibility = View.VISIBLE
        headingMeta.text = "$lastServerName · notify at ${settings.threshold}"

        when {
            !settings.enabled -> showBanner("Queue reminders are paused in Settings.", BannerKind.WARN)
            !InboxWorker.allowed(this) -> showBanner("Notifications are off. Enable them in Settings to get alerts.", BannerKind.WARN)
            else -> showBanner(null)
        }
        synchronized(InboxWorker.lock) {
            if (total < settings.threshold) {
                settings.reminder(ReminderPolicy.State())
                getSystemService(NotificationManager::class.java).cancel(InboxWorker.NOTIFICATION)
            }
        }
        val accountsList = result.getJSONArray("accounts").objects()
        renderInboxQuickActions(accountsList)
        val rows = accountsList
            .sortedByDescending { it.getInt("total") }
            .map { Card("account", it.getString("username"), it.toString(), "", if (it.getString("username") in startingAccounts) "starting" else "") }
        if (rows.isEmpty()) {
            adapter.submitList(listOf(Card("empty", "inbox", JSONObject()
                .put("title", "No accounts yet")
                .put("subtitle", "Add an Instagram account on your computer to start reviewing here.")
                .toString())))
        } else {
            adapter.submitList(rows)
        }
    }

    private fun renderInboxQuickActions(accountsList: List<JSONObject>) {
        inboxActionsRow.removeAllViews()
        if (accountsList.isEmpty()) {
            inboxActionsBar.visibility = View.GONE
            return
        }
        val stopped = mutableListOf<String>()
        val running = mutableListOf<String>()
        var startingCount = 0
        for (a in accountsList) {
            val u = a.getString("username")
            val st = if (u in startingAccounts) "STARTING" else a.optString("status", "STOPPED")
            when (st) {
                "STARTING" -> startingCount++
                "IDLE", "BUSY", "NEEDS_HUMAN" -> running.add(u)
                else -> stopped.add(u)
            }
        }
        inboxActionsBar.visibility = View.VISIBLE
        var added = false
        fun addAction(view: View) {
            inboxActionsRow.addView(view, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                if (added) marginStart = dp(8)
            })
            added = true
        }
        if (stopped.isNotEmpty()) {
            val labelText = if (stopped.size == accountsList.size) "Start all (${stopped.size})" else "Start ${stopped.size} stopped"
            addAction(compactButton(labelText, approveBg, approveBorder, approveText) {
                startAccountsBatch(stopped)
            })
        }
        if (startingCount > 0) {
            addAction(pill("Starting $startingCount…", accentBg, accentBorder, accent))
        }
        if (running.isNotEmpty()) {
            addAction(compactButton("Run all…", accentBg, accentBorder, accent) {
                runAllDialog(running)
            })
            val stopLabel = if (running.size == accountsList.size) "Stop all" else "Stop ${running.size}"
            addAction(compactButton(stopLabel, rejectBg, rejectBorder, rejectText) {
                AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setMessage("Stop ${if (running.size == 1) "@${running[0]}" else "all ${running.size} running accounts"}?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Stop") { _, _ -> stopAccountsBatch(running) }
                    .show()
            })
        }
    }

    private fun startAccountsBatch(usernames: List<String>) {
        val toStart = usernames.filter { it !in startingAccounts }
        if (toStart.isEmpty()) return
        val base = settings.server
        startingAccounts.addAll(toStart)
        if (account == null) data?.let { renderInbox(it) }
        val remaining = java.util.concurrent.atomic.AtomicInteger(toStart.size)
        val failures = java.util.Collections.synchronizedList(mutableListOf<String>())
        for (u in toStart) {
            agentOps.execute {
                val res = runCatching { Api(this, base).postText("/agents/start", JSONObject().put("username", u), timeout = 90000) }
                res.onFailure { failures.add("@$u: ${it.message ?: "failed"}") }
                runOnUiThread {
                    startingAccounts.remove(u)
                    if (isDestroyed) return@runOnUiThread
                    val left = remaining.decrementAndGet()
                    if (account == null) {
                        if (left == 0 && failures.isNotEmpty()) {
                            showBanner(failures.joinToString("\n"), BannerKind.ERROR)
                        }
                        if (!busy) refresh() else data?.let { renderInbox(it) }
                    }
                }
            }
        }
    }

    private fun stopAccountsBatch(usernames: List<String>) {
        if (usernames.isEmpty()) return
        val base = settings.server
        showBanner("Stopping ${usernames.size} account${if (usernames.size == 1) "" else "s"}…", BannerKind.INFO)
        agentOps.execute {
            for (u in usernames) {
                runCatching { Api(this, base).postText("/agents/stop", JSONObject().put("username", u), timeout = 20000) }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (account == null && !busy) refresh()
            }
        }
    }

    private fun runAllDialog(running: List<String>) {
        val labels = ReviewTabs.SCHEDULE_TASKS.map { it.second }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Run on ${running.size} running account${if (running.size == 1) "" else "s"}")
            .setItems(labels) { _, which ->
                val (task, taskLabel) = ReviewTabs.SCHEDULE_TASKS[which]
                val base = settings.server
                showBanner("Queuing $taskLabel on ${running.size} account${if (running.size == 1) "" else "s"}…", BannerKind.INFO)
                agentOps.execute {
                    var ok = 0
                    val skipped = mutableListOf<String>()
                    for (u in running) {
                        val res = runCatching { Api(this, base).json("/review/${Api.segment(u)}/run/${Api.segment(task)}", "POST", JSONObject()) }
                        if (res.isSuccess) ok++ else skipped.add("@$u (${res.exceptionOrNull()?.message ?: "skipped"})")
                    }
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        val summary = buildString {
                            append("$taskLabel queued on $ok/${running.size}")
                            if (skipped.isNotEmpty()) append(" · ").append(skipped.joinToString(", "))
                        }
                        showBanner(summary, if (ok > 0) BannerKind.INFO else BannerKind.WARN)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun statusDotColor(rawStatus: String): Int = when (rawStatus) {
        "IDLE" -> Color.parseColor("#4ADE80")
        "NEEDS_HUMAN" -> Color.parseColor("#FBBF24")
        "ERROR" -> Color.parseColor("#F87171")
        "STARTING", "BUSY" -> accent
        else -> textMuted
    }

    private fun statusHumanLabel(rawStatus: String): String = when (rawStatus) {
        "NEEDS_HUMAN" -> "Needs check"
        "STOPPED" -> "Not running"
        "STARTING" -> "Starting…"
        "BUSY" -> "Working"
        "IDLE" -> "Running"
        else -> rawStatus.lowercase().replace('_', ' ')
    }

    private fun renderReview(result: JSONObject, name: String) {
        backButton.visibility = View.VISIBLE
        runsBtn.visibility = View.VISIBLE
        inboxActionsBar.visibility = View.GONE
        tabBarScroll.visibility = View.VISIBLE
        headerBadge.visibility = View.GONE
        heading.text = "@$name"
        showBanner(null)

        val rawStatus = if (name in startingAccounts) "STARTING" else result.optString("agentStatus", "STOPPED")
        headingDot.visibility = View.VISIBLE
        headingDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(statusDotColor(rawStatus)) }

        val queueItems = result.optJSONArray("queue")?.objects().orEmpty()
        val queuedKeys = queueItems.map { it.optString("key") }.toSet()
        val editsObj = result.optJSONObject("edits")
        val notesRunning = result.optJSONObject("notes")?.optJSONObject("state")?.optBoolean("running") == true
        if (hasRunningEdits(result) || queueItems.isNotEmpty() || notesRunning) scheduleEditPoll() else stopEditPoll()

        val allThreads = result.optJSONArray("threads")?.objects().orEmpty()
        val allComments = result.optJSONArray("comments")?.objects().orEmpty()
        val allSuggestions = result.optJSONArray("suggestions")?.objects().orEmpty()
        val sourceCounts = allThreads.groupingBy { it.optString("source") }.eachCount()

        val waitingCounts = linkedMapOf(
            ReviewTab.POSTS to allThreads.count { ReviewTabs.shouldShow(ReviewTab.POSTS, it.optString("status", "pending"), false, false) },
            ReviewTab.COMMENTS to allComments.count { ReviewTabs.shouldShow(ReviewTab.COMMENTS, it.optString("status", "pending"), false, false) },
            ReviewTab.FOLLOWS to allSuggestions.count {
                ReviewTabs.shouldShow(ReviewTab.FOLLOWS, it.optString("status", "pending"), "follow:${it.optString("username")}" in queuedKeys, false)
            },
        )
        val totalWaiting = waitingCounts.values.sum()
        val approvedPosts = allThreads.count { it.optString("status") == "approved" }
        val approvedComments = allComments.count { it.optString("status") == "approved" }
        val queuedFollows = allSuggestions.count { it.optString("status", "pending") == "pending" && "follow:${it.optString("username")}" in queuedKeys }
        val likesToday = result.optInt("likesToday", 0)
        val likesPerDay = result.optInt("likesPerDay", 40)

        val currentTab = activeTab ?: ReviewTabs.defaultTab(waitingCounts).also { activeTab = it }
        updateTabBar(currentTab, waitingCounts)

        // Coalesced 1-line account header meta (status + active job or likes)
        val runningJob = queueItems.firstOrNull { it.optString("state") == "running" }?.optString("label")
        headingMeta.visibility = View.VISIBLE
        headingMeta.text = buildString {
            append(statusHumanLabel(rawStatus))
            if (!runningJob.isNullOrBlank()) append(" · ").append(runningJob)
            else append(" · ").append("$likesToday/$likesPerDay likes")
        }

        // Compact active queue strip (only when jobs are queued or running)
        renderQueueStrip(queueItems)

        if (currentTab == ReviewTab.LIVE) {
            tabMetaBar.visibility = View.GONE
            list.visibility = View.GONE
            livePanel.visibility = View.VISIBLE
            if (liveSocket == null || liveConnectedAccount != name) connectLive(name)
            return
        }

        if (currentTab == ReviewTab.STATS) {
            disconnectLive()
            livePanel.visibility = View.GONE
            tabMetaBar.visibility = View.GONE
            list.visibility = View.VISIBLE
            submitStatsCards(result.optJSONObject("stats"))
            return
        }

        disconnectLive()
        livePanel.visibility = View.GONE
        list.visibility = View.VISIBLE
        tabMetaBar.visibility = View.VISIBLE
        tabMetaText.text = when (currentTab) {
            ReviewTab.POSTS -> if (approvedPosts < 5) "$approvedPosts approved · needs ${5 - approvedPosts} more for carousel" else "$approvedPosts approved · ready for carousel"
            ReviewTab.COMMENTS -> "$approvedComments approved · posts up to 5 at a time"
            ReviewTab.FOLLOWS -> if (queuedFollows > 0) "$queuedFollows follow${if (queuedFollows == 1) "" else "s"} queued" else "Follows run right away"
            ReviewTab.STATS, ReviewTab.LIVE -> ""
        }
        showDoneChip.text = if (showDone) "Showing all" else "Show done"
        showDoneChip.background = rippleBox(if (showDone) accentBg else surfaceAltColor, if (showDone) accentBorder else borderColor, 999)
        showDoneChip.setTextColor(if (showDone) accent else textSecondary)

        val visible = when (currentTab) {
            ReviewTab.POSTS -> allThreads
                .filter { ReviewTabs.shouldShow(ReviewTab.POSTS, it.optString("status", "pending"), false, showDone) }
                .withIndex()
                .sortedWith(compareBy({ ReviewTabs.statusRank(it.value.optString("status", "pending")) }, { it.index }))
                .map { (_, obj) ->
                    val id = obj.optString("id")
                    val srcCount = sourceCounts[obj.optString("source")] ?: 1
                    Card("threads", id, obj.toString(), editsObj?.optJSONObject(id)?.toString().orEmpty(), if (srcCount > 1) srcCount.toString() else "")
                }
            ReviewTab.COMMENTS -> allComments
                .filter { ReviewTabs.shouldShow(ReviewTab.COMMENTS, it.optString("status", "pending"), false, showDone) }
                .withIndex()
                .sortedWith(compareBy({ ReviewTabs.statusRank(it.value.optString("status", "pending")) }, { it.index }))
                .map { (_, obj) -> Card("comments", obj.optString("id"), obj.toString()) }
            ReviewTab.FOLLOWS -> allSuggestions
                .filter {
                    val isQ = "follow:${it.optString("username")}" in queuedKeys
                    ReviewTabs.shouldShow(ReviewTab.FOLLOWS, it.optString("status", "pending"), isQ, showDone)
                }
                .withIndex()
                .sortedWith(compareBy({ ReviewTabs.statusRank(it.value.optString("status", "pending")) }, { it.index }))
                .map { (_, obj) ->
                    val u = obj.optString("username")
                    Card("suggestions", u, obj.toString(), "", if ("follow:$u" in queuedKeys) "queued" else "")
                }
            ReviewTab.STATS, ReviewTab.LIVE -> emptyList()
        }

        if (visible.isEmpty()) {
            val next = ReviewTabs.nextTabWithItems(currentTab, waitingCounts)
            val emptyPayload = JSONObject().apply {
                if (totalWaiting == 0) {
                    put("title", "All caught up")
                    put("subtitle", "Approved items stay on their posting schedule.")
                    put("action", "inbox")
                    put("actionLabel", "Back to Inbox")
                } else if (next != null) {
                    val nextCount = waitingCounts[next] ?: 0
                    put("title", "No ${currentTab.label.lowercase()} waiting")
                    put("subtitle", "You still have $nextCount ${next.label.lowercase()} waiting to review.")
                    put("action", next.kind)
                    put("actionLabel", "Review $nextCount ${next.label.lowercase()} →")
                } else {
                    put("title", "Nothing here yet")
                    put("subtitle", "Tap ⚡ in the top bar to find more.")
                }
            }
            adapter.submitList(listOf(Card("empty", currentTab.kind, emptyPayload.toString())))
        } else {
            adapter.submitList(visible)
        }
    }

    private fun renderQueueStrip(queueItems: List<JSONObject>) {
        queueChips.removeAllViews()
        if (queueItems.isEmpty()) {
            queueBar.visibility = View.GONE
            return
        }
        queueBar.visibility = View.VISIBLE
        for ((idx, job) in queueItems.withIndex()) {
            val running = job.optString("state") == "running"
            val jobId = job.optString("id")
            val labelText = job.optString("label")
            val chip = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBox(if (running) accentBg else surfaceColor, if (running) accentBorder else borderColor, 999)
                setPadding(dp(10), dp(5), dp(if (running) 10 else 6), dp(5))
            }
            chip.addView(TextView(this).apply {
                text = if (running) "● $labelText" else labelText
                textSize = 12f
                setTextColor(if (running) accent else textSecondary)
                setTypeface(null, if (running) Typeface.BOLD else Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            if (!running) {
                chip.addView(TextView(this).apply {
                    text = "✕"
                    textSize = 12f
                    setTextColor(textMuted)
                    setPadding(dp(8), 0, dp(4), 0)
                    contentDescription = "Cancel $labelText"
                    setOnClickListener { if (!busy) cancelQueuedJob(jobId) }
                })
            }
            queueChips.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                if (idx > 0) marginStart = dp(6)
            })
        }
    }

    private fun cancelQueuedJob(jobId: String) {
        val name = account ?: return
        val api = Api(this, settings.server)
        request("Removing from queue…", {
            api.json("/review/${Api.segment(name)}/queue/${Api.segment(jobId)}", "DELETE")
            api.json("/review/${Api.segment(name)}")
        }) {
            data = it
            renderReview(it, name)
        }
    }

    private fun triggerRun(task: String) {
        val name = account ?: return
        val api = Api(this, settings.server)
        request("Queuing task…", {
            api.json("/review/${Api.segment(name)}/run/${Api.segment(task)}", "POST", JSONObject())
            api.json("/review/${Api.segment(name)}")
        }) {
            data = it
            renderReview(it, name)
        }
    }

    private fun runsDialog() {
        val name = account ?: return
        val current = data ?: return
        val rawStatus = if (name in startingAccounts) "STARTING" else current.optString("agentStatus", "STOPPED")
        val live = rawStatus in listOf("IDLE", "BUSY", "NEEDS_HUMAN")
        val queueItems = current.optJSONArray("queue")?.objects().orEmpty()
        val queuedKeys = queueItems.map { it.optString("key") }.toSet()
        val approvedPosts = current.optJSONArray("threads")?.objects()?.count { it.optString("status") == "approved" } ?: 0
        val approvedComments = current.optJSONArray("comments")?.objects()?.count { it.optString("status") == "approved" } ?: 0
        val runMessage = current.optJSONObject("run")?.optString("message").orEmpty()

        val box = column().apply {
            setBackgroundColor(surfaceColor)
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }

        // Browser status + Start / Stop
        val statusCard = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox(surfaceAltColor, borderColor, 12)
            setPadding(dp(12), dp(10), dp(10), dp(10))
        }
        statusCard.addView(View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(statusDotColor(rawStatus)) }
        }, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
        statusCard.addView(TextView(this).apply {
            text = statusHumanLabel(rawStatus)
            textSize = 14f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        lateinit var dialog: AlertDialog
        val toggleBtn = when {
            rawStatus == "STARTING" -> compactButton("Starting…", ghostBg, ghostBorder, textMuted) {}
            live -> compactButton("Stop", rejectBg, rejectBorder, rejectText) {
                dialog.dismiss()
                stopLiveAccount(name)
            }
            else -> compactButton("Start", approveBg, approveBorder, approveText) {
                dialog.dismiss()
                startLiveAccount(name)
            }
        }
        statusCard.addView(toggleBtn)
        box.addView(statusCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        if (runMessage.isNotBlank()) {
            box.addView(TextView(this).apply {
                text = runMessage
                textSize = 12.5f
                setTextColor(textSecondary)
                setLineSpacing(0f, 1.2f)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }

        // Find section
        box.addView(label("Find", 12.5f, textMuted, bold = true), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14); bottomMargin = dp(6) })
        val findRow = row()
        val findTasks = listOf("content" to "Posts", "comments" to "Comments", "follows" to "Accounts")
        for ((idx, pair) in findTasks.withIndex()) {
            val (task, title) = pair
            val inQueue = "run:$task" in queuedKeys
            val enabled = live && !inQueue
            val btn = styledButton(
                if (inQueue) "$title · queued" else title,
                if (enabled) accentBg else surfaceAltColor,
                if (enabled) accentBorder else borderColor,
                if (enabled) accent else textMuted,
            ) {
                if (enabled) {
                    dialog.dismiss()
                    triggerRun(task)
                }
            }.apply { textSize = 13f; setPadding(dp(8), dp(10), dp(8), dp(10)) }
            findRow.addView(btn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx > 0) marginStart = dp(6) })
        }
        box.addView(findRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Do section (coalesces approved counts directly into buttons)
        box.addView(label("Do", 12.5f, textMuted, bold = true), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14); bottomMargin = dp(6) })
        val doTasks = listOf(
            Triple("post", "Post carousel · $approvedPosts/5 approved", live && approvedPosts >= 5 && "run:post" !in queuedKeys),
            Triple("postComments", "Post comments · $approvedComments approved", live && approvedComments > 0 && "run:postComments" !in queuedKeys),
        )
        for ((idx, triple) in doTasks.withIndex()) {
            val (task, title, enabled) = triple
            val inQueue = "run:$task" in queuedKeys
            val btn = styledButton(
                if (inQueue) "$title (queued)" else title,
                if (enabled) ghostBg else surfaceAltColor,
                if (enabled) ghostBorder else borderColor,
                if (enabled) textPrimary else textMuted,
            ) {
                if (enabled) {
                    dialog.dismiss()
                    triggerRun(task)
                }
            }.apply { textSize = 13.5f; setPadding(dp(12), dp(10), dp(12), dp(10)) }
            box.addView(btn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (idx > 0) topMargin = dp(6) })
        }

        if (!live) {
            box.addView(label("Start the browser above to run tasks.", 12f, textMuted), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }

        if (queueItems.isNotEmpty()) {
            box.addView(label("Queue (${queueItems.size})", 12.5f, textMuted, bold = true), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14); bottomMargin = dp(6) })
            for (job in queueItems) {
                val running = job.optString("state") == "running"
                val jobId = job.optString("id")
                val rowView = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBox(surfaceAltColor, if (running) accentBorder else borderColor, 10)
                    setPadding(dp(10), dp(8), dp(8), dp(8))
                }
                rowView.addView(TextView(this).apply {
                    text = job.optString("label")
                    textSize = 13f
                    setTextColor(if (running) accent else textPrimary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                rowView.addView(
                    if (running) pill("Running", accentBg, accentBorder, accent)
                    else compactButton("Cancel", rejectBg, rejectBorder, rejectText) {
                        dialog.dismiss()
                        cancelQueuedJob(jobId)
                    },
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) },
                )
                box.addView(rowView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
            }
        }

        dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Run · @$name")
            .setView(ScrollView(this).apply { setBackgroundColor(surfaceColor); addView(box) })
            .setPositiveButton("Close", null)
            .create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent) }
        dialog.show()
    }

    private fun accountSettingsDialog() {
        val name = account ?: return
        val current = data ?: return
        val root = column().apply {
            setBackgroundColor(surfaceColor)
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }

        // Segmented switcher: Persona | Notes | Schedule | Limits
        val segTray = row().apply {
            background = roundedBox(surfaceAltColor, borderColor, 10)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val paneNames = listOf("Persona", "Notes", "Schedule", "Limits")
        val panes = mutableListOf<LinearLayout>()
        val segTabs = mutableListOf<TextView>()

        fun showPane(index: Int) {
            for (i in panes.indices) {
                panes[i].visibility = if (i == index) View.VISIBLE else View.GONE
                val on = i == index
                segTabs[i].background = if (on) roundedBox(Color.parseColor("#24344B"), Color.parseColor("#3B5A84"), 8) else null
                segTabs[i].setTextColor(if (on) textPrimary else textSecondary)
                segTabs[i].setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        for ((i, title) in paneNames.withIndex()) {
            val tv = TextView(this).apply {
                text = title
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener { showPane(i) }
            }
            segTabs.add(tv)
            segTray.addView(tv, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        root.addView(segTray, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) })

        // Pane 0: Persona
        val personaPane = column()
        val personaInput = styledInput(
            initial = current.optString("persona"),
            placeholder = "Describe the page's voice and niche…",
            description = "Persona",
            singleLine = false,
            type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
        ).apply { minLines = 6; maxLines = 12; filters = arrayOf(InputFilter.LengthFilter(10000)) }
        val personaStatus = label("", 12.5f, textSecondary)
        val savePersonaBtn = styledButton("Save persona", approveBg, approveBorder, approveText) {
            personaStatus.text = "Saving…"; personaStatus.setTextColor(accent)
            val textVal = personaInput.text.toString()
            agentOps.execute {
                val res = runCatching {
                    val api = Api(this, settings.server)
                    api.json("/review/${Api.segment(name)}/persona", "PUT", JSONObject().put("text", textVal))
                    api.json("/review/${Api.segment(name)}")
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    res.onSuccess { fresh ->
                        personaStatus.text = "Saved"; personaStatus.setTextColor(approveText)
                        if (account == name) { data = fresh; renderReview(fresh, name) }
                    }.onFailure { err ->
                        personaStatus.text = err.message ?: "Failed to save"; personaStatus.setTextColor(rejectText)
                    }
                }
            }
        }
        personaPane.addView(personaInput)
        personaPane.addView(savePersonaBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        personaPane.addView(personaStatus, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        panes.add(personaPane)
        root.addView(personaPane)

        // Pane 1: Learned Notes
        val notesPane = column()
        val notesObj = current.optJSONObject("notes") ?: JSONObject()
        val notesStateObj = notesObj.optJSONObject("state")
        val updatedAt = notesObj.optString("updatedAt").takeIf { it.isNotBlank() && it != "null" }
        val since = notesObj.optInt("since", 0)
        val notesMeta = label(
            when {
                notesStateObj?.optBoolean("running") == true -> notesStateObj.optString("message").ifBlank { "Claude is updating the notes…" }
                !notesStateObj?.optString("message").isNullOrBlank() -> notesStateObj!!.optString("message")
                updatedAt != null -> {
                    val who = if (notesObj.optString("by") == "user") "You edited" else "Claude updated"
                    "$who ${ReviewTabs.formatTimestamp(updatedAt)} · $since new decision${if (since == 1) "" else "s"}"
                }
                else -> "Not generated yet · $since decision${if (since == 1) "" else "s"} so far"
            },
            12.5f,
            if (notesStateObj?.optBoolean("running") == true) accent else textSecondary,
        )
        var notesDirty = false
        val notesInput = styledInput(
            initial = notesObj.optString("text"),
            placeholder = "What Claude learned from your approvals & rejections…",
            description = "Notes",
            singleLine = false,
            type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
        ).apply {
            minLines = 7; maxLines = 12; filters = arrayOf(InputFilter.LengthFilter(4000))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { notesDirty = true }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        val notesBtns = row()
        notesBtns.addView(
            styledButton("Update AI notes", ghostBg, ghostBorder, accent) {
                val go = {
                    notesMeta.text = "Claude is updating the notes…"; notesMeta.setTextColor(accent)
                    agentOps.execute {
                        val res = runCatching {
                            val api = Api(this, settings.server)
                            api.json("/review/${Api.segment(name)}/notes/refresh", "POST", JSONObject())
                            api.json("/review/${Api.segment(name)}")
                        }
                        runOnUiThread {
                            if (isDestroyed) return@runOnUiThread
                            res.onSuccess { fresh ->
                                notesDirty = false
                                notesMeta.text = "Updating in background…"; notesMeta.setTextColor(accent)
                                if (account == name) { data = fresh; renderReview(fresh, name) }
                            }.onFailure { err ->
                                notesMeta.text = err.message ?: "Failed"; notesMeta.setTextColor(rejectText)
                            }
                        }
                    }
                }
                if (notesDirty) {
                    AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setMessage("Claude will rewrite notes from your decisions and overwrite unsaved edits. Continue?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Update") { _, _ -> go() }
                        .show()
                } else go()
            }.apply { textSize = 13f },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
        )
        notesBtns.addView(
            styledButton("Save notes", approveBg, approveBorder, approveText) {
                notesMeta.text = "Saving…"; notesMeta.setTextColor(accent)
                val textVal = notesInput.text.toString()
                agentOps.execute {
                    val res = runCatching {
                        val api = Api(this, settings.server)
                        api.json("/review/${Api.segment(name)}/notes", "PUT", JSONObject().put("text", textVal))
                        api.json("/review/${Api.segment(name)}")
                    }
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        res.onSuccess { fresh ->
                            notesDirty = false
                            notesMeta.text = "Saved"; notesMeta.setTextColor(approveText)
                            if (account == name) { data = fresh; renderReview(fresh, name) }
                        }.onFailure { err ->
                            notesMeta.text = err.message ?: "Failed"; notesMeta.setTextColor(rejectText)
                        }
                    }
                }
            }.apply { textSize = 13f },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        notesPane.addView(notesMeta, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
        notesPane.addView(notesInput)
        notesPane.addView(notesBtns, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        panes.add(notesPane)
        root.addView(notesPane)

        // Pane 2: Cron Schedule + nextRuns
        val schedulePane = column()
        schedulePane.addView(label("Cron (min hr day mon dow). Blank = off.", 12f, textMuted), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
        val scheduleObj = current.optJSONObject("schedule") ?: JSONObject()
        val nextObj = current.optJSONObject("nextRuns") ?: JSONObject()
        val cronInputs = linkedMapOf<String, EditText>()
        val nextLabels = linkedMapOf<String, TextView>()
        for ((task, taskLabel) in ReviewTabs.SCHEDULE_TASKS) {
            val headRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
            headRow.addView(TextView(this).apply {
                text = taskLabel
                textSize = 13f
                setTextColor(textPrimary)
                setTypeface(null, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val nextIso = nextObj.optString(task).takeIf { it.isNotBlank() && it != "null" }
            val nextTv = TextView(this).apply {
                text = ReviewTabs.formatNextRun(nextIso)
                textSize = 11.5f
                setTextColor(if (nextIso != null) accent else textMuted)
            }
            nextLabels[task] = nextTv
            headRow.addView(nextTv)
            schedulePane.addView(headRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })

            val input = styledInput(
                initial = scheduleObj.optString(task),
                placeholder = "off (e.g. 0 10,19 * * *)",
                description = "$taskLabel schedule",
                singleLine = true,
                type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            ).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            cronInputs[task] = input
            schedulePane.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(3) })
        }
        val schedStatus = label("", 12.5f, textSecondary)
        schedulePane.addView(
            styledButton("Save schedule", approveBg, approveBorder, approveText) {
                schedStatus.text = "Saving…"; schedStatus.setTextColor(accent)
                val payload = JSONObject()
                cronInputs.forEach { (k, v) -> payload.put(k, v.text.toString().trim()) }
                agentOps.execute {
                    val res = runCatching {
                        val api = Api(this, settings.server)
                        val saved = api.json("/review/${Api.segment(name)}/schedule", "PUT", JSONObject().put("schedule", payload))
                        val fresh = api.json("/review/${Api.segment(name)}")
                        saved to fresh
                    }
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        res.onSuccess { (saved, fresh) ->
                            val newSched = saved.optJSONObject("schedule")
                            val newNext = saved.optJSONObject("nextRuns")
                            for ((task, _) in ReviewTabs.SCHEDULE_TASKS) {
                                cronInputs[task]?.setText(newSched?.optString(task).orEmpty())
                                val iso = newNext?.optString(task)?.takeIf { it.isNotBlank() && it != "null" }
                                nextLabels[task]?.text = ReviewTabs.formatNextRun(iso)
                                nextLabels[task]?.setTextColor(if (iso != null) accent else textMuted)
                            }
                            schedStatus.text = "Saved"; schedStatus.setTextColor(approveText)
                            if (account == name) { data = fresh; renderReview(fresh, name) }
                        }.onFailure { err ->
                            schedStatus.text = err.message ?: "Invalid cron"; schedStatus.setTextColor(rejectText)
                        }
                    }
                }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) },
        )
        schedulePane.addView(schedStatus, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        panes.add(schedulePane)
        root.addView(schedulePane)

        // Pane 3: how much may wait for approval, and what the account does on its own
        val limitsPane = column()
        val limitsStatus = label("", 12.5f, textSecondary)
        fun saveSetting(path: String, body: JSONObject) {
            limitsStatus.text = "Saving…"; limitsStatus.setTextColor(accent)
            agentOps.execute {
                val res = runCatching {
                    val api = Api(this, settings.server)
                    api.json("/review/${Api.segment(name)}/$path", "PUT", body)
                    api.json("/review/${Api.segment(name)}")
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    res.onSuccess { fresh ->
                        limitsStatus.text = "Saved"; limitsStatus.setTextColor(approveText)
                        if (account == name) { data = fresh; renderReview(fresh, name) }
                    }.onFailure { limitsStatus.text = it.message ?: "Failed to save"; limitsStatus.setTextColor(rejectText) }
                }
            }
        }
        fun numberInput(value: String, description: String) = styledInput(
            initial = value,
            placeholder = "1 to 200",
            description = description,
            singleLine = true,
            type = InputType.TYPE_CLASS_NUMBER,
        )
        fun number(input: EditText) = input.text.toString().toIntOrNull() ?: 0
        fun rowParams(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

        limitsPane.addView(label("Stops finding more while this many are already waiting for your approval.", 12f, textMuted))
        val limitsObj = current.optJSONObject("limits") ?: JSONObject()
        val limitInputs = linkedMapOf<String, EditText>()
        for ((task, title) in ReviewTabs.LIMITS) {
            limitsPane.addView(label(title, 13f, textPrimary), rowParams(6))
            val input = numberInput(limitsObj.optString(task), title)
            limitInputs[task] = input
            limitsPane.addView(input, rowParams(3))
        }
        limitsPane.addView(styledButton("Save limits", approveBg, approveBorder, approveText) {
            val payload = JSONObject()
            limitInputs.forEach { (k, v) -> payload.put(k, number(v)) }
            saveSetting("limits", JSONObject().put("limits", payload))
        }, rowParams(10))

        limitsPane.addView(label("Auto-publish: does these without your approval, up to the number a day. Pictures go out as their modified version if they have one. A post is one carousel.", 12f, textMuted), rowParams(18))
        val autoObj = current.optJSONObject("auto") ?: JSONObject()
        val autoInputs = linkedMapOf<String, Pair<android.widget.CheckBox, EditText>>()
        for ((task, title) in ReviewTabs.AUTO) {
            val saved = autoObj.optJSONObject(task) ?: JSONObject()
            val toggle = android.widget.CheckBox(this).apply {
                text = title
                textSize = 14f
                setTextColor(textPrimary)
                isChecked = saved.optBoolean("on", false)
            }
            val perDay = numberInput(saved.optString("perDay"), "$title, most a day")
            autoInputs[task] = toggle to perDay
            limitsPane.addView(toggle, rowParams(6))
            limitsPane.addView(perDay, rowParams(3))
        }
        limitsPane.addView(label("Likes a day at most. Posts are liked while looking for ones to comment on.", 12f, textMuted), rowParams(10))
        val likesInput = numberInput(autoObj.optString("likesPerDay"), "Likes, most a day")
        limitsPane.addView(likesInput, rowParams(3))
        fun saveAuto() {
            val payload = JSONObject()
            autoInputs.forEach { (k, v) -> payload.put(k, JSONObject().put("on", v.first.isChecked).put("perDay", number(v.second))) }
            payload.put("likesPerDay", likesInput.text.toString().toIntOrNull() ?: -1)
            saveSetting("auto", JSONObject().put("auto", payload))
        }
        // Switches save at once; numbers when the button is pressed, as a dialog can close mid-typing.
        autoInputs.values.forEach { (toggle, _) -> toggle.setOnClickListener { saveAuto() } }
        limitsPane.addView(styledButton("Save daily numbers", approveBg, approveBorder, approveText) { saveAuto() }, rowParams(10))
        limitsPane.addView(limitsStatus, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        panes.add(limitsPane)
        root.addView(limitsPane)

        showPane(0)

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("@$name settings")
            .setView(ScrollView(this).apply { setBackgroundColor(surfaceColor); addView(root) })
            .setNeutralButton("App settings") { _, _ -> settingsDialog() }
            .setPositiveButton("Close", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent)
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(textSecondary)
        }
        dialog.show()
    }

    private fun updateTabBar(selected: ReviewTab, counts: Map<ReviewTab, Int>) {
        for ((tab, views) in tabButtons) {
            val isSelected = tab == selected
            val n = counts[tab] ?: 0
            views.container.background = if (isSelected) roundedBox(Color.parseColor("#24344B"), Color.parseColor("#3B5A84"), 9) else null
            views.title.setTextColor(if (isSelected) textPrimary else textSecondary)
            views.title.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            if (n > 0) {
                views.count.visibility = View.VISIBLE
                views.count.text = n.toString()
                views.count.background = roundedBox(
                    if (isSelected) Color.parseColor("#355074") else Color.parseColor("#212936"),
                    0,
                    999,
                )
                views.count.setTextColor(if (isSelected) Color.WHITE else accent)
            } else {
                views.count.visibility = View.GONE
            }
        }
    }

    private fun hasRunningEdits(result: JSONObject?): Boolean {
        val edits = result?.optJSONObject("edits") ?: return false
        val keys = edits.keys()
        while (keys.hasNext()) {
            if (edits.optJSONObject(keys.next())?.optBoolean("running") == true) return true
        }
        return false
    }

    private fun scheduleEditPoll() {
        if (editPollRunning) return
        editPollRunning = true
        list.postDelayed(editPollTask, 3000L)
    }

    private fun stopEditPoll() {
        editPollRunning = false
        if (::list.isInitialized) list.removeCallbacks(editPollTask)
    }

    private fun pollEdits() {
        editPollRunning = false
        val name = account ?: return
        val base = settings.server
        if (isDestroyed || base.isBlank()) return
        if (busy) {
            scheduleEditPoll()
            return
        }
        val token = generation
        io.execute {
            val fresh = runCatching { Api(this, base).json("/review/${Api.segment(name)}") }.getOrNull()
            runOnUiThread {
                if (isDestroyed || account != name || token != generation) return@runOnUiThread
                if (fresh != null) {
                    data = fresh
                    renderReview(fresh, name)
                } else if (hasRunningEdits(data)) {
                    scheduleEditPoll()
                }
            }
        }
    }

    private fun startClaudeEdit(card: Card, mediaId: String, instruction: String) {
        val name = account ?: return
        val variantKey = "${settings.server}/$name/${card.kind}/${card.id}"
        variants[variantKey] = "modified"
        val api = Api(this, settings.server)
        request("Asking Claude to edit…", {
            api.json(
                "/review/${Api.segment(name)}/threads/${Api.segment(card.id)}/edit",
                "POST",
                JSONObject().put("mediaId", mediaId).put("instruction", instruction),
            )
            api.json("/review/${Api.segment(name)}")
        }) {
            editDrafts.remove(card.id)
            data = it
            renderReview(it, name)
        }
    }

    private fun editPostDialog(card: Card, mediaId: String, hasModified: Boolean) {
        val box = column().apply {
            setBackgroundColor(surfaceColor)
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        box.addView(
            label(
                "Describe what to change (optional). Leave blank and Claude will pick a different punchline.",
                13.5f,
                textSecondary,
            ),
        )
        val input = styledInput(
            initial = editDrafts[card.id].orEmpty(),
            placeholder = "e.g. punchline about exams",
            description = "Edit instruction",
            singleLine = false,
            type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
        ).apply {
            minLines = 3
            maxLines = 6
            filters = arrayOf(InputFilter.LengthFilter(500))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { editDrafts[card.id] = s.toString() }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        box.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(if (hasModified) "Edit again with Claude" else "Edit with Claude")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Ask Claude") { _, _ ->
                if (!busy) startClaudeEdit(card, mediaId, input.text.toString().trim())
            }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(textSecondary)
        }
        dialog.show()
    }

    private fun mutate(card: Card, suffix: String, body: JSONObject = JSONObject(), method: String = "POST") {
        val name = account ?: return
        val api = Api(this, settings.server)
        request("Saving…", {
            api.json("/review/${Api.segment(name)}/${card.kind}/${Api.segment(card.id)}$suffix", method, body)
            api.json("/review/${Api.segment(name)}")
        }) {
            data = it
            renderReview(it, name)
        }
    }

    private fun settingsDialog() {
        val box = column().apply {
            setBackgroundColor(surfaceColor)
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        box.addView(label("Wi-Fi connection", 16f, textPrimary, bold = true))
        box.addView(label("Swipe down to find PC Remote. Compare the code on both devices before approving on your PC.", 13f, textSecondary))
        val url = styledInput(
            initial = settings.server,
            placeholder = "https://192.168.1.20:8770",
            description = "Server address",
            singleLine = true,
            type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
        )
        box.addView(url, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        val hint = label("Leave blank to auto-find igbot on this Wi-Fi (port 5000).", 12f, textMuted)
        box.addView(hint, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4); bottomMargin = dp(14) })

        box.addView(label("Queue reminders", 16f, textPrimary, bold = true))
        box.addView(label("Notify when waiting items reach this count", 13f, textSecondary))
        val threshold = styledInput(
            initial = settings.threshold.toString(),
            placeholder = "10",
            description = "Notification threshold",
            singleLine = true,
            type = InputType.TYPE_CLASS_NUMBER,
        )
        box.addView(threshold, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(10) })

        val enabled = Switch(this).apply {
            text = "Enable reminders"
            setTextColor(textPrimary)
            textSize = 14.5f
            isChecked = settings.enabled
            setPadding(0, dp(4), 0, dp(4))
        }
        box.addView(enabled)
        box.addView(label("Alerts at the threshold, then backs off 1h, 2h, 4h, and 8h apart. Resets when the queue drops below the threshold.", 12f, textMuted))

        if (!InboxWorker.allowed(this)) {
            box.addView(
                styledButton("Enable Android notifications", warnBg, warnBorder, warnText) {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                    } else {
                        startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
                    }
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
            )
        }

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Settings")
            .setView(ScrollView(this).apply { setBackgroundColor(surfaceColor); addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(textSecondary)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val base = runCatching { url.text.toString().trim().let { if (it.isBlank()) "" else Api.normalize(it) } }
                    .getOrElse { hint.text = it.message; hint.setTextColor(rejectText); return@setOnClickListener }
                val count = threshold.text.toString().toIntOrNull()
                if (count == null || count !in 1..10000) {
                    threshold.error = "Choose 1–10000"
                    return@setOnClickListener
                }
                val changedServer = base != settings.server
                synchronized(InboxWorker.lock) { settings.save(base, count, enabled.isChecked) }
                InboxWorker.schedule(this)
                dialog.dismiss()
                if (changedServer) {
                    disconnectLive()
                    account = null
                    activeTab = null
                    data = null
                    cache.evictAll()
                    adapter.submitList(emptyList())
                }
                refresh()
            }
        }
        dialog.show()
    }

    private data class Card(val kind: String, val id: String, val json: String, val editJson: String = "", val meta: String = "")
    private inner class Holder(val box: LinearLayout) : RecyclerView.ViewHolder(box)

    private inner class Cards : ListAdapter<Card, Holder>(object : DiffUtil.ItemCallback<Card>() {
        override fun areItemsTheSame(a: Card, b: Card) = a.kind == b.kind && a.id == b.id
        override fun areContentsTheSame(a: Card, b: Card) = a == b
    }) {
        override fun onCreateViewHolder(parent: ViewGroup, type: Int) = Holder(column().apply {
            layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) }
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundedBox(surfaceColor, borderColor, 16)
        })

        override fun onViewRecycled(holder: Holder) {
            cancelImages(holder.box)
            super.onViewRecycled(holder)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            cancelImages(holder.box)
            val card = getItem(position)
            val item = JSONObject(card.json)
            val box = holder.box
            box.removeAllViews()
            box.setOnClickListener(null)
            box.isClickable = false
            box.background = roundedBox(surfaceColor, borderColor, 16)

            when (card.kind) {
                "empty" -> bindEmpty(box, item)
                "account" -> bindAccount(box, card.id, item)
                "threads" -> bindPost(holder, box, card, item)
                "comments" -> bindComment(box, card, item)
                "suggestions" -> bindFollow(box, card, item)
                "stats_controls" -> bindStatsControls(box, item)
                "stats_posts" -> bindStatsPosts(box, item)
                "stats_comments" -> bindStatsComments(box, item)
                "stats_follows" -> bindStatsFollows(box, item)
            }
        }
    }

    private fun submitStatsCards(accountStats: JSONObject?) {
        val statsObj = accountStats?.optJSONObject(statsWindow.key)
        val cards = mutableListOf<Card>()
        val totalDecisions = if (statsObj != null) {
            val p = statsObj.optJSONObject("posts")?.optJSONObject("total")
            val c = statsObj.optJSONObject("comments")
            val f = statsObj.optJSONObject("follows")
            (p?.optInt("approved", 0) ?: 0) + (p?.optInt("rejected", 0) ?: 0) +
                (c?.optInt("approved", 0) ?: 0) + (c?.optInt("rejected", 0) ?: 0) +
                (f?.optInt("followed", 0) ?: 0) + (f?.optInt("dismissed", 0) ?: 0)
        } else -1
        cards.add(
            Card(
                "stats_controls",
                "controls",
                JSONObject()
                    .put("window", statsWindow.key)
                    .put("decisions", totalDecisions)
                    .toString(),
            ),
        )
        if (statsObj == null) {
            cards.add(
                Card(
                    "empty",
                    "stats_loading",
                    JSONObject()
                        .put("title", "No stats available")
                        .put("subtitle", "Restart the igbot server and swipe down to refresh.")
                        .toString(),
                ),
            )
            adapter.submitList(cards)
            return
        }
        cards.add(Card("stats_posts", "posts:${statsWindow.key}", statsObj.optJSONObject("posts")?.toString() ?: "{}"))
        cards.add(Card("stats_comments", "comments:${statsWindow.key}", statsObj.optJSONObject("comments")?.toString() ?: "{}"))
        cards.add(Card("stats_follows", "follows:${statsWindow.key}", statsObj.optJSONObject("follows")?.toString() ?: "{}"))
        adapter.submitList(cards)
    }

    private fun refreshStatsView() {
        val name = account ?: return
        if (activeTab == ReviewTab.STATS) data?.let { renderReview(it, name) }
    }

    private fun bindStatsControls(box: LinearLayout, item: JSONObject) {
        box.gravity = Gravity.START
        box.setPadding(dp(14), dp(12), dp(14), dp(12))

        val winRow = row().apply {
            background = roundedBox(surfaceAltColor, borderColor, 10)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        for (win in StatsWindow.values()) {
            val on = win == statsWindow
            val btn = TextView(this).apply {
                text = win.shortLabel
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setTextColor(if (on) textPrimary else textSecondary)
                setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
                background = if (on) roundedBox(accentBg, accentBorder, 8) else null
                setOnClickListener {
                    if (statsWindow != win) {
                        statsWindow = win
                        refreshStatsView()
                    }
                }
            }
            winRow.addView(btn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        box.addView(winRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val decisions = item.optInt("decisions", -1)
        if (decisions >= 0) {
            box.addView(
                TextView(this).apply {
                    text = "${statsWindow.label} · $decisions decision${if (decisions == 1) "" else "s"}"
                    textSize = 12.5f
                    setTextColor(textSecondary)
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
            )
        }
    }

    private fun statRateBadge(approved: Int, rejected: Int, okVerb: String = "approved"): TextView {
        val pct = ReviewTabs.approvalPercent(approved, rejected)
        return when {
            pct == null -> pill("No decisions", surfaceAltColor, borderColor, textMuted)
            pct >= 60 -> pill("$pct% $okVerb", approveBg, approveBorder, approveText)
            pct >= 35 -> pill("$pct% $okVerb", warnBg, warnBorder, warnText)
            else -> pill("$pct% $okVerb", rejectBg, rejectBorder, rejectText)
        }
    }

    private fun addStatBarRow(
        box: LinearLayout,
        title: String,
        ok: Int,
        no: Int,
        okLabel: String = "approved",
        noLabel: String = "rejected",
        topGap: Int = 12,
    ) {
        val header = row().apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        header.addView(TextView(this).apply {
            text = "$ok $okLabel"
            textSize = 12.5f
            setTextColor(if (ok > 0) approveText else textMuted)
            setTypeface(null, if (ok > 0) Typeface.BOLD else Typeface.NORMAL)
        })
        header.addView(TextView(this).apply {
            text = " · "
            textSize = 12.5f
            setTextColor(textMuted)
        })
        header.addView(TextView(this).apply {
            text = "$no $noLabel"
            textSize = 12.5f
            setTextColor(if (no > 0) rejectText else textMuted)
            setTypeface(null, if (no > 0) Typeface.BOLD else Typeface.NORMAL)
        })
        val pct = ReviewTabs.approvalPercent(ok, no)
        header.addView(TextView(this).apply {
            text = if (pct == null) "—" else "$pct%"
            textSize = 12f
            setTextColor(textSecondary)
            gravity = Gravity.END
            minWidth = dp(36)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
        box.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(topGap) })

        val total = ok + no
        val track = row().apply {
            background = roundedBox(Color.parseColor("#1D2430"), 0, 999)
            clipToOutline = true
        }
        if (total > 0) {
            if (ok > 0) {
                track.addView(View(this).apply { setBackgroundColor(Color.parseColor("#3B8B60")) }, LinearLayout.LayoutParams(0, MATCH_PARENT, ok.toFloat()))
            }
            if (no > 0) {
                track.addView(View(this).apply { setBackgroundColor(Color.parseColor("#A34754")) }, LinearLayout.LayoutParams(0, MATCH_PARENT, no.toFloat()))
            }
        }
        box.addView(track, LinearLayout.LayoutParams(MATCH_PARENT, dp(6)).apply { topMargin = dp(6) })
    }

    private fun bindStatsPosts(box: LinearLayout, item: JSONObject) {
        box.gravity = Gravity.START
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        val mod = item.optJSONObject("modified") ?: JSONObject()
        val unmod = item.optJSONObject("unmodified") ?: JSONObject()
        val tot = item.optJSONObject("total") ?: JSONObject()
        val totOk = tot.optInt("approved", 0)
        val totNo = tot.optInt("rejected", 0)

        val head = row().apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "Posts"
            textSize = 16.5f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(statRateBadge(totOk, totNo))
        box.addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        addStatBarRow(box, "Modified", mod.optInt("approved", 0), mod.optInt("rejected", 0), topGap = 14)
        addStatBarRow(box, "Unmodified", unmod.optInt("approved", 0), unmod.optInt("rejected", 0), topGap = 12)
        box.addView(View(this).apply { setBackgroundColor(borderColor) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { topMargin = dp(12) })
        addStatBarRow(box, "Total posts", totOk, totNo, topGap = 10)

        val choseOrig = item.optInt("choseOriginalOverModified", 0)
        if (choseOrig > 0) {
            box.addView(
                TextView(this).apply {
                    text = "$choseOrig approved as original even though a modified version existed."
                    textSize = 12f
                    setTextColor(textSecondary)
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
            )
        }
    }

    private fun bindStatsComments(box: LinearLayout, item: JSONObject) {
        box.gravity = Gravity.START
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        val ok = item.optInt("approved", 0)
        val no = item.optInt("rejected", 0)
        val edited = item.optInt("edited", 0)

        val head = row().apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "Comments"
            textSize = 16.5f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(statRateBadge(ok, no))
        box.addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        addStatBarRow(box, "Drafts", ok, no, topGap = 12)
        if (edited > 0) {
            box.addView(
                TextView(this).apply {
                    text = "$edited of $ok edited before approving."
                    textSize = 12f
                    setTextColor(textSecondary)
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
            )
        }
    }

    private fun bindStatsFollows(box: LinearLayout, item: JSONObject) {
        box.gravity = Gravity.START
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        val ok = item.optInt("followed", 0)
        val no = item.optInt("dismissed", 0)

        val head = row().apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "Follows"
            textSize = 16.5f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(statRateBadge(ok, no, "followed"))
        box.addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        addStatBarRow(box, "Suggestions", ok, no, "followed", "dismissed", topGap = 12)
    }

    private fun bindEmpty(box: LinearLayout, item: JSONObject) {
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(24), dp(36), dp(24), dp(36))
        box.addView(TextView(this).apply {
            text = item.optString("title", "All caught up")
            textSize = 18f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        item.optString("subtitle").takeIf { it.isNotBlank() }?.let { sub ->
            box.addView(TextView(this).apply {
                text = sub
                textSize = 14f
                setTextColor(textSecondary)
                gravity = Gravity.CENTER
                setLineSpacing(0f, 1.2f)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        val actionKind = item.optString("action")
        val actionLabel = item.optString("actionLabel")
        if (actionKind.isNotBlank() && actionLabel.isNotBlank()) {
            box.addView(
                styledButton(actionLabel, accentBg, accentBorder, accent) {
                    if (busy) return@styledButton
                    if (actionKind == "inbox") goInbox()
                    else ReviewTab.fromKind(actionKind)?.let { selectTab(it) }
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(18) },
            )
        }
    }

    private fun bindAccount(box: LinearLayout, username: String, item: JSONObject) {
        box.gravity = Gravity.START
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        box.background = rippleBox(surfaceColor, borderColor, 16)
        box.isClickable = true
        box.setOnClickListener { openAccount(username) }

        val total = item.getInt("total")
        val posts = item.getInt("posts")
        val comments = item.getInt("comments")
        val follows = item.getInt("follows")
        val rawStatus = if (username in startingAccounts) "STARTING" else item.optString("status", "STOPPED")
        val needsHuman = item.optBoolean("needsHuman")

        // Header row: @username + total badge + chevron
        val head = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val nameStack = column().apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        nameStack.addView(TextView(this).apply {
            text = "@$username"
            textSize = 17.5f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val statusRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val dotColor = when (rawStatus) {
            "IDLE" -> Color.parseColor("#4ADE80")
            "NEEDS_HUMAN" -> Color.parseColor("#FBBF24")
            "ERROR" -> Color.parseColor("#F87171")
            "STARTING", "BUSY" -> accent
            else -> textMuted
        }
        statusRow.addView(View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
        }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) })
        statusRow.addView(TextView(this).apply {
            text = when (rawStatus) {
                "NEEDS_HUMAN" -> "Needs you"
                "STOPPED" -> "Not running"
                "STARTING" -> "Starting…"
                "BUSY" -> "Working"
                "IDLE" -> "Running"
                else -> rawStatus.lowercase().replace('_', ' ')
            }
            textSize = 12.5f
            setTextColor(if (needsHuman) warnText else textSecondary)
        })
        nameStack.addView(statusRow, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) })
        head.addView(nameStack)

        val countPill = if (total > 0) {
            pill("$total waiting", accentBg, accentBorder, accent)
        } else {
            pill("Caught up", approveBg, approveBorder, approveText)
        }
        head.addView(countPill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        head.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron_right)
            contentDescription = null
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(4) })
        box.addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Quick-jump category chips
        val chipsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chips = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val categories = listOf(
            Triple(ReviewTab.POSTS, posts, if (posts == 1) "post" else "posts"),
            Triple(ReviewTab.COMMENTS, comments, if (comments == 1) "comment" else "comments"),
            Triple(ReviewTab.FOLLOWS, follows, if (follows == 1) "follow" else "follows"),
        )
        var addedChip = false
        for ((tab, count, unit) in categories) {
            val active = count > 0
            val chip = pill(
                "$count $unit",
                if (active) ghostBg else surfaceAltColor,
                if (active) ghostBorder else borderColor,
                if (active) textPrimary else textMuted,
            ).apply {
                if (active) {
                    background = rippleBox(ghostBg, ghostBorder, 999)
                    setOnClickListener { openAccount(username, tab) }
                }
            }
            chips.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                if (addedChip) marginStart = dp(6)
            })
            addedChip = true
        }
        if (rawStatus != "STOPPED") {
            val liveChip = pill(
                "● Live",
                if (needsHuman) warnBg else approveBg,
                if (needsHuman) warnBorder else approveBorder,
                if (needsHuman) warnText else approveText,
            ).apply {
                background = rippleBox(
                    if (needsHuman) warnBg else approveBg,
                    if (needsHuman) warnBorder else approveBorder,
                    999,
                )
                setOnClickListener { openAccount(username, ReviewTab.LIVE) }
            }
            chips.addView(liveChip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                if (addedChip) marginStart = dp(6)
            })
        }
        chipsScroll.addView(chips)
        box.addView(chipsScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

        if (needsHuman) {
            val alertBox = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBox(warnBg, warnBorder, 12)
                setPadding(dp(12), dp(10), dp(10), dp(10))
            }
            alertBox.addView(TextView(this).apply {
                text = item.optString("needs").ifBlank { "Security check required" }
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                textSize = 13f
                setTextColor(warnText)
                setTypeface(null, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            alertBox.addView(
                compactButton("Live view →", Color.parseColor("#4B3616"), warnBorder, warnText) {
                    openAccount(username, ReviewTab.LIVE)
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) },
            )
            alertBox.addView(
                compactButton("It's sorted", approveBg, approveBorder, approveText) { resolveAccount(username) },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) },
            )
            box.addView(alertBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        }
    }

    /** Tells igbot the person dealt with what the account was waiting for; it checks, then carries on. */
    private fun resolveAccount(username: String) {
        val base = settings.server
        agentOps.execute {
            val res = runCatching { Api(this, base).json("/agents/resolve", "POST", JSONObject().put("username", username), timeout = 30000) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                res.onSuccess { if (!busy && account == null) refresh() }
                    .onFailure { showBanner(it.message ?: "Couldn't resume @$username", BannerKind.ERROR) }
            }
        }
    }

    private fun statusPill(status: String, suffix: String = ""): TextView {
        val text = (if (status == "uncertain") "CHECK RESULT" else status.uppercase()) + if (suffix.isNotBlank()) " · $suffix" else ""
        return when (status) {
            "approved", "published", "followed" -> pill(text, approveBg, approveBorder, approveText)
            "queued" -> pill(text, queuedBg, queuedBorder, queuedText)
            "publishing" -> pill(text, accentBg, accentBorder, accent)
            "uncertain" -> pill(text, warnBg, warnBorder, warnText)
            "rejected" -> pill(text, rejectBg, rejectBorder, rejectText)
            else -> pill(text, ghostBg, ghostBorder, textSecondary)
        }
    }

    private fun bindPost(holder: Holder, box: LinearLayout, card: Card, item: JSONObject) {
        box.gravity = Gravity.START
        box.setPadding(dp(16), dp(14), dp(16), dp(14))

        val acc = account ?: return
        val version = item.optInt("version")
        val itemStatus = item.optString("status", "pending")
        val editable = itemStatus == "pending"
        val uncertain = itemStatus == "uncertain"
        if (itemStatus == "approved") box.background = roundedBox(surfaceColor, approveBorder, 16)

        val key = "${settings.server}/$acc/${card.kind}/${card.id}/$version"
        val variantKey = "${settings.server}/$acc/${card.kind}/${card.id}"
        val modified = item.optJSONObject("modified")
        var variant = if (!editable && item.optString("published").isNotBlank()) {
            item.optString("published")
        } else {
            variants[variantKey] ?: item.optString("published").takeIf { it == "modified" } ?: "original"
        }
        if (modified == null) variant = "original"

        val mediaList = if (variant == "modified") modified!!.optJSONArray("media") else item.optJSONArray("media")
        val media = mediaList?.optJSONObject(0)
        val isVideo = media?.optString("kind") == "video"

        // Top metadata bar: coalesced type + slide badge + status pill + source link
        val topRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val fromCount = card.meta.toIntOrNull() ?: 1
        val slideNum = item.optInt("slide", 0)
        val kindBase = if (isVideo) "REEL" else "POST"
        val badgeLabel = if (fromCount > 1 && slideNum > 0) "$kindBase · $slideNum/$fromCount" else if (fromCount > 1) "$kindBase · $fromCount saved" else kindBase
        topRow.addView(
            pill(
                badgeLabel,
                if (isVideo) Color.parseColor("#251D3A") else ghostBg,
                if (isVideo) Color.parseColor("#4C387A") else ghostBorder,
                if (isVideo) Color.parseColor("#C9B2FF") else ghostText,
            ),
        )
        if (itemStatus != "pending") {
            val extra = if (itemStatus in listOf("approved", "published") && item.optString("published").isNotBlank()) item.optString("published") else ""
            topRow.addView(
                statusPill(itemStatus, extra),
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) },
            )
        }
        topRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        item.optString("source").takeIf { it.isNotBlank() }?.let { src ->
            topRow.addView(compactButton("Source ↗", ghostBg, ghostBorder, accent) { browse(src) })
        }
        box.addView(topRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Segmented Original / Modified toggle when a modified version exists and item is pending
        if (modified != null && editable) {
            val toggleTray = row().apply {
                background = roundedBox(surfaceAltColor, borderColor, 10)
                setPadding(dp(3), dp(3), dp(3), dp(3))
            }
            for ((value, labelText) in listOf("original" to "Original", "modified" to "Modified")) {
                val selected = variant == value
                val seg = TextView(this).apply {
                    text = labelText
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(if (selected) textPrimary else textSecondary)
                    setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    background = if (selected) roundedBox(Color.parseColor("#24344B"), Color.parseColor("#3B5A84"), 8) else null
                    setOnClickListener {
                        if (variant != value) {
                            variants[variantKey] = value
                            val index = holder.bindingAdapterPosition
                            if (index != RecyclerView.NO_POSITION) adapter.notifyItemChanged(index)
                        }
                    }
                }
                toggleTray.addView(seg, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
            box.addView(toggleTray, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })

            if (variant == "modified") {
                modified.optString("note").takeIf { it.isNotBlank() }?.let { note ->
                    box.addView(TextView(this).apply {
                        text = note
                        textSize = 12.5f
                        setTextColor(accent)
                        background = roundedBox(surfaceAltColor, accentBorder, 10)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        setLineSpacing(0f, 1.2f)
                    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
                }
            }
        }

        // Media preview (image or inline video thumbnail + play overlay)
        if (media != null) {
            val mediaId = media.getString("id")
            val streamPath = ReviewTabs.mediaStreamPath(acc, card.id, mediaId)

            val mediaFrame = FrameLayout(this).apply {
                background = roundedBox(Color.parseColor("#080B10"), borderColor, 14)
                clipToOutline = true
            }
            val preview = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = if (isVideo) "Video thumbnail. Tap to play." else "Post preview. Tap for full size."
            }
            mediaFrame.addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

            val spinner = ProgressBar(this).apply {
                indeterminateTintList = ColorStateList.valueOf(accent)
            }
            mediaFrame.addView(spinner, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))

            if (isVideo) {
                val scrim = View(this).apply { setBackgroundColor(Color.argb(72, 0, 0, 0)) }
                mediaFrame.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

                val playCircle = FrameLayout(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.argb(200, 13, 17, 23))
                        setStroke(dp(1.5f), Color.argb(200, 255, 255, 255))
                    }
                    addView(ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_play)
                        contentDescription = null
                    }, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER).apply { leftMargin = dp(2) })
                }
                mediaFrame.addView(playCircle, FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER))

                val tapHint = pill("Tap to play", Color.argb(190, 13, 17, 23), Color.argb(90, 255, 255, 255), textPrimary)
                mediaFrame.addView(tapHint, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
                    setMargins(dp(10), dp(10), dp(10), dp(10))
                })

                mediaFrame.setOnClickListener { playVideo(streamPath) }
                loadInlineThumbnail(preview, "thumb:${settings.server}$streamPath", media.optString("thumbnail"), spinner)
            } else {
                loadImage(preview, streamPath, spinner)
            }

            if (variant == "modified") {
                val modBadge = pill("MODIFIED", Color.argb(220, 24, 44, 70), accentBorder, accent)
                mediaFrame.addView(modBadge, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                    setMargins(dp(10), dp(10), dp(10), dp(10))
                })
            }

            box.addView(mediaFrame, LinearLayout.LayoutParams(MATCH_PARENT, dp(290)).apply { topMargin = dp(12) })
        }

        // Source note (brief description of what the meme/reel is)
        item.optString("note").takeIf { it.isNotBlank() }?.let { note ->
            box.addView(TextView(this).apply {
                text = note
                textSize = 13f
                setTextColor(textSecondary)
                setLineSpacing(0f, 1.2f)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        bindResultBanner(box, item)

        if (uncertain) {
            bindUncertainActions(box, card, version)
        } else if (itemStatus == "approved") {
            item.optString("caption").takeIf { it.isNotBlank() }?.let { cap ->
                box.addView(TextView(this).apply {
                    text = "Caption: $cap"
                    textSize = 13.5f
                    setTextColor(textPrimary)
                    background = roundedBox(surfaceAltColor, borderColor, 10)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            }
            box.addView(
                styledButton("Unapprove", ghostBg, ghostBorder, warnText) {
                    if (!busy) mutate(card, "/unapprove", JSONObject().put("version", version))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
            )
        } else if (!editable) {
            item.optString("caption").takeIf { it.isNotBlank() }?.let { cap ->
                box.addView(TextView(this).apply {
                    text = "Caption: $cap"
                    textSize = 13.5f
                    setTextColor(textSecondary)
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            }
        } else {
            val edit = styledInput(
                initial = drafts[key] ?: item.optString("caption"),
                placeholder = "Caption (optional)",
                description = "Caption",
                singleLine = false,
                type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            ).apply {
                minLines = 2
                maxLines = 5
                filters = arrayOf(InputFilter.LengthFilter(2200))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { drafts[key] = s.toString() }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            box.addView(edit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

            val actions = row()
            actions.addView(
                styledButton("Reject", rejectBg, rejectBorder, rejectText) {
                    if (!busy) mutate(card, "/reject", JSONObject().put("version", version))
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
            )
            actions.addView(
                styledButton("Approve", approveBg, approveBorder, approveText) {
                    if (!busy) {
                        mutate(
                            card,
                            "/approve",
                            JSONObject().put("version", version).put("caption", edit.text.toString()).put("variant", variant),
                        )
                    }
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.25f),
            )
            box.addView(actions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

            // Claude AI edit status / trigger
            val origMedia = item.optJSONArray("media")?.optJSONObject(0)
            val editState = card.editJson.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (editState?.optBoolean("running") == true) {
                val runningRow = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBox(accentBg, accentBorder, 10)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                runningRow.addView(ProgressBar(this).apply {
                    indeterminateTintList = ColorStateList.valueOf(accent)
                }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
                val msg = editState.optString("message").ifBlank { "Claude is editing…" }
                val instr = editState.optString("instruction").takeIf { it.isNotBlank() }
                runningRow.addView(TextView(this).apply {
                    text = if (instr != null) "$msg (“$instr”)" else msg
                    textSize = 13f
                    setTextColor(accent)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                box.addView(runningRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            } else if (origMedia != null) {
                val errMsg = editState?.optString("message")?.takeIf { it.isNotBlank() }
                if (errMsg != null) {
                    box.addView(TextView(this).apply {
                        text = errMsg
                        textSize = 12.5f
                        setTextColor(rejectText)
                        background = roundedBox(rejectBg, rejectBorder, 10)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
                }
                val origMediaId = origMedia.getString("id")
                box.addView(
                    styledButton(
                        if (modified != null) "Ask Claude for another edit" else "Edit with Claude",
                        ghostBg,
                        ghostBorder,
                        accent,
                    ) {
                        if (!busy) editPostDialog(card, origMediaId, modified != null)
                    },
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
                )
            }
        }
    }

    private fun bindComment(box: LinearLayout, card: Card, item: JSONObject) {
        box.gravity = Gravity.START
        box.setPadding(dp(16), dp(14), dp(16), dp(14))

        val acc = account ?: return
        val version = item.optInt("version")
        val itemStatus = item.optString("status", "pending")
        val editable = itemStatus == "pending"
        val key = "${settings.server}/$acc/${card.kind}/${card.id}/$version"
        val uncertain = itemStatus == "uncertain"
        if (itemStatus == "approved") box.background = roundedBox(surfaceColor, approveBorder, 16)

        // Top metadata bar: origin pill + status pill + View post link
        val topRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val originLabel = ReviewTabs.originLabel(item.optString("origin"))
        topRow.addView(pill(originLabel, ghostBg, ghostBorder, ghostText))
        if (itemStatus != "pending") {
            topRow.addView(
                statusPill(itemStatus),
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) },
            )
        }
        topRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        item.optString("target").takeIf { it.isNotBlank() }?.let { target ->
            topRow.addView(compactButton("View post ↗", ghostBg, ghostBorder, accent) { browse(target) })
        }
        box.addView(topRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Post context
        item.optString("context").takeIf { it.isNotBlank() }?.let { ctx ->
            box.addView(TextView(this).apply {
                text = ctx
                textSize = 14f
                setTextColor(Color.parseColor("#C7D1DE"))
                setLineSpacing(0f, 1.28f)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        // Quoted comment if replying to someone
        item.optJSONObject("replyTo")?.let { reply ->
            val quoteRow = row().apply {
                background = roundedBox(surfaceAltColor, borderColor, 10)
                setPadding(dp(10), dp(10), dp(12), dp(10))
            }
            quoteRow.addView(View(this).apply {
                background = roundedBox(accent, 0, 2)
            }, LinearLayout.LayoutParams(dp(3), MATCH_PARENT).apply { marginEnd = dp(10) })
            val quoteText = column().apply { layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
            quoteText.addView(TextView(this).apply {
                text = "@${reply.optString("author")}"
                textSize = 12.5f
                setTextColor(accent)
                setTypeface(null, Typeface.BOLD)
            })
            quoteText.addView(TextView(this).apply {
                text = reply.optString("text")
                textSize = 13.5f
                setTextColor(textPrimary)
                setLineSpacing(0f, 1.22f)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) })
            quoteRow.addView(quoteText)
            box.addView(quoteRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        bindResultBanner(box, item)

        if (uncertain) {
            bindUncertainActions(box, card, version)
        } else if (itemStatus == "approved") {
            box.addView(TextView(this).apply {
                text = item.optString("text")
                textSize = 14f
                setTextColor(textPrimary)
                background = roundedBox(surfaceAltColor, borderColor, 10)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            box.addView(
                styledButton("Unapprove", ghostBg, ghostBorder, warnText) {
                    if (!busy) mutate(card, "/unapprove", JSONObject().put("version", version))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
            )
        } else if (!editable) {
            box.addView(TextView(this).apply {
                text = item.optString("text")
                textSize = 14f
                setTextColor(textSecondary)
                background = roundedBox(surfaceAltColor, borderColor, 10)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        } else {
            val edit = styledInput(
                initial = drafts[key] ?: item.optString("text"),
                placeholder = "Write a comment…",
                description = "Comment",
                singleLine = false,
                type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            ).apply {
                minLines = 2
                maxLines = 5
                filters = arrayOf(InputFilter.LengthFilter(2200))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { drafts[key] = s.toString() }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            box.addView(edit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

            val actions = row()
            actions.addView(
                styledButton("Reject", rejectBg, rejectBorder, rejectText) {
                    if (!busy) mutate(card, "/reject", JSONObject().put("version", version))
                }.apply { textSize = 13.5f },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.9f).apply { marginEnd = dp(6) },
            )
            actions.addView(
                styledButton("Save", ghostBg, ghostBorder, ghostText) {
                    if (!busy) mutate(card, "", JSONObject().put("version", version).put("text", edit.text.toString()), method = "PATCH")
                }.apply { textSize = 13.5f },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.85f).apply { marginEnd = dp(6) },
            )
            actions.addView(
                styledButton("Approve", approveBg, approveBorder, approveText) {
                    if (!busy) mutate(card, "/approve", JSONObject().put("version", version).put("text", edit.text.toString()))
                }.apply { textSize = 13.5f },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.25f),
            )
            box.addView(actions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        }
    }

    private fun bindFollow(box: LinearLayout, card: Card, item: JSONObject) {
        box.gravity = Gravity.START
        box.setPadding(dp(16), dp(14), dp(16), dp(14))

        val followStatus = item.optString("status", "pending")
        val isQueued = followStatus == "pending" && card.meta == "queued"

        val head = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val whoStack = column().apply { layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        val whoRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        whoRow.addView(TextView(this).apply {
            text = "@${card.id}"
            textSize = 17.5f
            setTextColor(textPrimary)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        if (isQueued) {
            whoRow.addView(statusPill("queued"), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        } else if (followStatus != "pending") {
            whoRow.addView(statusPill(followStatus), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        }
        whoStack.addView(whoRow)
        item.optString("via").takeIf { it.isNotBlank() }?.let { via ->
            whoStack.addView(TextView(this).apply {
                text = "Found via $via"
                textSize = 12.5f
                setTextColor(textMuted)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) })
        }
        head.addView(whoStack)
        head.addView(
            compactButton("Profile ↗", ghostBg, ghostBorder, accent) {
                browse("https://www.instagram.com/${Api.segment(card.id)}/")
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) },
        )
        box.addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        item.optString("reason").takeIf { it.isNotBlank() }?.let { reason ->
            box.addView(TextView(this).apply {
                text = reason
                textSize = 14f
                setTextColor(Color.parseColor("#C7D1DE"))
                setLineSpacing(0f, 1.25f)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        item.optJSONArray("evidence")?.takeIf { it.length() > 0 }?.let { evidence ->
            val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val chipRow = row()
            for (i in 0 until evidence.length()) {
                val url = evidence.getString(i)
                chipRow.addView(
                    compactButton("Post ${i + 1} ↗", surfaceAltColor, borderColor, textSecondary) { browse(url) },
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { if (i > 0) marginStart = dp(6) },
                )
            }
            scroll.addView(chipRow)
            box.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        bindResultBanner(box, item)

        if (followStatus == "pending" && !isQueued) {
            val actions = row()
            actions.addView(
                styledButton("Dismiss", rejectBg, rejectBorder, rejectText) { if (!busy) mutate(card, "/dismiss") },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
            )
            actions.addView(
                styledButton("Follow", accentBg, accentBorder, accent) { if (!busy) mutate(card, "/follow") },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.25f),
            )
            box.addView(actions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        }
    }

    private fun bindResultBanner(box: LinearLayout, item: JSONObject) {
        item.optString("result").takeIf { it.isNotBlank() }?.let { res ->
            box.addView(TextView(this).apply {
                text = res
                textSize = 12.5f
                setTextColor(warnText)
                background = roundedBox(warnBg, warnBorder, 10)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setLineSpacing(0f, 1.2f)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }
    }

    private fun bindUncertainActions(box: LinearLayout, card: Card, version: Int) {
        box.addView(TextView(this).apply {
            text = "Check Instagram before deciding whether this was posted."
            textSize = 13.5f
            setTextColor(warnText)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })

        val actions = row()
        for ((index, pair) in listOf("Not posted" to false, "It posted" to true).withIndex()) {
            val (title, posted) = pair
            actions.addView(
                styledButton(
                    title,
                    if (posted) approveBg else ghostBg,
                    if (posted) approveBorder else ghostBorder,
                    if (posted) approveText else ghostText,
                ) {
                    if (!busy) {
                        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                            .setMessage("Confirm: $title? For a carousel, this resolves all its items.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Confirm") { _, _ ->
                                mutate(card, "/resolve", JSONObject().put("version", version).put("posted", posted))
                            }
                            .show()
                    }
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (index == 0) marginEnd = dp(8) },
            )
        }
        box.addView(actions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
    }

    private fun cancelImages(view: View) {
        if (view is ImageView) {
            view.tag = null
            imageJobs.remove(view)?.cancel(true)
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) cancelImages(view.getChildAt(i))
        }
    }

    private fun loadInlineThumbnail(view: ImageView, key: String, base64: String, spinner: ProgressBar) {
        imageJobs.remove(view)?.cancel(true)
        view.tag = key
        if (base64.isBlank()) {
            spinner.visibility = View.GONE
            return
        }
        cache.get(key)?.let {
            spinner.visibility = View.GONE
            view.setImageBitmap(it)
            return
        }
        spinner.visibility = View.VISIBLE
        imageJobs[view] = images.submit {
            val bitmap = runCatching {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
            if (bitmap != null) cache.put(key, bitmap)
            runOnUiThread {
                if (!isDestroyed && view.tag == key) {
                    imageJobs.remove(view)
                    spinner.visibility = View.GONE
                    if (bitmap != null) view.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun loadImage(view: ImageView, path: String, spinner: ProgressBar) {
        imageJobs.remove(view)?.cancel(true)
        val base = settings.server
        val key = base + path
        view.tag = key

        view.setOnClickListener {
            cache.get(key)?.let { bitmap ->
                val wrapper = FrameLayout(this).apply {
                    setBackgroundColor(Color.BLACK)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    addView(ImageView(this@MainActivity).apply {
                        setImageBitmap(bitmap)
                        adjustViewBounds = true
                        contentDescription = "Full post preview"
                    }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
                }
                AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setView(wrapper)
                    .setPositiveButton("Close", null)
                    .show()
            }
        }

        cache.get(key)?.let {
            spinner.visibility = View.GONE
            view.setImageBitmap(it)
            return
        }

        spinner.visibility = View.VISIBLE
        imageJobs[view] = images.submit {
            val bitmap = runCatching {
                val bytes = Api(this, base).image(path)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1280) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
            if (bitmap != null) cache.put(key, bitmap)
            runOnUiThread {
                if (!isDestroyed && view.tag == key) {
                    imageJobs.remove(view)
                    spinner.visibility = View.GONE
                    if (bitmap != null) {
                        view.setImageBitmap(bitmap)
                    } else {
                        view.contentDescription = "Preview unavailable. Tap to retry."
                        view.setImageResource(android.R.drawable.ic_menu_report_image)
                        view.setOnClickListener { loadImage(view, path, spinner) }
                    }
                }
            }
        }
    }

    private fun playVideo(path: String) {
        val base = settings.server
        if (runCatching { Api(this, base).wifi() }.isFailure) {
            showBanner("Connect to Wi-Fi to play this video.", BannerKind.WARN)
            return
        }
        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        val video = VideoView(this)
        val loading = ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(accent)
        }
        container.addView(video, FrameLayout.LayoutParams(MATCH_PARENT, dp(420), Gravity.CENTER))
        container.addView(loading, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))

        val tmpFile = java.io.File.createTempFile("igbot-reel-", ".mp4", cacheDir)
        var dismissed = false
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setView(container)
            .setNegativeButton("Close", null)
            .create()
        dialog.setOnDismissListener {
            dismissed = true
            video.stopPlayback()
            tmpFile.delete()
        }
        dialog.show()
        video.setMediaController(MediaController(this).apply { setAnchorView(video) })
        video.setOnPreparedListener { mp ->
            loading.visibility = View.GONE
            mp.isLooping = true
            video.start()
        }
        video.setOnErrorListener { _, _, _ ->
            showBanner("Couldn't play this video. Check Wi-Fi and try again.", BannerKind.ERROR)
            dialog.dismiss()
            true
        }
        Thread {
            val err = runCatching { Api(this, base).downloadToFile(path, tmpFile) }.exceptionOrNull()
            runOnUiThread {
                if (dismissed || isDestroyed) {
                    tmpFile.delete()
                    return@runOnUiThread
                }
                if (err != null) {
                    showBanner(err.message ?: "Couldn't download this video.", BannerKind.ERROR)
                    dialog.dismiss()
                } else {
                    video.setVideoPath(tmpFile.absolutePath)
                }
            }
        }.start()
    }

    private fun browse(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme !in listOf("https", "http")) return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            .onFailure { showBanner("No browser is available to open this link.", BannerKind.WARN) }
    }

    // ---- Native live browser view ----

    private fun buildLivePanel(): LinearLayout {
        val panel = column().apply {
            setPadding(dp(16), dp(2), dp(16), dp(12))
        }

        // Compact status bar
        val bar = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(8))
        }
        liveDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(textMuted) }
        }
        bar.addView(liveDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(7) })
        liveStatus = TextView(this).apply {
            text = "Connecting…"
            textSize = 12.5f
            setTextColor(textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        bar.addView(liveStatus, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        liveManualButton = compactButton("Manual", ghostBg, ghostBorder, ghostText) {
            val acc = account ?: return@compactButton
            toggleLiveManual(acc)
        }
        bar.addView(liveManualButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        liveStopButton = compactButton("Stop", rejectBg, rejectBorder, rejectText) {
            val acc = account ?: return@compactButton
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setMessage("Stop @$acc's browser?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Stop") { _, _ -> stopLiveAccount(acc) }
                .show()
        }.apply { visibility = View.GONE }
        bar.addView(liveStopButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        bar.addView(
            compactButton("Reconnect", ghostBg, ghostBorder, ghostText) {
                val acc = account ?: return@compactButton
                disconnectLive()
                connectLive(acc)
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) },
        )
        panel.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Live screen container
        val viewport = FrameLayout(this).apply {
            background = roundedBox(Color.parseColor("#080B10"), borderColor, 14)
            clipToOutline = true
        }
        liveImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.MATRIX
            contentDescription = "Live account browser"
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applyLiveMatrix()
            }
        }
        installLiveTouch(liveImage)
        viewport.addView(liveImage, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        liveTapDot = View(this).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(90, 124, 179, 255))
                setStroke(dp(2), accent)
            }
        }
        viewport.addView(liveTapDot, FrameLayout.LayoutParams(dp(26), dp(26)))

        liveSpinner = ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(accent)
        }
        liveOverlayMessage = TextView(this).apply {
            text = "Connecting to browser…"
            textSize = 14.5f
            setTextColor(textSecondary)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.25f)
        }
        liveActionButton = styledButton("Start account", accentBg, accentBorder, accent) {}
        liveActionButton.visibility = View.GONE
        liveOverlay = column().apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.argb(215, 8, 11, 16))
            setPadding(dp(24), dp(24), dp(24), dp(24))
            addView(liveSpinner)
            addView(liveOverlayMessage, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
            addView(liveActionButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(14) })
        }
        viewport.addView(liveOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        panel.addView(viewport, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Keyboard input row
        val inputRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        liveInput = styledInput(
            initial = "",
            placeholder = "Type into browser…",
            description = "Type text into the live browser",
            singleLine = true,
            type = InputType.TYPE_CLASS_TEXT,
        ).apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                    sendLiveInputText()
                    true
                } else false
            }
        }
        inputRow.addView(liveInput, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        inputRow.addView(
            styledButton("Send", accentBg, accentBorder, accent) { sendLiveInputText() },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        panel.addView(inputRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })

        // Quick-key chips row
        val keyScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val keysRow = row()
        val quickKeys = listOf(
            "Enter" to "Enter",
            "⌫" to "Backspace",
            "Tab" to "Tab",
            "Esc" to "Escape",
            "↑" to "ArrowUp",
            "↓" to "ArrowDown",
            "PgUp" to "PageUp",
            "PgDn" to "PageDown",
        )
        for ((index, pair) in quickKeys.withIndex()) {
            val (labelText, keyName) = pair
            keysRow.addView(
                compactButton(labelText, surfaceColor, borderColor, ghostText) {
                    sendLive(JSONObject().put("type", "key").put("key", keyName))
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { if (index > 0) marginStart = dp(6) },
            )
        }
        keyScroll.addView(keysRow)
        panel.addView(keyScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        return panel
    }

    private fun sendLiveInputText() {
        val value = liveInput.text.toString()
        if (value.isEmpty()) return
        sendLive(JSONObject().put("type", "text").put("text", value))
        liveInput.setText("")
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun installLiveTouch(view: ImageView) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var lastX = 0f
        var lastY = 0f
        var dragging = false
        var wasScaling = false
        var lastScrollAt = 0L

        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                wasScaling = true
                dragging = true
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val oldZoom = liveZoom
                val newZoom = (oldZoom * detector.scaleFactor).coerceIn(1f, 4f)
                if (newZoom != oldZoom) {
                    val ratio = newZoom / oldZoom
                    val fx = detector.focusX - view.width / 2f
                    val fy = detector.focusY - view.height / 2f
                    livePanX = fx - (fx - livePanX) * ratio
                    livePanY = fy - (fy - livePanY) * ratio
                    liveZoom = newZoom
                    if (liveZoom <= 1.01f) {
                        liveZoom = 1f
                        livePanX = 0f
                        livePanY = 0f
                    }
                    applyLiveMatrix()
                }
                return true
            }
        })

        view.setOnTouchListener { v, event ->
            if (liveSocket == null || livePageW <= 0 || livePageH <= 0) return@setOnTouchListener false
            scaleDetector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    downX = event.x
                    downY = event.y
                    lastX = event.x
                    lastY = event.y
                    dragging = false
                    wasScaling = false
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    wasScaling = true
                    dragging = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (scaleDetector.isInProgress || event.pointerCount > 1) return@setOnTouchListener true
                    if (wasScaling) return@setOnTouchListener true
                    val dxTotal = event.x - downX
                    val dyTotal = event.y - downY
                    if (!dragging && (kotlin.math.abs(dxTotal) > slop || kotlin.math.abs(dyTotal) > slop)) {
                        dragging = true
                    }
                    if (dragging) {
                        if (liveZoom > 1f) {
                            livePanX += event.x - lastX
                            livePanY += event.y - lastY
                            lastX = event.x
                            lastY = event.y
                            applyLiveMatrix()
                        } else {
                            val now = System.currentTimeMillis()
                            if (now - lastScrollAt >= 45L) {
                                val rect = liveImageRect(view)
                                val scaleX = if (rect != null && rect.width() > 0f) livePageW.toDouble() / rect.width() else 1.0
                                val scaleY = if (rect != null && rect.height() > 0f) livePageH.toDouble() / rect.height() else 1.0
                                val scrollX = (lastX - event.x) * scaleX
                                val scrollY = (lastY - event.y) * scaleY
                                lastX = event.x
                                lastY = event.y
                                lastScrollAt = now
                                sendLive(JSONObject().put("type", "scroll").put("x", scrollX).put("y", scrollY))
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging && !wasScaling) {
                        val mapped = mapLivePoint(view, event.x, event.y)
                        if (mapped != null) {
                            flashTapDot(event.x, event.y)
                            sendLive(JSONObject().put("type", "click").put("x", mapped.first).put("y", mapped.second))
                        }
                    }
                    true
                }
                else -> true
            }
        }
    }

    private fun applyLiveMatrix() {
        if (!::liveImage.isInitialized) return
        val drawable = liveImage.drawable ?: return
        val vw = liveImage.width.toFloat()
        val vh = liveImage.height.toFloat()
        val dw = drawable.intrinsicWidth.toFloat()
        val dh = drawable.intrinsicHeight.toFloat()
        if (vw <= 0f || vh <= 0f || dw <= 0f || dh <= 0f) return

        val baseScale = minOf(vw / dw, vh / dh)
        val scale = baseScale * liveZoom
        val scaledW = dw * scale
        val scaledH = dh * scale

        val maxPanX = maxOf(0f, (scaledW - vw) / 2f)
        val maxPanY = maxOf(0f, (scaledH - vh) / 2f)
        livePanX = livePanX.coerceIn(-maxPanX, maxPanX)
        livePanY = livePanY.coerceIn(-maxPanY, maxPanY)

        val tx = (vw - scaledW) / 2f + livePanX
        val ty = (vh - scaledH) / 2f + livePanY
        liveMatrix.reset()
        liveMatrix.postScale(scale, scale)
        liveMatrix.postTranslate(tx, ty)
        liveImage.imageMatrix = liveMatrix
    }

    private fun liveImageRect(view: ImageView): RectF? {
        val drawable = view.drawable ?: return null
        val rect = RectF(0f, 0f, drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat())
        view.imageMatrix.mapRect(rect)
        return rect.takeIf { it.width() > 0f && it.height() > 0f }
    }

    private fun mapLivePoint(view: ImageView, touchX: Float, touchY: Float): Pair<Double, Double>? {
        val rect = liveImageRect(view) ?: return null
        if (!rect.contains(touchX, touchY)) return null
        val pageX = ((touchX - rect.left) / rect.width()) * livePageW
        val pageY = ((touchY - rect.top) / rect.height()) * livePageH
        return pageX.toDouble() to pageY.toDouble()
    }

    private fun flashTapDot(x: Float, y: Float) {
        val half = dp(13).toFloat()
        liveTapDot.x = x - half
        liveTapDot.y = y - half
        liveTapDot.alpha = 1f
        liveTapDot.scaleX = 0.7f
        liveTapDot.scaleY = 0.7f
        liveTapDot.visibility = View.VISIBLE
        liveTapDot.animate().cancel()
        liveTapDot.animate()
            .scaleX(1.35f)
            .scaleY(1.35f)
            .alpha(0f)
            .setDuration(260)
            .withEndAction { liveTapDot.visibility = View.GONE }
            .start()
    }

    private fun sendLive(payload: JSONObject) {
        liveSocket?.send(payload.toString())
    }

    private fun setLiveIndicator(dotColor: Int, text: String) {
        liveDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
        liveStatus.text = text
    }

    private fun showLiveOverlay(message: String, loading: Boolean, buttonLabel: String? = null, onClick: (() -> Unit)? = null) {
        liveOverlay.visibility = View.VISIBLE
        liveSpinner.visibility = if (loading) View.VISIBLE else View.GONE
        liveOverlayMessage.text = message
        if (buttonLabel != null && onClick != null) {
            liveActionButton.visibility = View.VISIBLE
            liveActionButton.text = buttonLabel
            liveActionButton.setOnClickListener { onClick() }
        } else {
            liveActionButton.visibility = View.GONE
        }
    }

    private fun connectLive(name: String) {
        disconnectLive()
        if (name in startingAccounts) {
            liveConnectedAccount = name
            liveStopButton.visibility = View.GONE
            setLiveIndicator(accent, "Starting @$name…")
            showLiveOverlay("Starting @$name… you can keep using the app while it logs in.", loading = true)
            return
        }
        val base = settings.server
        if (base.isBlank()) {
            liveStopButton.visibility = View.GONE
            setLiveIndicator(rejectText, "No server connected")
            showLiveOverlay("Connect to igbot on Wi-Fi first.", loading = false)
            return
        }
        val token = ++liveGeneration
        liveConnectedAccount = name
        livePageW = 0
        livePageH = 0
        liveZoom = 1f
        livePanX = 0f
        livePanY = 0f
        liveStopButton.visibility = View.GONE
        liveImage.setImageDrawable(null)
        updateLiveManualButton(false)
        syncLiveManual(name)
        setLiveIndicator(accent, "Connecting to @$name…")
        showLiveOverlay("Connecting to @$name's browser…", loading = true)

        val api = Api(this, base)
        val headers = runCatching { api.authHeaders() }.getOrElse {
            showLiveOverlay("Reconnect to PC Remote first.", loading = false)
            return
        }
        val socket = MonitorSocket(
            uri = api.monitorUri(name),
            openSocket = { _, _, _ -> api.monitor() },
            headers = headers,
            onOpen = {
                runOnUiThread {
                    if (isDestroyed || token != liveGeneration) return@runOnUiThread
                    liveReady = true
                    setLiveIndicator(accent, "Waiting for frame…")
                }
            },
            onMessage = { raw ->
                val parsed = runCatching { JSONObject(raw) }.getOrNull() ?: return@MonitorSocket
                val b64 = parsed.optString("data")
                if (b64.isEmpty()) return@MonitorSocket
                val w = parsed.optInt("width", 0)
                val h = parsed.optInt("height", 0)
                val pageUrl = ReviewTabs.shortUrl(parsed.optString("url"))
                val bitmap = runCatching {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull() ?: return@MonitorSocket
                runOnUiThread {
                    if (isDestroyed || token != liveGeneration) return@runOnUiThread
                    livePageW = if (w > 0) w else bitmap.width
                    livePageH = if (h > 0) h else bitmap.height
                    liveImage.setImageBitmap(bitmap)
                    applyLiveMatrix()
                    liveOverlay.visibility = View.GONE
                    liveStopButton.visibility = View.VISIBLE
                    setLiveIndicator(
                        Color.parseColor("#4ADE80"),
                        if (pageUrl.isNotBlank()) "Live · $pageUrl" else "Live · ${livePageW}×${livePageH}",
                    )
                }
            },
            onClosed = { code, reason ->
                runOnUiThread {
                    if (isDestroyed || token != liveGeneration) return@runOnUiThread
                    liveReady = false
                    liveSocket = null
                    liveStopButton.visibility = View.GONE
                    if (code == 1008 || reason.contains("not running", ignoreCase = true)) {
                        setLiveIndicator(textMuted, "@$name isn't running")
                        showLiveOverlay("@$name isn't running right now.", loading = false, buttonLabel = "Start @$name") {
                            startLiveAccount(name)
                        }
                    } else {
                        setLiveIndicator(warnText, "Disconnected")
                        showLiveOverlay(reason.ifBlank { "Live stream disconnected." }, loading = false, buttonLabel = "Reconnect") {
                            connectLive(name)
                        }
                    }
                }
            },
            onError = { err ->
                runOnUiThread {
                    if (isDestroyed || token != liveGeneration) return@runOnUiThread
                    liveReady = false
                    liveSocket = null
                    liveStopButton.visibility = View.GONE
                    setLiveIndicator(rejectText, "Connection error")
                    showLiveOverlay(err.message ?: "Couldn't open live view.", loading = false, buttonLabel = "Retry") {
                        connectLive(name)
                    }
                }
            },
        )
        liveSocket = socket
        socket.start()
    }

    private fun startLiveAccount(name: String) {
        if (name in startingAccounts) return
        startingAccounts.add(name)
        liveStopButton.visibility = View.GONE
        setLiveIndicator(accent, "Starting @$name…")
        showLiveOverlay("Starting @$name… you can keep using the app while it logs in.", loading = true)
        val base = settings.server
        agentOps.execute {
            val result = runCatching { Api(this, base).postText("/agents/start", JSONObject().put("username", name), timeout = 90000) }
            runOnUiThread {
                startingAccounts.remove(name)
                if (isDestroyed) return@runOnUiThread
                result.onSuccess {
                    if (account == name && activeTab == ReviewTab.LIVE) connectLive(name)
                    if (!busy && (account == name || account == null)) refresh()
                }.onFailure { err ->
                    if (account == name && activeTab == ReviewTab.LIVE) {
                        setLiveIndicator(rejectText, "Start failed")
                        showLiveOverlay(err.message ?: "Couldn't start @$name.", loading = false, buttonLabel = "Try again") {
                            startLiveAccount(name)
                        }
                    } else {
                        showBanner("Couldn't start @$name: ${err.message ?: "error"}", BannerKind.ERROR)
                    }
                }
            }
        }
    }

    private fun updateLiveManualButton(on: Boolean) {
        liveManual = on
        if (!::liveManualButton.isInitialized) return
        liveManualButton.text = if (on) "Manual: ON" else "Manual"
        liveManualButton.setTextColor(if (on) Color.WHITE else ghostText)
        liveManualButton.background = roundedBox(if (on) accent else ghostBg, if (on) accent else ghostBorder, 8)
    }

    private fun syncLiveManual(name: String) {
        val base = settings.server
        if (base.isBlank()) return
        agentOps.execute {
            val on = runCatching {
                Api(this, base).json("/agents/status/${Api.segment(name)}", timeout = 5000).optBoolean("manual", false)
            }.getOrDefault(false)
            runOnUiThread {
                if (!isDestroyed && account == name) updateLiveManualButton(on)
            }
        }
    }

    private fun toggleLiveManual(name: String) {
        val base = settings.server
        if (base.isBlank()) return
        val next = !liveManual
        updateLiveManualButton(next)
        agentOps.execute {
            val res = runCatching {
                Api(this, base).json("/agents/manual", "POST", JSONObject().put("username", name).put("manual", next), timeout = 5000)
                    .optBoolean("manual", next)
            }
            runOnUiThread {
                if (isDestroyed || account != name) return@runOnUiThread
                res.onSuccess { updateLiveManualButton(it) }
                    .onFailure { updateLiveManualButton(!next) }
            }
        }
    }

    private fun stopLiveAccount(name: String) {
        disconnectLive()
        updateLiveManualButton(false)
        liveStopButton.visibility = View.GONE
        setLiveIndicator(textMuted, "Stopping @$name…")
        showLiveOverlay("Stopping @$name…", loading = true)
        val base = settings.server
        agentOps.execute {
            val result = runCatching { Api(this, base).postText("/agents/stop", JSONObject().put("username", name), timeout = 20000) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess {
                    if (account == name && activeTab == ReviewTab.LIVE) {
                        setLiveIndicator(textMuted, "@$name isn't running")
                        showLiveOverlay("@$name stopped.", loading = false, buttonLabel = "Start @$name") {
                            startLiveAccount(name)
                        }
                    }
                    if (!busy && (account == name || account == null)) refresh()
                }.onFailure { err ->
                    if (account == name && activeTab == ReviewTab.LIVE) {
                        setLiveIndicator(rejectText, "Stop failed")
                        showLiveOverlay(err.message ?: "Couldn't stop @$name.", loading = false, buttonLabel = "Reconnect") {
                            connectLive(name)
                        }
                    }
                }
            }
        }
    }

    private fun disconnectLive() {
        liveGeneration++
        liveReady = false
        liveConnectedAccount = null
        liveZoom = 1f
        livePanX = 0f
        livePanY = 0f
        val sock = liveSocket
        liveSocket = null
        sock?.close()
    }

    // ---- UI helpers ----

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun dp(n: Float) = (n * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    private fun roundedBox(fill: Int, stroke: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun rippleBox(fill: Int, stroke: Int, radiusDp: Int): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(Color.argb(44, 255, 255, 255)),
        roundedBox(fill, stroke, radiusDp),
        roundedBox(Color.WHITE, 0, radiusDp),
    )

    private fun iconButton(drawableRes: Int, description: String, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(drawableRes)
        contentDescription = description
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(9), dp(9), dp(9), dp(9))
        background = rippleBox(surfaceColor, borderColor, 999)
        setOnClickListener { onClick() }
    }

    private fun label(value: String, size: Float, color: Int = textPrimary, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun pill(value: String, fill: Int, stroke: Int, textColor: Int) = TextView(this).apply {
        text = value
        textSize = 11.5f
        setTextColor(textColor)
        setTypeface(null, Typeface.BOLD)
        background = roundedBox(fill, stroke, 999)
        setPadding(dp(9), dp(4), dp(9), dp(4))
        maxLines = 1
    }

    private fun styledButton(value: String, fill: Int, stroke: Int, textColor: Int, onClick: () -> Unit) = TextView(this).apply {
        text = value
        textSize = 14.5f
        setTextColor(textColor)
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        background = rippleBox(fill, stroke, 12)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun compactButton(value: String, fill: Int, stroke: Int, textColor: Int, onClick: () -> Unit) = TextView(this).apply {
        text = value
        textSize = 12.5f
        setTextColor(textColor)
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        background = rippleBox(fill, stroke, 999)
        setPadding(dp(11), dp(6), dp(11), dp(6))
        isClickable = true
        isFocusable = true
        maxLines = 1
        setOnClickListener { onClick() }
    }

    private fun styledInput(
        initial: String,
        placeholder: String,
        description: String,
        singleLine: Boolean,
        type: Int,
    ) = EditText(this).apply {
        setText(initial)
        hint = placeholder
        contentDescription = description
        setTextColor(textPrimary)
        setHintTextColor(textMuted)
        textSize = 14.5f
        background = roundedBox(surfaceAltColor, borderColor, 12)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        inputType = type
        isSingleLine = singleLine
        gravity = if (singleLine) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.TOP or Gravity.START
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }
}

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
