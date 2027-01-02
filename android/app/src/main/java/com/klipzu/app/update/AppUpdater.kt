package com.klipzu.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.klipzu.app.BuildConfig
import com.klipzu.app.download.Notifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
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

/** [sha256] is the release's own checksum of the APK (lowercase hex), when the release has one. */
data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val size: Long, val sha256: String? = null)

/**
 * Updates Klipzu from GitHub releases (see UPDATE_REPOS in build.gradle.kts).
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
    private val downloadMutex = Mutex()
    private val http by lazy {
        com.klipzu.app.net.NetClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
    private val json = Json { ignoreUnknownKeys = true }

    fun currentVersion(): String = BuildConfig.VERSION_NAME.substringBefore("-")

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        _state.value = State.Checking
        try {
            val release = newestRelease()
            val tag = release.tag()
            if (!isNewer(tag, currentVersion())) { _state.value = State.UpToDate; return@withContext null }
            val assets = (release["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            fun JsonObject.name() = (this["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val apkName = UpdateCheck.pickAsset(assets.map { it.name() }, Build.SUPPORTED_ABIS.toList())
                ?: error("This release has no APK for your phone.")
            val asset = assets.first { it.name() == apkName }
            // The release's SHA256SUMS.txt (written by CI) and GitHub's own digest of the file.
            val sums = assets.firstOrNull { it.name() == "SHA256SUMS.txt" }
                ?.let { (it["browser_download_url"] as? JsonPrimitive)?.contentOrNull }
                ?.let { url -> runCatching { fetchText(url) }.getOrNull() }
                ?.let { UpdateCheck.fromSums(it, apkName) }
            val digest = UpdateCheck.expectedChecksum(UpdateCheck.digestField((asset["digest"] as? JsonPrimitive)?.contentOrNull), sums)
            val info = UpdateInfo(
                version = tag,
                notes = (release["body"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                apkUrl = (asset["browser_download_url"] as JsonPrimitive).content,
                size = (asset["size"] as? JsonPrimitive)?.longOrNull ?: 0,
                sha256 = digest,
            )
            _state.value = State.Available(info)
            info
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _state.value = State.Failed(
                if (t is IllegalStateException) t.message.orEmpty() else "Couldn't check for updates. Check your connection."
            )
            null
        }
    }

    private fun JsonObject.tag() = (this["tag_name"] as? JsonPrimitive)?.contentOrNull.orEmpty().removePrefix("v")

    /**
     * The newest release across every place Klipzu publishes to. One place being missing, private
     * or busy doesn't matter while another one answers.
     */
    private suspend fun newestRelease(): JsonObject = coroutineScope {
        val answers = BuildConfig.UPDATE_REPOS.split(",").map { repo -> async { runCatching { latestRelease(repo) } } }.awaitAll()
        val found = answers.mapNotNull { it.getOrNull() }
        UpdateCheck.newest(found.map { it.tag() })?.let { found[it] }
            ?: throw answers.firstNotNullOfOrNull { it.exceptionOrNull() } ?: IllegalStateException("Couldn't find Klipzu's updates.")
    }

    /** [repo]'s latest release, or null when it has none (or isn't public). */
    private fun latestRelease(repo: String): JsonObject? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Klipzu-Android")
            .build()
        return http.newCall(req).execute().use { r ->
            if (r.code == 404) return null
            if (r.code == 403 || r.code == 429) error("GitHub is busy right now. Klipzu will try again later.")
            if (!r.isSuccessful) error("GitHub answered ${r.code}")
            json.parseToJsonElement(r.body!!.string()).jsonObject
        }
    }

    fun isNewer(candidate: String, current: String): Boolean = UpdateCheck.isNewer(candidate, current)

    private fun fetchText(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", "Klipzu-Android").build()
        return http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            r.body!!.string().take(64 * 1024)
        }
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching {
                context.startActivity(
                    Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    /**
     * Starts the update in a foreground service, so it keeps going if you leave the screen or
     * the app, and the phone doesn't cut the connection.
     */
    fun startUpdate(context: Context, info: UpdateInfo) {
        if (_state.value is State.Downloading || _state.value is State.Installing) return
        pending = info
        _state.value = State.Downloading(info, 0)
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, UpdateService::class.java))
        }.onFailure {
            pending = null
            _state.value = State.Failed("Couldn't start the updater service. Try again.")
        }
    }

    /** Retries or resumes installation if the system installer prompt was dismissed or stalled. */
    fun retryInstall(context: Context, info: UpdateInfo) {
        if (_state.value is State.Downloading) return
        _state.value = State.Available(info)
        startUpdate(context, info)
    }

    @Volatile internal var pending: UpdateInfo? = null

    /** Downloads the APK (resuming after dropped connections) and hands it to Android's installer. */
    suspend fun downloadAndInstall(context: Context, info: UpdateInfo, background: Boolean = false) = withContext(Dispatchers.IO) {
        if (!downloadMutex.tryLock()) return@withContext
        try {
            val dir = File(context.cacheDir, "update").apply { mkdirs() }
            val apk = File(dir, "klipzu-${info.version}.apk")
            // Keep a partial file of this version to resume; drop anything else.
            dir.listFiles()?.filter { !it.name.startsWith(apk.name) }?.forEach { it.delete() }
            val progress: (Int) -> Unit = { pct ->
                _state.value = State.Downloading(info, pct)
                if (background) Notifications.update(context, "Updating Klipzu", "Downloading ${info.version}…", progress = pct)
            }
            // Several connections at once (much faster on most networks); one connection if the server says no.
            val total = (if (info.size > 4L shl 20) runCatching { fetchParallel(info, apk, progress) }
                .onFailure {
                    if (it is CancellationException) throw it
                    dir.listFiles()?.filter { f -> f.name.startsWith("${apk.name}.part") }?.forEach { f -> f.delete() }
                }
                .getOrNull() else null) ?: fetch(info, apk, progress)
            if (total > 0 && apk.length() != total) {
                apk.delete()
                error("The download was cut off. Try again.")
            }
            try {
                verify(context, apk, info)
            } catch (t: Throwable) {
                apk.delete()
                throw t
            }
            _state.value = State.Installing(info)
            if (useLegacyInstaller()) {
                installLegacy(context, apk, info.version)
                // The system screen takes over; if it's dismissed, the Update button is still there.
                _state.value = State.Available(info)
            } else install(context, apk, info)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _state.value = State.Failed(friendlyFailure(t))
            if (background) Notifications.update(context, "Klipzu update failed", "Open Klipzu to try again.")
        } finally {
            downloadMutex.unlock()
        }
    }

    private fun friendlyFailure(t: Throwable): String = when (t) {
        is java.net.UnknownHostException -> "Update failed: you're offline. Connect and try again."
        is java.io.IOException -> "Update failed: the connection kept dropping. Try again on Wi-Fi."
        else -> "Update failed. ${t.message.orEmpty()}".trim()
    }

    private const val PARTS = 8

    /**
     * Downloads [info]'s APK in [PARTS] pieces at once, each resuming on its own after a dropped
     * connection, then joins them into [dest]. Throws if the server doesn't take byte ranges.
     */
    private suspend fun fetchParallel(info: UpdateInfo, dest: File, onPct: (Int) -> Unit): Long = coroutineScope {
        val total = info.size
        if (dest.length() == total) return@coroutineScope total
        dest.delete()
        val chunk = (total + PARTS - 1) / PARTS
        val parts = (0 until PARTS).map { i ->
            val start = i * chunk
            Triple(File(dest.path + ".part$i"), start, minOf(total, start + chunk) - 1)
        }
        val done = java.util.concurrent.atomic.AtomicLong(parts.sumOf { it.first.length() })
        var lastPct = -1
        val report = { synchronized(this@AppUpdater) {
            val pct = (done.get() * 100 / total).toInt()
            if (pct != lastPct) { lastPct = pct; onPct(pct) }
        } }
        parts.map { (file, start, end) ->
            async(Dispatchers.IO) { fetchRange(info.apkUrl, file, start, end, done, report) }
        }.awaitAll()
        dest.outputStream().use { out -> parts.forEach { (f, _, _) -> f.inputStream().use { it.copyTo(out, 1 shl 16) } } }
        parts.forEach { it.first.delete() }
        total
    }

    private suspend fun fetchRange(url: String, file: File, start: Long, end: Long, done: java.util.concurrent.atomic.AtomicLong, report: () -> Unit) {
        val size = end - start + 1
        var lastError: Throwable? = null
        for (attempt in 0 until 8) {
            if (file.length() == size) return
            if (file.length() > size) { done.addAndGet(-file.length()); file.delete() }
            if (attempt > 0) kotlinx.coroutines.delay(1000L * attempt)
            try {
                val have = file.length()
                val req = Request.Builder().url(url).header("User-Agent", "Klipzu-Android")
                    .header("Range", "bytes=${start + have}-$end").build()
                http.newCall(req).execute().use { r ->
                    if (r.code != 206) throw IllegalStateException("No byte ranges (HTTP ${r.code}).")
                    val body = r.body ?: throw java.io.IOException("Empty response")
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(file, true).use { out ->
                            val buf = ByteArray(1 shl 16)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done.addAndGet(n.toLong())
                                report()
                            }
                        }
                    }
                }
            } catch (e: IllegalStateException) {
                throw e
            } catch (e: java.io.IOException) {
                lastError = e
            }
        }
        if (file.length() != size) throw lastError ?: java.io.IOException("The connection kept dropping.")
    }

    /**
     * Downloads into [dest], resuming with HTTP Range after a dropped connection
     * (up to 8 tries, waiting a little longer each time). Returns the full size, or 0 if unknown.
     */
    private suspend fun fetch(info: UpdateInfo, dest: File, onPct: (Int) -> Unit): Long {
        var total = info.size
        var lastPct = -1
        var lastError: Throwable? = null
        for (attempt in 0 until 8) {
            if (total > 0 && dest.length() == total) return total
            if (attempt > 0) kotlinx.coroutines.delay(1500L * attempt)
            try {
                val have = dest.length()
                val req = Request.Builder().url(info.apkUrl).header("User-Agent", "Klipzu-Android")
                    .apply { if (have > 0) header("Range", "bytes=$have-") }
                    .build()
                http.newCall(req).execute().use { r ->
                    if (r.code == 416) { dest.delete(); return@use }
                    if (!r.isSuccessful) throw IllegalStateException("Download failed (HTTP ${r.code}).")
                    val append = r.code == 206 && have > 0
                    val body = r.body ?: throw java.io.IOException("Empty response")
                    if (!append) {
                        dest.delete()
                        body.contentLength().takeIf { it > 0 }?.let { total = it }
                    } else {
                        r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.let { total = it }
                    }
                    var done = if (append) have else 0L
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(dest, append).use { out ->
                            val buf = ByteArray(1 shl 16)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                if (pct != lastPct) { lastPct = pct; onPct(pct) }
                            }
                        }
                    }
                }
                if (total <= 0 || dest.length() >= total) return total
            } catch (e: IllegalStateException) {
                throw e
            } catch (e: java.io.IOException) {
                lastError = e // dropped connection: resume on the next try
            }
        }
        throw lastError ?: java.io.IOException("The connection kept dropping.")
    }

    /**
     * Before Android's installer sees the file: it must match the release's checksum, be Klipzu,
     * be newer, and be signed by the same key as this app (so a swapped file is refused here,
     * with a clear message, not only by Android later).
     */
    @Suppress("DEPRECATION")
    private fun verify(context: Context, apk: File, info: UpdateInfo) {
        val expected = info.sha256 ?: error("This release has no checksum, so Klipzu won't install it.")
        if (!UpdateCheck.sha256(apk).equals(expected, ignoreCase = true)) error("The download doesn't match the release's checksum. Try again.")
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: error("The downloaded file isn't a valid app. Try again.")
        if (archive.packageName != context.packageName) error("The release file is for a different app (${archive.packageName}).")
        val mine = pm.getPackageInfo(context.packageName, flags)
        val newCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        val myCode = if (Build.VERSION.SDK_INT >= 28) mine.longVersionCode else mine.versionCode.toLong()
        if (newCode <= myCode) error("Release ${info.version} isn't newer than this app.")
        var theirs = signerDigests(archive)
        if (theirs.isEmpty() && Build.VERSION.SDK_INT >= 28) {
            theirs = pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNATURES)?.let(::signerDigests).orEmpty()
        }
        var ours = signerDigests(mine)
        if (ours.isEmpty() && Build.VERSION.SDK_INT >= 28) {
            ours = runCatching { pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES) }.getOrNull()?.let(::signerDigests).orEmpty()
        }
        // Fail closed: if signer digests cannot be verified or do not match, refuse installation.
        if (theirs.isEmpty() || ours.isEmpty() || !UpdateCheck.sameSigner(ours, theirs)) {
            error("The update isn't signed by Klipzu's key, so it wasn't installed.")
        }
    }

    @Suppress("DEPRECATION")
    internal fun signerDigests(info: android.content.pm.PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.let { si -> if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory }
                ?: info.signatures
        } else info.signatures
        return sigs.orEmpty().map { UpdateCheck.sha256(it.toByteArray()) }.toSet()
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
            _state.value = State.Available(info)
        }
    }

    /** Transitions Installing back to Available so dismissing the system install prompt never soft-locks Settings. */
    internal fun markPendingUserAction() {
        val cur = _state.value
        if (cur is State.Installing) _state.value = State.Available(cur.info)
    }

    internal fun markInstalled() { _state.value = State.UpToDate }

    internal fun markFailed(message: String) { _state.value = State.Failed(message) }
}
