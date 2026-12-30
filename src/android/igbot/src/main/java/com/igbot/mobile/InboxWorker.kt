package com.igbot.mobile

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.*
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class InboxWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val settings = Settings(applicationContext)
        val server = settings.server
        if (server.isBlank()) return Result.success()
        return try {
            // Re-discover after DHCP changes, but never open an approval dialog from a worker.
            val current = Api.connect(applicationContext, server)
            val data = Api(applicationContext, current.url).inbox()
            check(data.optString("service") == "igbot" && data.optInt("apiVersion") == 1) { "Incompatible server" }
            synchronized(lock) {
                if (isStopped || settings.server != server) return Result.success()
                alertNeedsHuman(data, settings)
                if (!settings.enabled) return Result.success()
                val total = data.getInt("total")
                val manager = applicationContext.getSystemService(NotificationManager::class.java)
                if (total < settings.threshold) {
                    settings.reminder(ReminderPolicy.State())
                    manager.cancel(NOTIFICATION)
                } else if (!foreground && allowed(applicationContext) && ReminderPolicy.due(total, settings.threshold, System.currentTimeMillis(), settings.reminder)) {
                    val accounts = data.getJSONArray("accounts")
                    val summary = (0 until accounts.length()).map { accounts.getJSONObject(it) }
                        .filter { it.getInt("total") > 0 }.joinToString(" · ") { "@${it.getString("username")}: ${it.getInt("total")}" }
                    manager.notify(NOTIFICATION, Notification.Builder(applicationContext, CHANNEL)
                        .setSmallIcon(R.drawable.ic_inbox).setContentTitle("$total things waiting for you")
                        .setContentText(summary).setStyle(Notification.BigTextStyle().bigText(summary))
                        .setContentIntent(openApp()).setAutoCancel(true).setNumber(total)
                        .setVisibility(Notification.VISIBILITY_PRIVATE).setCategory(Notification.CATEGORY_REMINDER).build())
                    settings.reminder(ReminderPolicy.afterNotification(System.currentTimeMillis(), settings.reminder))
                }
            }
            Result.success()
        } catch (_: Exception) {
            // Offline is normal for a Wi-Fi companion. The next periodic check retries;
            // do not report an empty inbox or reset the notification backoff.
            Result.success()
        }
    }

    private fun openApp(): PendingIntent {
        val intent = Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(applicationContext, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** One alert per account that is stuck until a person acts, apart from the queue reminders and their backoff. */
    private fun alertNeedsHuman(data: JSONObject, settings: Settings) {
        val accounts = data.getJSONArray("accounts")
        val stuck = (0 until accounts.length()).map { accounts.getJSONObject(it) }
            .filter { it.optBoolean("needsHuman") }.associateBy { it.getString("username") }
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val before = settings.alerted
        (before - stuck.keys).forEach { manager.cancel(it, NEEDS_YOU) }
        if (!allowed(applicationContext, ALERTS)) { settings.alerted = before intersect stuck.keys; return }
        for ((username, item) in stuck - before) {
            val reason = item.optString("needs").ifBlank { "It's waiting for you to log in or finish a check." }
            manager.notify(username, NEEDS_YOU, Notification.Builder(applicationContext, ALERTS)
                .setSmallIcon(R.drawable.ic_inbox).setContentTitle("@$username needs you")
                .setContentText(reason).setStyle(Notification.BigTextStyle().bigText(reason))
                .setContentIntent(openApp()).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setCategory(Notification.CATEGORY_ERROR).build())
        }
        settings.alerted = stuck.keys
    }

    companion object {
        const val ALERTS = "needs-you"
        const val NEEDS_YOU = 2
        const val CHANNEL = "review"
        const val NOTIFICATION = 1
        val lock = Any()
        @Volatile var foreground = false
        fun allowed(context: Context, channel: String = CHANNEL): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                manager.areNotificationsEnabled() && (manager.getNotificationChannel(channel)?.importance ?: NotificationManager.IMPORTANCE_DEFAULT) != NotificationManager.IMPORTANCE_NONE
        }
        fun schedule(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Waiting for review", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Review queue reminders, spaced 1, 2, 4, then 8 hours apart."
            })
            manager.createNotificationChannel(NotificationChannel(ALERTS, "Account needs you", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "An account is logged out, or Instagram wants a check only you can do."
            })
            val work = WorkManager.getInstance(context)
            val settings = Settings(context)
            if (!settings.enabled) manager.cancel(NOTIFICATION)
            if (settings.server.isBlank()) {
                work.cancelUniqueWork("review-inbox")
                return
            }
            work.enqueueUniquePeriodicWork("review-inbox", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<InboxWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
    }
}
