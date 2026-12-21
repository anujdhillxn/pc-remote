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
import java.util.concurrent.TimeUnit

class InboxWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val settings = Settings(applicationContext)
        val server = settings.server
        if (!settings.enabled || server.isBlank()) return Result.success()
        return try {
            val data = Api(applicationContext, server).json("/mobile/inbox")
            check(data.optString("service") == "igbot" && data.optInt("apiVersion") == 1) { "Incompatible server" }
            synchronized(lock) {
                if (isStopped || settings.server != server || !settings.enabled) return Result.success()
                val total = data.getInt("total")
                val manager = applicationContext.getSystemService(NotificationManager::class.java)
                if (total < settings.threshold) {
                    settings.reminder(ReminderPolicy.State())
                    manager.cancel(NOTIFICATION)
                } else if (!foreground && allowed(applicationContext) && ReminderPolicy.due(total, settings.threshold, System.currentTimeMillis(), settings.reminder)) {
                    val accounts = data.getJSONArray("accounts")
                    val summary = (0 until accounts.length()).map { accounts.getJSONObject(it) }
                        .filter { it.getInt("total") > 0 }.joinToString(" · ") { "@${it.getString("username")}: ${it.getInt("total")}" }
                    val intent = Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    val tap = PendingIntent.getActivity(applicationContext, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    manager.notify(NOTIFICATION, Notification.Builder(applicationContext, CHANNEL)
                        .setSmallIcon(R.drawable.ic_inbox).setContentTitle("$total things waiting for you")
                        .setContentText(summary).setStyle(Notification.BigTextStyle().bigText(summary))
                        .setContentIntent(tap).setAutoCancel(true).setNumber(total)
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

    companion object {
        const val CHANNEL = "review"
        const val NOTIFICATION = 1
        val lock = Any()
        @Volatile var foreground = false
        fun allowed(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                manager.areNotificationsEnabled() && (manager.getNotificationChannel(CHANNEL)?.importance ?: NotificationManager.IMPORTANCE_DEFAULT) != NotificationManager.IMPORTANCE_NONE
        }
        fun schedule(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Waiting for review", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Review queue reminders, spaced 1, 2, 4, then 8 hours apart."
            })
            val work = WorkManager.getInstance(context)
            val settings = Settings(context)
            if (!settings.enabled || settings.server.isBlank()) {
                work.cancelUniqueWork("review-inbox")
                manager.cancel(NOTIFICATION)
                return
            }
            work.enqueueUniquePeriodicWork("review-inbox", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<InboxWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
    }
}
