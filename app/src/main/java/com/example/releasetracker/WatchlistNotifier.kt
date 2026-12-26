package com.example.releasetracker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import java.time.LocalDate
import java.util.concurrent.TimeUnit

object WatchlistNotificationPrefs {
    private const val PREFS = "watchbeacon_notify_prefs"
    private const val KEY_ENABLED = "alerts_enabled"
    private const val KEY_NOTIFIED_IDS = "notified_ids"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) scheduleDailyCheck(context) else WorkManager.getInstance(context).cancelUniqueWork("watchbeacon_daily_alerts")
    }

    fun hasNotified(context: Context, tag: String): Boolean {
        val set = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_NOTIFIED_IDS, emptySet()) ?: emptySet()
        return tag in set
    }

    fun markNotified(context: Context, tag: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = (prefs.getStringSet(KEY_NOTIFIED_IDS, emptySet()) ?: emptySet()).toMutableSet()
        set.add(tag)
        prefs.edit().putStringSet(KEY_NOTIFIED_IDS, set).apply()
    }

    fun scheduleDailyCheck(context: Context) {
        val req = PeriodicWorkRequestBuilder<WatchlistAlertWorker>(12, TimeUnit.HOURS)
            .setInitialDelay(15, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "watchbeacon_daily_alerts",
            ExistingPeriodicWorkPolicy.KEEP,
            req
        )
    }

    fun triggerImmediateCheck(context: Context) {
        if (!isEnabled(context)) return
        val oneOff = OneTimeWorkRequestBuilder<WatchlistAlertWorker>().build()
        WorkManager.getInstance(context).enqueue(oneOff)
    }
}

class WatchlistAlertWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (!WatchlistNotificationPrefs.isEnabled(applicationContext)) return Result.success()
        if (!TrialManager.isUnlocked(applicationContext) && TrialManager.daysRemaining(applicationContext) <= 0) return Result.success()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return Result.success()

        ensureChannel()
        val todayIso = LocalDate.now().toString()
        val saved = WatchlistStore.load(applicationContext)

        for (item in saved) {
            if (item.rawSortDate == todayIso) {
                val tag = "wl_${item.id}_$todayIso"
                if (!WatchlistNotificationPrefs.hasNotified(applicationContext, tag)) {
                    val subtitle = if (item.first_air_date == null) "Drops today in Cinema / VOD" else "New episode / premiere today"
                    fireNotification(item.id, "🎬 Out Today: ${item.displayTitle}", subtitle)
                    WatchlistNotificationPrefs.markNotified(applicationContext, tag)
                }
            }
        }

        val boxing = runCatching { BoxingRepository.fetchEvents() }.getOrElse { BoxingRepository.fallbackEvents }
        for (ev in boxing) {
            val isResult = ev.ukTime == "FINAL RESULT" || ev.title.startsWith("RESULT:")
            if (!isResult && ev.date == todayIso) {
                val tag = "box_${ev.id}_$todayIso"
                if (!WatchlistNotificationPrefs.hasNotified(applicationContext, tag)) {
                    fireNotification(ev.id, "🥊 Fight Night Tonight: ${ev.title}", "${ev.ukTime} • ${ev.broadcaster}")
                    WatchlistNotificationPrefs.markNotified(applicationContext, tag)
                }
            }
        }

        return Result.success()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                "watchbeacon_releases",
                "Watchlist & Fight Night Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "On-device release day and Boxing PPV notifications"
            }
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private fun fireNotification(id: Int, title: String, text: String) {
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            applicationContext,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(applicationContext, "watchbeacon_releases")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(applicationContext).notify(id, notif)
    }
}
