package com.klipzu.app.download

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.klipzu.app.data.History
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Keeps downloads running (with a progress notification) while the app is in the background. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val active = History.items.value.filter { it.isActive }
        ServiceCompat.startForeground(
            this, Notifications.ID_SERVICE, Notifications.progress(this, active),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        Downloads.pump(this)
        if (watcher == null) {
            watcher = scope.launch {
                History.items.collectLatest { items ->
                    val act = items.filter { it.isActive }
                    if (act.isEmpty()) {
                        delay(800) // let the last update land
                        if (!Downloads.hasActive()) {
                            ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    } else {
                        Downloads.pump(this@DownloadService)
                        runCatching {
                            NotificationManagerCompat.from(this@DownloadService)
                                .notify(Notifications.ID_SERVICE, Notifications.progress(this@DownloadService, act))
                        }
                        delay(700) // don't flood the notification shade
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
