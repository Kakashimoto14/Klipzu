package com.klipzu.app.download

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.klipzu.app.R
import com.klipzu.app.data.DownloadItem
import com.klipzu.app.data.Status
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.MainActivity

object Notifications {
    const val CH_PROGRESS = "downloads"
    const val CH_DONE = "finished"
    const val CH_UPDATES = "updates"
    const val ID_SERVICE = 1
    const val ID_UPDATE = 2
    const val ID_UPDATE_SERVICE = 3
    const val ID_CLIPBOARD = 4

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(listOf(
            NotificationChannel(CH_PROGRESS, context.getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CH_DONE, context.getString(R.string.channel_done), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CH_UPDATES, context.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_DEFAULT),
        ))
    }

    private fun canPost(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun openApp(context: Context, tab: String = "downloads"): PendingIntent = PendingIntent.getActivity(
        context, tab.hashCode(),
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, tab)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(context: Context, what: String): PendingIntent = PendingIntent.getBroadcast(
        context, what.hashCode(),
        Intent(context, ActionReceiver::class.java).setAction(what),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun progress(context: Context, active: List<DownloadItem>) = NotificationCompat.Builder(context, CH_PROGRESS)
        .setSmallIcon(R.drawable.ic_stat_klipzu)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setContentIntent(openApp(context))
        .apply {
            val running = active.filter { it.status == Status.RUNNING }
            val current = running.firstOrNull() ?: active.firstOrNull()
            if (current == null) {
                setContentTitle(context.getString(R.string.app_name)).setContentText(context.getString(R.string.stage_preparing)).setProgress(0, 0, true)
            } else {
                val more = active.size - 1
                setContentTitle(current.title)
                setContentText(buildString {
                    append(current.waiting ?: current.stage.ifBlank { context.getString(R.string.status_queued) })
                    if (current.progress > 0 && current.waiting == null) append(" · ${current.progress.toInt()}%")
                    Format.speed(current.speedBps)?.let { append(" · $it") }
                    if (more > 0) append(" · ").append(context.getString(R.string.n_more, more))
                })
                if (current.progress > 0) setProgress(100, current.progress.toInt(), false) else setProgress(0, 0, current.waiting == null)
                addAction(0, context.getString(R.string.action_pause_all), action(context, ActionReceiver.PAUSE_ALL))
            }
        }
        .build()

    fun finished(context: Context, item: DownloadItem) {
        if (!canPost(context)) return
        val notifId = 1000 + ((item.id.hashCode() and 0x7FFF_FFFF) % 1_000_000)
        val open = item.firstUri?.let { uri ->
            PendingIntent.getActivity(
                context, notifId,
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.files.first().mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } ?: openApp(context)
        val failed = item.status == Status.FAILED
        val n = NotificationCompat.Builder(context, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_klipzu)
            .setContentTitle(context.getString(if (failed) R.string.notif_failed else R.string.notif_saved))
            .setContentText(if (failed) item.error else listOfNotNull(item.title, item.notice).joinToString(" · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (failed) "${item.title}\n${item.error}" else listOfNotNull(item.title, item.notice).joinToString("\n")))
            .setContentIntent(if (failed) openApp(context) else open)
            .setAutoCancel(true)
            .build()
        post(context, notifId, n)
    }

    /** A copied link was downloaded on its own (Settings > Clipboard): say so, never silently. */
    fun autoDownload(context: Context, title: String) {
        if (!canPost(context)) return
        val n = NotificationCompat.Builder(context, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_klipzu)
            .setContentTitle(context.getString(R.string.notif_auto_download))
            .setContentText(title)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()
        post(context, ID_CLIPBOARD, n)
    }

    fun update(context: Context, title: String, text: String, intent: PendingIntent? = null, progress: Int? = null) {
        if (!canPost(context)) return
        val n = NotificationCompat.Builder(context, CH_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_klipzu)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setContentIntent(intent ?: openApp(context, "settings"))
            .setAutoCancel(progress == null)
            .apply { if (progress != null) setProgress(100, progress, progress == 0) }
            .build()
        post(context, ID_UPDATE, n)
    }

    /** Shows a notification if the user allows them (Android 13+ asks); never throws. */
    @android.annotation.SuppressLint("MissingPermission") // checked right here
    fun post(context: Context, id: Int, n: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }

    fun cancelUpdate(context: Context) = NotificationManagerCompat.from(context).cancel(ID_UPDATE)

    /** Buttons on the progress notification. */
    class ActionReceiver : BroadcastReceiver() {
        companion object { const val PAUSE_ALL = "com.klipzu.app.PAUSE_ALL" }

        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == PAUSE_ALL) Downloads.pauseAll()
        }
    }
}
