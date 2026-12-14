package com.klipzu.app.update

import android.content.Context
import androidx.work.Constraints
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
        if (s.autoUpdateApp && AppUpdater.canInstall(applicationContext)) {
            AppUpdater.check()?.let { AppUpdater.downloadAndInstall(applicationContext, it, background = true) }
        }
        return Result.success()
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
