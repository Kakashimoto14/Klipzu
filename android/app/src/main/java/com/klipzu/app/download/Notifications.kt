package com.klipzu.app.download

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
import com.klipzu.app.R
import com.klipzu.app.data.DownloadItem
import com.klipzu.app.ui.MainActivity

object Notifications {
    const val CH_PROGRESS = "downloads"
    const val CH_DONE = "finished"
    const val CH_UPDATES = "updates"
    const val ID_SERVICE = 1
    const val ID_UPDATE = 2
    const val ID_UPDATE_SERVICE = 3

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(listOf(
            NotificationChannel(CH_PROGRESS, "Downloads in progress", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CH_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CH_UPDATES, "App updates", NotificationManager.IMPORTANCE_DEFAULT),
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

    fun progress(context: Context, active: List<DownloadItem>) = NotificationCompat.Builder(context, CH_PROGRESS)
        .setSmallIcon(R.drawable.ic_stat_klipzu)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setContentIntent(openApp(context))
        .apply {
            val running = active.firstOrNull { it.status == com.klipzu.app.data.Status.RUNNING } ?: active.firstOrNull()
            if (running == null) {
                setContentTitle("Klipzu").setContentText("Getting ready…").setProgress(0, 0, true)
            } else {
                val more = active.size - 1
                setContentTitle(running.title)
                setContentText(buildString {
                    append(running.stage.ifBlank { "Downloading" })
                    if (running.progress > 0) append(" · ${running.progress.toInt()}%")
                    if (more > 0) append(" · $more more")
                })
                if (running.progress > 0) setProgress(100, running.progress.toInt(), false) else setProgress(0, 0, true)
            }
        }
        .build()

    fun finished(context: Context, item: DownloadItem) {
        if (!canPost(context)) return
        val open = item.firstUri?.let { uri ->
            PendingIntent.getActivity(
                context, item.id.hashCode(),
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.files.first().mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            )
        } ?: openApp(context)
        val n = NotificationCompat.Builder(context, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_klipzu)
            .setContentTitle(if (item.error == null) "Saved" else "Download failed")
            .setContentText(item.error ?: item.title)
            .setContentIntent(if (item.error == null) open else openApp(context))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(item.id.hashCode(), n) }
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
        runCatching { NotificationManagerCompat.from(context).notify(ID_UPDATE, n) }
    }

    fun cancelUpdate(context: Context) = NotificationManagerCompat.from(context).cancel(ID_UPDATE)
}
