package com.klipzu.app.update

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ForegroundInfo
import com.klipzu.app.R
import com.klipzu.app.download.Notifications
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.klipzu.app.data.Settings
import com.klipzu.app.engine.Engine
import java.util.concurrent.TimeUnit

/** Daily: keep the download engine fresh and install new Klipzu releases. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val settings = Settings(applicationContext)
        val s = settings.current()
        if (s.autoUpdateEngine && System.currentTimeMillis() - s.lastEngineUpdate > TimeUnit.DAYS.toMillis(2)) {
            runCatching { Engine.updateEngine(applicationContext, s.nightlyEngine) }.onSuccess {
                settings.update { it.copy(lastEngineUpdate = System.currentTimeMillis()) }
            }
        }
        if (s.autoUpdateApp && AppUpdater.canInstall(applicationContext) &&
            AppUpdater.state.value !is AppUpdater.State.Downloading &&
            AppUpdater.state.value !is AppUpdater.State.Installing
        ) {
            AppUpdater.check()?.let { info ->
                // Run as a foreground job while downloading, so the phone doesn't cut the connection.
                runCatching { setForeground(foregroundInfo(info.version)) }
                AppUpdater.downloadAndInstall(applicationContext, info, background = true)
            }
        }
        return Result.success()
    }

    private fun foregroundInfo(version: String): ForegroundInfo {
        val n = NotificationCompat.Builder(applicationContext, Notifications.CH_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_klipzu)
            .setContentTitle("Updating Klipzu to $version")
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(Notifications.ID_UPDATE_SERVICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(Notifications.ID_UPDATE_SERVICE, n)
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("klipzu-updates", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
