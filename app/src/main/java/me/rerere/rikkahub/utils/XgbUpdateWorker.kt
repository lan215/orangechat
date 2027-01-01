package me.rerere.rikkahub.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.last
import me.rerere.rikkahub.data.sync.awaitChatRecovery
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

internal class XgbUpdateWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params), KoinComponent {
    companion object {
        private const val CHANNEL = "xgb_updates"
        private const val ID = 762314
        fun schedule(context: Context) {
            if (!XgbUpdates.enabled) return
            markSeen(context, XgbUpdates.currentCode)
            val task = PeriodicWorkRequestBuilder<XgbUpdateWorker>(6, TimeUnit.HOURS)
                .setInitialDelay(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(CHANNEL, ExistingPeriodicWorkPolicy.KEEP, task)
        }
        fun cancelNotice(context: Context) {
            context.getSystemService(NotificationManager::class.java)?.cancel(CHANNEL, ID)
        }
        @Synchronized
        fun markSeen(context: Context, code: Int) {
            val prefs = context.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE)
            if (code >= prefs.getInt("seen", 0)) {
                prefs.edit().putInt("seen", code).apply()
                if (code >= prefs.getInt("notified", 0)) cancelNotice(context)
            }
        }
    }

    override suspend fun doWork(): Result {
        if (!XgbUpdates.enabled) return Result.success()
        val context = applicationContext
        context.awaitChatRecovery()
        val manager = context.getSystemService(NotificationManager::class.java) ?: return Result.success()
        if (!manager.areNotificationsEnabled()) return Result.success()
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "西瓜瓣更新", NotificationManager.IMPORTANCE_LOW))
        if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return Result.success()
        val checker = get<UpdateChecker>()
        val result = checker.checkUpdate(force = true, silent = true).last()
        if (result !is UiState.Success) return Result.success() // wait for the next scheduled check
        val info = result.data
        val code = info.xgbCode ?: return Result.success()
        val prefs = context.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE)
        if (!XgbUpdates.newer(info) || code <= prefs.getInt("seen", 0) || code <= prefs.getInt("notified", 0)) return Result.success()
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return Result.success()
        val tap = PendingIntent.getActivity(context, ID, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("西瓜瓣 ${info.version} 可以更新了")
            .setContentText("点开查看更新内容，确认后再下载")
            .setContentIntent(tap).setAutoCancel(true).setOnlyAlertOnce(true).build()
        synchronized(Companion) {
            if (checker.allowed(info) && code > prefs.getInt("seen", 0) && code > prefs.getInt("notified", 0)) {
                try {
                    manager.notify(CHANNEL, ID, notification)
                    prefs.edit().putInt("notified", code).apply()
                } catch (_: SecurityException) { /* permission revoked after check */ }
            }
        }
        return Result.success()
    }
}
