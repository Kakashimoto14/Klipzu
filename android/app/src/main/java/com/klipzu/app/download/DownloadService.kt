package com.klipzu.app.download

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.klipzu.app.data.History
import com.klipzu.app.widget.KlipzuWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Keeps downloads running (with a progress notification) while the app is in the background.
 * Sticky: if Android stops the app mid-download, it restarts the service and the saved queue
 * carries on from the partial files.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var lastWidget = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val active = History.items.value.filter { it.isActive }
        try {
            ServiceCompat.startForeground(
                this, Notifications.ID_SERVICE, Notifications.progress(this, active),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (t: Throwable) {
            // Android refused (e.g. a restart while the app is in the background): the queue waits for the app.
            Log.w("KlipzuService", "couldn't go foreground", t)
            stopSelf()
            return START_NOT_STICKY
        }
        Downloads.onServiceState(true)
        if (watcher == null) {
            watcher = scope.launch {
                History.awaitLoaded()
                Downloads.pump(this@DownloadService)
                History.items.collectLatest { items ->
                    val act = items.filter { it.isActive }
                    refreshWidget(force = false)
                    if (act.isEmpty()) {
                        delay(800) // let the last update land
                        if (!Downloads.hasActive()) {
                            refreshWidget(force = true)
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
        } else {
            Downloads.pump(this)
        }
        return START_STICKY
    }

    /** The home screen widget follows the queue, at most every few seconds (it's costly to redraw). */
    private fun refreshWidget(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastWidget < 5_000) return
        lastWidget = now
        scope.launch { runCatching { KlipzuWidget.refresh(this@DownloadService) } }
    }

    /** Android 15 limits data-sync services to 6 hours a day: pause politely instead of crashing. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Downloads.pauseAll()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        Downloads.onServiceState(false)
        scope.cancel()
        super.onDestroy()
    }
}
