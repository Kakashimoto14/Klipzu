package com.klipzu.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.klipzu.app.download.Notifications

/** Hears back from Android's installer. */
class InstallReceiver : BroadcastReceiver() {
    companion object { const val EXTRA_VERSION = "version" }

    override fun onReceive(context: Context, intent: Intent) {
        val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent = (if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val foreground = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                if (foreground) {
                    context.startActivity(confirm)
                } else {
                    // Android doesn't let background apps open screens: ask via a notification.
                    val pi = PendingIntent.getActivity(context, 7, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    Notifications.update(context, "Klipzu $version is ready", "Tap to install the update.", pi)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Notifications.update(context, "Klipzu updated", "You're on version $version.")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                AppUpdater.markFailed("Install didn't finish. $msg".trim())
                Notifications.cancelUpdate(context)
            }
        }
    }
}
