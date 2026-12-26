package com.klipzu.app.download

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps downloads running (with a progress notification) while the app is in the background.
 * Sticky: if Android stops the app mid-download, it restarts the service and the saved queue
 * carries on from the partial files.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var lastWidget = 0L
    private var lastNotifMs = 0L
    private var wakeLock: PowerManager.WakeLock? = null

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
                withContext(Dispatchers.IO) { Downloads.pump(this@DownloadService) }
                syncWakeLock()
                History.items.collectLatest { items ->
                    val act = items.filter { it.isActive }
                    syncWakeLock()
                    refreshWidgetAsync()
                    if (act.isEmpty() || Downloads.isWaitingOnlyOnWifi()) {
                        delay(800) // let the last update land
                        syncWakeLock()
                        if (!Downloads.hasActive() || Downloads.isWaitingOnlyOnWifi()) {
                            // Await widget refresh synchronously BEFORE stopping foreground/service so it's never killed mid-refresh.
                            withTimeoutOrNull(3_000L) { KlipzuWidget.refresh(applicationContext) }
                            releaseWakeLock()
                            ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    } else {
                        withContext(Dispatchers.IO) { Downloads.pump(this@DownloadService) }
                        syncWakeLock()
                        val now = System.currentTimeMillis()
                        val elapsed = now - lastNotifMs
                        if (elapsed < NOTIF_INTERVAL_MS) {
                            delay(NOTIF_INTERVAL_MS - elapsed)
                        }
                        lastNotifMs = System.currentTimeMillis()
                        Notifications.post(
                            this@DownloadService,
                            Notifications.ID_SERVICE,
                            Notifications.progress(this@DownloadService, act),
                        )
                    }
                }
            }
        } else {
            scope.launch(Dispatchers.IO) {
                Downloads.pump(this@DownloadService)
                syncWakeLock()
            }
        }
        return START_STICKY
    }

    /** Acquires a timeout-bounded PARTIAL_WAKE_LOCK strictly while downloads are actively running. */
    private fun syncWakeLock() {
        runCatching {
            val running = Downloads.runningCount() > 0
            if (running) {
                val wl = wakeLock ?: (getSystemService(PowerManager::class.java)
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Klipzu:DownloadWakeLock")
                    ?.apply { setReferenceCounted(false) }
                    ?.also { wakeLock = it })
                if (wl != null && !wl.isHeld) {
                    wl.acquire(WAKE_LOCK_TIMEOUT_MS)
                }
            } else {
                releaseWakeLock()
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
    }

    /** The home screen widget follows the queue, at most every few seconds (it's costly to redraw). */
    private fun refreshWidgetAsync() {
        val now = System.currentTimeMillis()
        if (now - lastWidget < 5_000L) return
        lastWidget = now
        scope.launch { runCatching { KlipzuWidget.refresh(applicationContext) } }
    }

    /** Android 15 limits data-sync services to 6 hours a day: pause politely instead of crashing. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Downloads.pauseAll()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        Downloads.onServiceState(false)
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_INTERVAL_MS = 700L
        private const val WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L
    }
}
