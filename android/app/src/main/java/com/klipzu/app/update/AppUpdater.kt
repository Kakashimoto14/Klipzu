package com.klipzu.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import com.klipzu.app.BuildConfig
import com.klipzu.app.download.Notifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val size: Long)

/**
 * Updates Klipzu from the GitHub releases of the Klipzu repo.
 * After the first update Klipzu is the "installer of record", and on
 * Android 12+ later updates install without a confirmation tap.
 */
object AppUpdater {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val info: UpdateInfo) : State
        data class Downloading(val info: UpdateInfo, val percent: Int) : State
        data class Installing(val info: UpdateInfo) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    fun currentVersion(): String = BuildConfig.VERSION_NAME.substringBefore("-")

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        _state.value = State.Checking
        try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Klipzu-Android")
                .build()
            val body = http.newCall(req).execute().use { r ->
                if (r.code == 404) { _state.value = State.UpToDate; return@withContext null }
                if (r.code == 403 || r.code == 429) error("GitHub is busy right now. Klipzu will try again later.")
                if (!r.isSuccessful) error("GitHub answered ${r.code}")
                r.body!!.string()
            }
            val release = json.parseToJsonElement(body).jsonObject
            val tag = (release["tag_name"] as? JsonPrimitive)?.contentOrNull.orEmpty().removePrefix("v")
            if (!isNewer(tag, currentVersion())) { _state.value = State.UpToDate; return@withContext null }
            val assets = (release["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
                .filter { (it["name"] as? JsonPrimitive)?.contentOrNull?.endsWith(".apk") == true }
            val asset = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi ->
                assets.firstOrNull { (it["name"] as JsonPrimitive).content.contains(abi) }
            } ?: assets.firstOrNull { (it["name"] as JsonPrimitive).content.contains("universal") }
                ?: error("This release has no APK for your phone.")
            val info = UpdateInfo(
                version = tag,
                notes = (release["body"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                apkUrl = (asset["browser_download_url"] as JsonPrimitive).content,
                size = (asset["size"] as? JsonPrimitive)?.longOrNull ?: 0,
            )
            _state.value = State.Available(info)
            info
        } catch (t: Throwable) {
            _state.value = State.Failed(
                if (t is IllegalStateException) t.message.orEmpty() else "Couldn't check for updates. Check your connection."
            )
            null
        }
    }

    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.split(".", "-").mapNotNull { it.toIntOrNull() }.let { it + List(3 - it.size.coerceAtMost(3)) { 0 } }
        val a = parts(candidate); val b = parts(current)
        for (i in 0 until 3) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            context.startActivity(
                Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** Downloads the APK and hands it to Android's installer. */
    suspend fun downloadAndInstall(context: Context, info: UpdateInfo, background: Boolean = false) = withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
            val apk = File(dir, "klipzu-${info.version}.apk")
            val req = Request.Builder().url(info.apkUrl).header("User-Agent", "Klipzu-Android").build()
            var total = 0L
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("Download failed (${r.code})")
                total = r.body!!.contentLength().takeIf { it > 0 } ?: info.size
                var done = 0L
                var lastPct = -1
                r.body!!.byteStream().use { input ->
                    apk.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val pct = if (total > 0) (done * 100 / total).toInt() else 0
                            if (pct != lastPct) {
                                lastPct = pct
                                _state.value = State.Downloading(info, pct)
                                if (background) Notifications.update(context, "Updating Klipzu", "Downloading ${info.version}…", progress = pct)
                            }
                        }
                    }
                }
            }
            if (total > 0 && apk.length() != total) error("The download was cut off. Try again.")
            verify(context, apk, info)
            _state.value = State.Installing(info)
            if (useLegacyInstaller()) {
                installLegacy(context, apk, info.version)
                // The system screen takes over; if it's dismissed, the Update button is still there.
                _state.value = State.Available(info)
            } else install(context, apk, info)
        } catch (t: Throwable) {
            _state.value = State.Failed("Update failed. ${t.message.orEmpty()}".trim())
            if (background) Notifications.update(context, "Klipzu update failed", "Open Klipzu to try again.")
        }
    }

    /** Refuse a broken file or one that isn't a newer Klipzu, before Android shows a vague error. */
    @Suppress("DEPRECATION")
    private fun verify(context: Context, apk: File, info: UpdateInfo) {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, 0)
            ?: error("The downloaded file isn't a valid app. Try again.")
        if (archive.packageName != context.packageName) error("The release file is for a different app (${archive.packageName}).")
        val mine = pm.getPackageInfo(context.packageName, 0)
        val newCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        val myCode = if (Build.VERSION.SDK_INT >= 28) mine.longVersionCode else mine.versionCode.toLong()
        if (newCode <= myCode) error("Release ${info.version} isn't newer than this app.")
    }

    /**
     * Xiaomi, Redmi and POCO phones (MIUI/HyperOS) often reject app-to-app session installs,
     * so there Klipzu opens the system installer screen instead.
     */
    fun useLegacyInstaller(): Boolean {
        val names = setOf("xiaomi", "redmi", "poco")
        return Build.MANUFACTURER.lowercase() in names || Build.BRAND.lowercase() in names
    }

    internal fun installLegacy(context: Context, apk: File, version: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        InstallReceiver.openOrNotify(context, intent, version)
    }

    private fun install(context: Context, apk: File, info: UpdateInfo) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("klipzu.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out, 1 shl 16) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val callback = PendingIntent.getBroadcast(
                    context, sessionId,
                    Intent(context, InstallReceiver::class.java)
                        .putExtra(InstallReceiver.EXTRA_VERSION, info.version)
                        .putExtra(InstallReceiver.EXTRA_APK, apk.absolutePath),
                    flags,
                )
                session.commit(callback.intentSender)
            }
        } catch (t: Throwable) {
            // Some phones refuse sessions outright: fall back to the system installer screen.
            runCatching { installer.abandonSession(sessionId) }
            installLegacy(context, apk, info.version)
        }
    }

    internal fun markFailed(message: String) { _state.value = State.Failed(message) }
}
