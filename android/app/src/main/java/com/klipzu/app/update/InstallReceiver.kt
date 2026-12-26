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
import java.io.File

/** Hears back from Android's installer. */
class InstallReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_VERSION = "version"
        const val EXTRA_APK = "apk"

        /** Opens an installer screen now if Klipzu is on screen, otherwise via a notification. */
        fun openOrNotify(context: Context, screen: Intent, version: String) {
            screen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val foreground = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (foreground && runCatching { context.startActivity(screen) }.isSuccess) return
            val pi = PendingIntent.getActivity(context, 7, screen, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            Notifications.update(context, "Klipzu $version is ready", "Tap to install the update.", pi)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                AppUpdater.markPendingUserAction()
                val confirm: Intent = (if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                openOrNotify(context, confirm, version)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdater.markInstalled()
                Notifications.update(context, "Klipzu updated", "You're on version $version.")
            }
            else -> {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                val apk = intent.getStringExtra(EXTRA_APK)?.let(::File)?.takeIf { it.exists() }
                Notifications.cancelUpdate(context)
                when {
                    status == PackageInstaller.STATUS_FAILURE_ABORTED -> AppUpdater.markFailed("Update cancelled. Tap Update now to try again.")
                    status == PackageInstaller.STATUS_FAILURE_CONFLICT || status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        AppUpdater.markFailed("This update doesn't match the installed app. Install it once from the GitHub release page. $msg".trim())
                    status == PackageInstaller.STATUS_FAILURE_STORAGE -> AppUpdater.markFailed("Not enough storage to install the update.")
                    // Some phones block this kind of install: hand the file to the system installer screen.
                    apk != null -> {
                        AppUpdater.markPendingUserAction()
                        AppUpdater.installLegacy(context, apk, version)
                    }
                    else -> AppUpdater.markFailed("Install didn't finish. $msg".trim())
                }
            }
        }
    }
}
