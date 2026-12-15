package com.klipzu.app.update

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.klipzu.app.R
import com.klipzu.app.download.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Runs an app update in the foreground, so leaving the screen or battery saver can't cut it off. */
class UpdateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val info = AppUpdater.pending
        ServiceCompat.startForeground(
            this, Notifications.ID_UPDATE_SERVICE, notification(info?.version, 0),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (info == null || running) {
            if (!running) stopSelf()
            return START_NOT_STICKY
        }
        running = true
        scope.launch {
            AppUpdater.state.collectLatest { st ->
                if (st is AppUpdater.State.Downloading) {
                    runCatching {
                        androidx.core.app.NotificationManagerCompat.from(this@UpdateService)
                            .notify(Notifications.ID_UPDATE_SERVICE, notification(info.version, st.percent))
                    }
                }
            }
        }
        scope.launch {
            AppUpdater.downloadAndInstall(applicationContext, info)
            AppUpdater.pending = null
            ServiceCompat.stopForeground(this@UpdateService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(version: String?, percent: Int) =
        NotificationCompat.Builder(this, Notifications.CH_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_klipzu)
            .setContentTitle("Updating Klipzu${version?.let { " to $it" } ?: ""}")
            .setContentText(if (percent > 0) "Downloading… $percent%" else "Downloading…")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
