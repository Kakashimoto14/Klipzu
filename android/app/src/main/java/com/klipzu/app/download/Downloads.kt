package com.klipzu.app.download

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.StatFs
import android.util.Log
import androidx.core.content.ContextCompat
import com.klipzu.app.R
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Diagnostics
import com.klipzu.app.data.DownloadItem
import com.klipzu.app.data.History
import com.klipzu.app.data.MediaFile
import com.klipzu.app.data.Profile
import com.klipzu.app.data.Profiles
import com.klipzu.app.data.Queue
import com.klipzu.app.data.Redact
import com.klipzu.app.data.SavedFile
import com.klipzu.app.data.Settings
import com.klipzu.app.data.Status
import com.klipzu.app.engine.CancelledException
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.EngineException
import com.klipzu.app.engine.ErrorKind
import com.klipzu.app.engine.Errors
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.MediaCollection
import com.klipzu.app.engine.OwnSiteCookies.Companion.mediaHeaders
import com.klipzu.app.engine.OwnSiteCookies.Companion.ownSiteCookies
import com.klipzu.app.engine.Photo
import com.klipzu.app.engine.Quality
import com.klipzu.app.media.MotionPhoto
import com.klipzu.app.media.Slideshow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The download queue. Items live in [History] (saved to the database), so the queue survives
 * the app closing or being killed; running items resume from their partial files.
 * The work itself runs while [DownloadService] keeps the app in the foreground.
 */
object Downloads {
    private const val TAG = "KlipzuDownloads"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    /** Items being stopped by Pause (keep the partial file) rather than Cancel. */
    private val pausing = ConcurrentHashMap.newKeySet<String>()
    /** Earliest time an automatic retry may start. */
    private val retryAt = ConcurrentHashMap<String, Long>()
    private val http by lazy {
        com.klipzu.app.net.NetClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .ownSiteCookies()
            .build()
    }
    private lateinit var app: Context
    /** Items being stopped because Wi-Fi went away: they go back in the queue with their partial file. */
    private val holding = ConcurrentHashMap.newKeySet<String>()
    /** Null until your settings are read: nothing may start before "Wi-Fi only" is known. */
    @Volatile private var loadedSettings: AppSettings? = null
    private val settings: AppSettings get() = loadedSettings ?: AppSettings()

    /** True while the phone is on an unmetered network (Wi-Fi, Ethernet). */
    private val _unmetered = MutableStateFlow(true)
    val unmetered: StateFlow<Boolean> = _unmetered

    /** Runtime bandwidth cap in KB/s (0 = Unlimited). Honored by DirectDownloader. */
    private val _speedLimitKbps = MutableStateFlow(0)
    val speedLimitKbps: StateFlow<Int> = _speedLimitKbps
    fun setSpeedLimit(kbps: Int) { _speedLimitKbps.value = kbps.coerceAtLeast(0) }

    /** Moves a queued download ahead of all other waiting items in the queue. */
    fun promoteToTop(context: Context, id: String) {
        val earliest = History.items.value.filter { it.status == Status.QUEUED }.minOfOrNull { it.createdAt } ?: System.currentTimeMillis()
        History.update(id) { if (it.status == Status.QUEUED) it.copy(createdAt = earliest - 1000L, waiting = null) else it }
        retryAt.remove(id)
        pumpIfRunning()
        if (!serviceRunning) start(context)
    }

    object SaveAs { const val AS_IS = ""; const val VIDEO = "VIDEO"; const val LIVE = "LIVE" }

    /** Call once from the Application: watches settings and the network, cleans up leftovers. */
    fun init(context: Context) {
        app = context.applicationContext
        scope.launch { Settings(app).flow.collect { loadedSettings = it; onRulesChanged() } }
        scope.launch {
            runCatching {
                val cm = app.getSystemService(ConnectivityManager::class.java)
                _unmetered.value = !cm.isActiveNetworkMetered
                cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        _unmetered.value = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                        onRulesChanged()
                    }
                    override fun onLost(network: Network) { _unmetered.value = false; onRulesChanged() }
                })
            }
            History.awaitLoaded()
            cleanOrphans()
        }
    }

    /** Deletes partial downloads that no queued or paused item owns any more (never saved media). */
    private fun cleanOrphans() {
        File(app.cacheDir, "dl").listFiles()?.filter { it.name !in partialsToKeep() }?.forEach { it.deleteRecursively() }
    }

    /** Items whose unfinished files are still useful: unfinished ones, and recent ones the network stopped (Retry resumes them). */
    private fun partialsToKeep(): Set<String> {
        val recent = System.currentTimeMillis() - 24 * 3600_000L
        return History.items.value.filter {
            it.isPending || (it.status == Status.FAILED && it.errorKind == ErrorKind.NETWORK.name && it.updatedAt > recent)
        }.map { it.id }.toSet()
    }

    class Enqueued(val id: String, val duplicate: Boolean)

    fun enqueue(
        context: Context, media: Media, kind: Media.Kind, quality: Quality?,
        photoIndex: Int? = null, saveAs: String = SaveAs.AS_IS, profile: Profile = Profile.CUSTOM,
        audioOption: com.klipzu.app.engine.AudioOption? = null,
    ): Enqueued {
        val s = settings
        val plan = Profiles.resolve(profile, s)
        val realKind = plan.kind?.let { Media.Kind.valueOf(it) }?.takeIf { kind != Media.Kind.PHOTOS } ?: kind
        val photoItems = when {
            realKind != Media.Kind.PHOTOS -> emptyList()
            photoIndex != null -> listOfNotNull(media.photos.getOrNull(photoIndex))
            else -> media.photos
        }
        val photos = photoItems.map { it.url }
        val live = photoItems.count { it.isLive }
        // Profiles other than Custom choose the resolution themselves; the exact stream only when it fits.
        val exact = quality?.takeIf { plan.useExactFormat && (plan.maxHeight == null || plan.maxHeight == 0 || it.short <= plan.maxHeight) }
        val cap = plan.maxHeight?.takeIf { it > 0 }
        val ctx = context.applicationContext
        val item = DownloadItem(
            id = UUID.randomUUID().toString(), url = media.url, title = media.title, thumbnail = media.thumbnail, site = media.site,
            kind = realKind.name, maxHeight = exact?.height ?: cap ?: quality?.height, saveAs = saveAs,
            formatId = exact?.formatId, formatHasAudio = exact?.hasAudio ?: false,
            qualityLabel = when (realKind) {
                Media.Kind.VIDEO -> (exact?.label ?: cap?.let { "≤${it}p" } ?: quality?.label ?: ctx.getString(R.string.quality_best)) +
                    if (saveAs == SaveAs.LIVE) " · " + ctx.getString(R.string.live_photo) else ""
                Media.Kind.AUDIO -> audioOption?.label ?: ctx.getString(R.string.kind_audio)
                Media.Kind.PHOTOS -> when {
                    saveAs == SaveAs.VIDEO -> ctx.getString(R.string.slideshow_video)
                    saveAs == SaveAs.LIVE -> ctx.getString(R.string.live_photo)
                    photos.size == 1 -> ctx.getString(if (live > 0) R.string.live_photo_n else R.string.photo_n, (photoIndex ?: 0) + 1)
                    live > 0 -> ctx.getString(R.string.n_live_photos, photos.size)
                    else -> ctx.getString(R.string.n_photos, photos.size)
                }
            },
            isTikTok = media.isTikTok, photoUrls = photos, photoItems = photoItems, extras = media.extras,
            infoFile = media.infoFile, profile = profile.name,
            subsOverride = plan.subs, h264Override = plan.h264,
            audioFormatOverride = if (realKind == Media.Kind.AUDIO) audioOption?.format else null,
            audioQualityOverride = if (realKind == Media.Kind.AUDIO && audioOption != null) audioOption.qualityArg else plan.audioQuality,
            creator = media.uploader, mediaId = media.id, uploadDate = media.uploadDate, chapters = media.chapters,
            directVideoUrl = if (realKind == Media.Kind.VIDEO) (exact ?: quality)?.directVideoUrl else null,
            directAudioUrl = when (realKind) {
                Media.Kind.VIDEO -> (exact ?: quality)?.directAudioUrl
                Media.Kind.AUDIO -> audioOption?.directAudioUrl ?: media.audioOptions.firstOrNull()?.directAudioUrl
                else -> null
            },
            directHeaders = when (realKind) {
                Media.Kind.VIDEO -> (exact ?: quality)?.directHeaders.orEmpty()
                Media.Kind.AUDIO -> audioOption?.directHeaders.orEmpty().ifEmpty { media.audioOptions.firstOrNull()?.directHeaders.orEmpty() }
                else -> emptyMap()
            },
        )
        return add(context, item)
    }

    /** Queues the ticked items of a playlist or channel, each looked up when its turn comes. */
    fun enqueueCollection(
        context: Context, collection: MediaCollection, entries: List<MediaCollection.Entry>, audio: Boolean, profile: Profile,
    ): Int {
        val s = settings
        val plan = Profiles.resolve(profile, s)
        val kind = if (audio || plan.kind == "AUDIO") Media.Kind.AUDIO else Media.Kind.VIDEO
        val ctx = context.applicationContext
        var added = 0
        // Oldest first: the list's own order is kept in the queue.
        val base = System.currentTimeMillis()
        entries.forEachIndexed { i, e ->
            val item = DownloadItem(
                id = UUID.randomUUID().toString(), url = e.url, title = e.title, thumbnail = e.thumbnail,
                site = collection.title, kind = kind.name, maxHeight = plan.maxHeight?.takeIf { it > 0 },
                qualityLabel = if (kind == Media.Kind.AUDIO) ctx.getString(R.string.kind_audio) else profileLabel(ctx, profile),
                playlistIndex = e.playlistIndex, profile = profile.name, subsOverride = plan.subs, h264Override = plan.h264,
                audioQualityOverride = plan.audioQuality, creator = e.uploader ?: collection.uploader, mediaId = e.id,
                createdAt = base + i,
            )
            if (!add(context, item, startService = false).duplicate) added++
        }
        if (added > 0) start(context)
        return added
    }

    fun profileLabel(context: Context, p: Profile): String = context.getString(
        when (p) {
            Profile.BEST -> R.string.profile_best
            Profile.DATA_SAVER -> R.string.profile_data_saver
            Profile.AUDIO_ONLY -> R.string.profile_audio
            Profile.COMPATIBLE -> R.string.profile_compatible
            Profile.SUBTITLES -> R.string.profile_subtitles
            Profile.CUSTOM -> R.string.profile_custom
        }
    )

    private fun add(context: Context, item: DownloadItem, startService: Boolean = true): Enqueued {
        Queue.findDuplicate(History.items.value, item)?.let { return Enqueued(it.id, duplicate = true) }
        History.add(item)
        if (startService) start(context)
        return Enqueued(item.id, duplicate = false)
    }

    fun retry(context: Context, id: String) {
        retryAt.remove(id)
        History.get(id)?.let { Engine.forget(it.url) }
        History.update(id) {
            if (Queue.canMove(it.status, Status.QUEUED)) it.copy(
                status = Status.QUEUED, progress = 0f, downloadedBytes = 0, totalBytes = 0, speedBps = 0, etaSec = -1,
                error = null, errorKind = null, errorDetail = null, stage = "", stageCode = "",
                infoFile = null, attempts = 0, waiting = null, notice = null,
            ) else it
        }
        start(context)
    }

    /** Stops a download but keeps what it got so far; [resume] carries on from there. */
    fun pause(id: String) {
        val item = History.get(id) ?: return
        if (!Queue.canMove(item.status, Status.PAUSED)) return
        if (jobs.containsKey(id)) {
            pausing += id
            Engine.cancel(id)
            jobs[id]?.cancel()
        }
        History.update(id) { it.copy(status = Status.PAUSED, stage = "", stageCode = "", speedBps = 0, etaSec = -1, waiting = null) }
    }

    fun resume(context: Context, id: String) {
        History.update(id) { if (it.status == Status.PAUSED) it.copy(status = Status.QUEUED, waiting = null) else it }
        start(context)
    }

    fun pauseAll() = History.items.value.filter { it.isActive }.forEach { pause(it.id) }
    fun resumeAll(context: Context) {
        History.items.value.filter { it.status == Status.PAUSED }.forEach { item -> History.update(item.id) { it.copy(status = Status.QUEUED) } }
        start(context)
    }

    /** Stops a download and deletes its partial file. */
    fun cancel(id: String) {
        pausing -= id
        holding -= id
        retryAt.remove(id)
        Engine.cancel(id)
        jobs[id]?.cancel()
        History.update(id) { if (it.isPending) it.copy(status = Status.CANCELLED, stage = "", stageCode = "", speedBps = 0, waiting = null) else it }
        if (::app.isInitialized && !jobs.containsKey(id)) File(app.cacheDir, "dl/$id").deleteRecursively()
    }

    private fun start(context: Context) {
        try {
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        } catch (t: Throwable) {
            // Android doesn't let a background app start this; the queue resumes when Klipzu opens.
            Log.w(TAG, "couldn't start the download service now", t)
        }
    }

    /** Opening Klipzu: start anything still queued (after a reboot or a kill). */
    fun resumeIfNeeded(context: Context) {
        scope.launch {
            History.awaitLoaded()
            if (History.items.value.any { it.status == Status.QUEUED }) withContext(Dispatchers.Main) { start(context) }
        }
    }

    @Volatile private var serviceRunning = false
    fun onServiceState(running: Boolean) { serviceRunning = running }
    /** True when nothing is running and every active item is only waiting for Wi-Fi. */
    fun isWaitingOnlyOnWifi(): Boolean =
        jobs.isEmpty() && Queue.mustHold(settings.wifiOnly, _unmetered.value) &&
            History.items.value.any { it.isActive }

    /** The network or a setting changed: stop what may not run any more, start what may. */
    private fun onRulesChanged() {
        if (Queue.mustHold(settings.wifiOnly, _unmetered.value)) {
            History.items.value.filter { jobs.containsKey(it.id) && !it.isProcessing }.forEach { item ->
                holding += item.id
                Engine.cancel(item.id)
                jobs[item.id]?.cancel()
            }
        } else if (!serviceRunning && ::app.isInitialized && History.items.value.any { it.status == Status.QUEUED }) {
            scope.launch(Dispatchers.Main) { start(app) }
        }
        pumpIfRunning()
    }

    private fun pumpIfRunning() { if (serviceRunning) pump(app) }

    private const val MIN_FREE_BYTES = 200L shl 20

    private fun freeBytes(context: Context): Long = runCatching { StatFs(context.cacheDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)

    /** Why [item] can't start right now, or null if it can. */
    private fun waitingReason(context: Context, item: DownloadItem): String? {
        val now = System.currentTimeMillis()
        retryAt[item.id]?.let { at -> if (now < at) return context.getString(R.string.waiting_retry, ((at - now) / 1000).coerceAtLeast(1)) }
        if (Queue.mustHold(settings.wifiOnly, _unmetered.value)) return context.getString(R.string.waiting_wifi)
        return null
    }

    /** Called by the service: start queued items, up to the number allowed at once. */
    @Synchronized
    fun pump(context: Context) {
        if (loadedSettings == null) return // init() calls again as soon as they are
        val all = History.items.value
        // Say why waiting items wait (and clear the reason for the ones that may go).
        all.filter { it.status == Status.QUEUED }.forEach { item ->
            val why = waitingReason(context, item)
            if (why != item.waiting) History.update(item.id) { it.copy(waiting = why) }
        }
        val next = Queue.nextToStart(History.items.value, jobs.keys, settings.maxConcurrent) { waitingReason(context, it) == null }
        next.forEach { item ->
            History.update(item.id) { it.copy(status = Status.PREPARING, stage = context.getString(R.string.stage_preparing), stageCode = "", waiting = null) }
            holding -= item.id
            val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { run(context.applicationContext, item.id) }
            jobs[item.id] = job
            // Not a finally block: that wouldn't run for a job stopped before its first line.
            job.invokeOnCompletion {
                jobs.remove(item.id)
                History.update(item.id) { if (it.status == Status.PREPARING) it.copy(status = Status.QUEUED, stage = "") else it }
                scope.launch { pump(context) }
            }
            job.start()
        }
    }

    fun hasActive(): Boolean = jobs.isNotEmpty() || History.items.value.any { it.isActive }

    fun runningCount(): Int = jobs.size

    private fun options(s: AppSettings, item: DownloadItem) = Engine.Options(
        preferH264 = item.h264Override ?: s.preferH264,
        audioFormat = item.audioFormatOverride ?: s.audioFormat,
        audioQuality = item.audioQualityOverride ?: s.audioQuality,
        embedMetadata = s.embedMetadata,
        turbo = s.turbo,
        embedSubs = item.subsOverride ?: s.embedSubs,
        sponsorBlock = s.sponsorBlock,
        embedChapters = s.embedChapters,
        subLangs = s.subLangs,
    )

    private suspend fun run(context: Context, id: String) {
        val item = History.get(id)?.takeIf { it.status == Status.PREPARING } ?: return
        val s = Settings(context).current()
        // Kept between tries: yt-dlp and aria2c carry on from the partial file after a pause or restart.
        val work = File(context.cacheDir, "dl/$id").apply { mkdirs() }
        var keepWork = false
        try {
            if (freeBytes(context) < MIN_FREE_BYTES + item.totalBytes) {
                throw EngineException(context.getString(R.string.err_no_space), "no space left on device")
            }
            History.update(id) { it.copy(status = Status.RUNNING, stage = context.getString(R.string.stage_starting), stageCode = "DOWNLOADING") }
            val saveOpts = MediaSaver.Options.from(s)
            val saved: List<MediaSaver.Saved> = when (Media.Kind.valueOf(item.kind)) {
                Media.Kind.PHOTOS -> when (item.saveAs) {
                    SaveAs.VIDEO, SaveAs.LIVE -> makeFromPhotos(context, item, work, saveOpts)
                    else -> downloadPhotos(context, item, work, saveOpts)
                }
                else -> {
                    val onTick: (com.klipzu.app.engine.Tick) -> Unit = { tick ->
                        val (stageLabel, stageCode) = when (tick.stage) {
                            com.klipzu.app.engine.Progress.Stage.MERGING -> context.getString(R.string.stage_merging) to "MERGING"
                            com.klipzu.app.engine.Progress.Stage.CONVERTING -> context.getString(R.string.stage_converting) to "CONVERTING"
                            com.klipzu.app.engine.Progress.Stage.VERIFYING -> context.getString(R.string.stage_verifying) to "VERIFYING"
                            com.klipzu.app.engine.Progress.Stage.POST_PROCESSING -> context.getString(R.string.stage_finishing) to "POST_PROCESSING"
                            com.klipzu.app.engine.Progress.Stage.DOWNLOADING ->
                                if ((tick.percent ?: 0f) >= 100f) context.getString(R.string.stage_finishing) to "POST_PROCESSING"
                                else context.getString(R.string.stage_downloading) to "DOWNLOADING"
                        }
                        History.update(id) {
                            it.copy(
                                progress = tick.percent?.coerceIn(0f, 100f) ?: it.progress,
                                etaSec = tick.etaSec,
                                downloadedBytes = tick.downloaded.takeIf { b -> b > 0 } ?: it.downloadedBytes,
                                totalBytes = tick.total.takeIf { b -> b > 0 } ?: it.totalBytes,
                                speedBps = if (tick.stage == com.klipzu.app.engine.Progress.Stage.DOWNLOADING) tick.speedBps else 0L,
                                stage = stageLabel,
                                stageCode = stageCode,
                            )
                        }
                    }
                    val dlOpts = options(s, item)
                    val kindEnum = Media.Kind.valueOf(item.kind)
                    val files = if (item.directVideoUrl != null || item.directAudioUrl != null) {
                        try {
                            DirectDownloader.download(
                                context = context,
                                kind = kindEnum,
                                videoUrl = item.directVideoUrl,
                                audioUrl = item.directAudioUrl,
                                headers = item.directHeaders,
                                audioFormat = dlOpts.audioFormat,
                                audioQuality = dlOpts.audioQuality,
                                outDir = work,
                                onProgress = onTick,
                            )
                        } catch (e: EngineException) {
                            // If a signed Facebook direct stream expired, refresh via FacebookExtractor once.
                            if (com.klipzu.app.engine.FacebookUrl.normalize(item.url).isFacebook && Errors.isExpiredCdn(e.raw)) {
                                // Same file at a new address: DirectDownloader checks that and carries on from its partial file.
                                val fresh = com.klipzu.app.engine.FacebookExtractor.extract(
                                    url = item.url,
                                    cookieHeader = com.klipzu.app.data.SiteCookies.cookieHeaderFor(item.url)?.first,
                                )
                                val freshQ = fresh?.qualities?.firstOrNull { item.maxHeight == null || it.height <= item.maxHeight } ?: fresh?.qualities?.firstOrNull()
                                val freshA = fresh?.audioOptions?.firstOrNull()
                                if (freshQ?.directVideoUrl != null || freshA?.directAudioUrl != null) {
                                    DirectDownloader.download(
                                        context = context,
                                        kind = kindEnum,
                                        videoUrl = if (kindEnum == Media.Kind.VIDEO) freshQ?.directVideoUrl else null,
                                        audioUrl = if (kindEnum == Media.Kind.VIDEO) freshQ?.directAudioUrl else freshA?.directAudioUrl,
                                        headers = freshQ?.directHeaders ?: freshA?.directHeaders.orEmpty(),
                                        audioFormat = dlOpts.audioFormat,
                                        audioQuality = dlOpts.audioQuality,
                                        outDir = work,
                                        onProgress = onTick,
                                    )
                                } else {
                                    throw e
                                }
                            } else {
                                throw e
                            }
                        }
                    } else {
                        Engine.download(
                            url = item.url, kind = kindEnum, maxHeight = item.maxHeight,
                            formatId = item.formatId, formatHasAudio = item.formatHasAudio,
                            isTikTok = item.isTikTok,
                            options = dlOpts,
                            secureDns = s.secureDns,
                            extras = item.extras,
                            infoFile = item.infoFile,
                            outDir = work, processId = id,
                            playlistIndex = item.playlistIndex,
                            onProgress = onTick,
                        )
                    }
                    val name = { f: File, suffix: String -> fileName(s.filenameTemplate, item, f, suffix) }
                    if (item.saveAs == SaveAs.LIVE && Media.Kind.valueOf(item.kind) == Media.Kind.VIDEO) {
                        History.update(id) { it.copy(stage = context.getString(R.string.stage_live_photo), stageCode = "CONVERTING", progress = 100f, speedBps = 0) }
                        val clip = File(work, "live-clip.mp4")
                        val still = File(work, "live-still.jpg")
                        MotionPhoto.clipFromVideo(context, files.first(), LIVE_SECONDS, clip)
                        MotionPhoto.stillFromVideo(context, clip, still)
                        val live = File(work, "live.jpg")
                        MotionPhoto.write(still, clip, live)
                        listOf(MediaSaver.save(context, live, name(live, " live"), saveOpts))
                    } else {
                        History.update(id) { it.copy(stage = context.getString(R.string.stage_saving), stageCode = "SAVING", progress = 100f, speedBps = 0) }
                        files.map { MediaSaver.save(context, it, name(it, ""), saveOpts) }
                    }
                }
            }
            val outFiles = saved.map { it.file }
            if (!Queue.verifyOutputs(outFiles.map { it.size })) throw EngineException(context.getString(R.string.err_empty_output))
            val note = saved.mapNotNull { it.note }.distinct().joinToString(" ").ifBlank { null }
            History.update(id) {
                it.copy(
                    status = Status.DONE, files = outFiles, stage = "", stageCode = "", progress = 100f, error = null, errorKind = null,
                    speedBps = 0, etaSec = -1, notice = note, waiting = null,
                    totalBytes = outFiles.sumOf { f -> f.size }, downloadedBytes = outFiles.sumOf { f -> f.size },
                )
            }
            if (s.notifyFinished) History.get(id)?.let { Notifications.finished(context, it) }
        } catch (e: Throwable) {
            val stopped = e is CancellationException || e is CancelledException
            if (stopped && pausing.remove(id)) {
                keepWork = true
                History.update(id) { it.copy(status = Status.PAUSED, stage = "", stageCode = "", speedBps = 0, etaSec = -1) }
            } else if (stopped && holding.remove(id) && History.get(id)?.isActive == true) {
                keepWork = true
                History.update(id) { it.copy(status = Status.QUEUED, stage = "", stageCode = "", speedBps = 0, etaSec = -1) }
            } else if (stopped) {
                History.update(id) { if (it.status == Status.PAUSED) it else it.copy(status = Status.CANCELLED, stage = "", stageCode = "", speedBps = 0) }
                keepWork = History.get(id)?.status == Status.PAUSED
            } else {
                val raw = (e as? EngineException)?.raw ?: e.message
                val kind = Errors.classify(raw).let { k -> if (k == ErrorKind.UNKNOWN && e is java.io.IOException) ErrorKind.NETWORK else k }
                Diagnostics.log("download", "${item.site}: ${Redact.link(item.url)} — ${Errors.detail(raw) ?: e.javaClass.simpleName}")
                val attempts = History.get(id)?.attempts ?: 0
                if (Queue.shouldAutoRetry(kind, attempts)) {
                    keepWork = kind != ErrorKind.EXPIRED_URL
                    if (kind == ErrorKind.EXPIRED_URL) Engine.forget(item.url)
                    val wait = Queue.retryDelayMs(attempts)
                    retryAt[id] = System.currentTimeMillis() + wait
                    History.update(id) {
                        it.copy(
                            status = Status.QUEUED, attempts = attempts + 1, stage = "", stageCode = "", speedBps = 0, errorKind = kind.name,
                            infoFile = if (kind == ErrorKind.EXPIRED_URL) null else it.infoFile,
                            waiting = context.getString(R.string.waiting_retry, wait / 1000),
                        )
                    }
                    scope.launch { delay(wait + 200); retryAt.remove(id); pumpIfRunning() }
                } else {
                    keepWork = kind == ErrorKind.NETWORK
                    History.update(id) {
                        it.copy(
                            status = Status.FAILED, error = e.message ?: context.getString(R.string.err_download_failed),
                            errorKind = kind.name, errorDetail = Errors.detail(raw)?.let(Redact::text), stage = "", stageCode = "", speedBps = 0,
                        )
                    }
                    if (s.notifyFinished) History.get(id)?.let { Notifications.finished(context, it) }
                }
            }
            if (e is CancellationException && !stopped) throw e
        } finally {
            if (!keepWork) work.deleteRecursively()
        }
    }

    /** The saved file's name, from your template (Settings > Downloads > File names). */
    private fun fileName(template: String, item: DownloadItem, file: File, suffix: String): String =
        MediaFile.fromTemplate(
            template,
            mapOf(
                "title" to item.title, "creator" to item.creator, "platform" to item.site, "id" to item.mediaId,
                "date" to item.uploadDate, "quality" to item.qualityLabel,
            ),
            file.extension, suffix,
        )

    /** How long the moving part of a live photo made from a video is. */
    private const val LIVE_SECONDS = 3.0

    /** A live photo made from a photo post plays its photos in turn, up to this long. */
    private const val LIVE_MAX_SECONDS = 15.0

    /** A photo post made into one video (photos in turn, with the post's sound) or one live photo. */
    private suspend fun makeFromPhotos(context: Context, item: DownloadItem, work: File, opts: MediaSaver.Options): List<MediaSaver.Saved> = coroutineScope {
        val photos = item.photoItems.ifEmpty { item.photoUrls.map { Photo(it, null, null) } }
        val live = item.saveAs == SaveAs.LIVE
        if (live && photos.any { it.isLive }) return@coroutineScope realLivePhotos(context, item, photos, work, opts)
        History.update(item.id) { it.copy(stage = context.getString(R.string.stage_getting_photos), progress = 5f) }
        val s = settings
        val sound = async(Dispatchers.IO) {
            Engine.downloadSound(item.url, s.secureDns, item.extras, item.infoFile, File(work, "sound").apply { mkdirs() })
        }
        val files = photos.mapIndexed { i, p ->
            async(Dispatchers.IO) { fetch(p.url, p.headers, File(work, "photo-${i + 1}")) ?: error(context.getString(R.string.err_photo_refused, i + 1)) }
        }.awaitAll()
        val music = sound.await()
        History.update(item.id) { it.copy(stage = context.getString(if (live) R.string.stage_live_photo else R.string.stage_video), progress = 40f) }
        val first = photos.first()
        val video = File(work, "slideshow.mp4")
        withContext(Dispatchers.IO) {
            Slideshow.make(context, files, music, first.width, first.height, video, maxSeconds = if (live) LIVE_MAX_SECONDS else null)
        }
        History.update(item.id) { it.copy(stage = context.getString(R.string.stage_saving), progress = 95f) }
        if (live) {
            val out = File(work, "live.jpg")
            MotionPhoto.write(files.first(), video, out)
            listOf(MediaSaver.save(context, out, fileName(s.filenameTemplate, item, out, " live"), opts))
        } else {
            listOf(MediaSaver.save(context, video, fileName(s.filenameTemplate, item, video, ""), opts))
        }
    }

    /** The site gave each photo's own moving clip: save each as a live photo with its real motion. */
    private suspend fun realLivePhotos(
        context: Context, item: DownloadItem, photos: List<Photo>, work: File, opts: MediaSaver.Options,
    ): List<MediaSaver.Saved> = coroutineScope {
        History.update(item.id) { it.copy(stage = context.getString(R.string.stage_live_photos), progress = 5f) }
        val template = settings.filenameTemplate
        photos.mapIndexed { i, p ->
            async(Dispatchers.IO) {
                val suffix = if (photos.size > 1) " (${i + 1}) live" else " live"
                val still = fetch(p.url, p.headers, File(work, "photo-${i + 1}")) ?: error(context.getString(R.string.err_photo_refused, i + 1))
                val clip = p.motionUrl?.let { fetch(it, p.motionHeaders, File(work, "clip-${i + 1}"), video = true) }
                val out = if (clip != null) File(work, "live-${i + 1}.jpg").also { MotionPhoto.write(still, clip, it) } else still
                MediaSaver.save(context, out, fileName(template, item, out, suffix), opts)
            }
        }.awaitAll()
    }

    private val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    /** Saves every photo at once (and each live photo's clip next to it). */
    private suspend fun downloadPhotos(context: Context, item: DownloadItem, work: File, opts: MediaSaver.Options): List<MediaSaver.Saved> = coroutineScope {
        val photos = item.photoItems.ifEmpty { item.photoUrls.map { Photo(it, null, null) } }
        val total = photos.size + photos.count { it.isLive }
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val live = photos.any { it.isLive }
        val template = settings.filenameTemplate
        fun tick() {
            val n = done.incrementAndGet()
            History.update(item.id) { it.copy(stage = context.getString(R.string.stage_saved_n_of, n, total), progress = n * 100f / total) }
        }
        History.update(item.id) { it.copy(stage = context.getString(if (live) R.string.stage_live_photos else R.string.stage_photos), progress = 0f) }
        val saves = photos.mapIndexed { i, p ->
            async(Dispatchers.IO) {
                val suffix = if (photos.size > 1) " (${i + 1})" else ""
                val out = mutableListOf<MediaSaver.Saved>()
                val photo = fetch(p.url, p.headers, File(work, "photo-${i + 1}")) ?: error(context.getString(R.string.err_photo_refused, i + 1))
                out += MediaSaver.save(context, photo, fileName(template, item, photo, suffix), opts)
                tick()
                p.motionUrl?.let { m ->
                    // The moving part of a live photo, saved as a short video next to the photo.
                    runCatching { fetch(m, p.motionHeaders, File(work, "live-${i + 1}"), video = true) }.getOrNull()?.let { clip ->
                        out += MediaSaver.save(context, clip, fileName(template, item, clip, "$suffix live"), opts)
                    }
                    tick()
                }
                out
            }
        }
        saves.awaitAll().flatten()
    }

    /** Downloads [url] to [base] plus the right extension. Null if the site said no or returned non-media. */
    private fun fetch(url: String, headers: Map<String, String>, base: File, video: Boolean = false): File? {
        val req = Request.Builder().url(url).apply {
            header("User-Agent", UA)
            header("Referer", "https://www.tiktok.com/")
            mediaHeaders(url, headers)
        }.build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val type = resp.header("Content-Type").orEmpty().lowercase()
            if (type.startsWith("text/html") || type.startsWith("application/json") || type.startsWith("application/xml")) {
                return null
            }
            val ext = when {
                video || type.startsWith("video") -> if ("quicktime" in type) "mov" else "mp4"
                "png" in type -> "png"; "webp" in type -> "webp"; "heic" in type -> "heic"; else -> "jpg"
            }
            val f = File(base.parentFile, "${base.name}.$ext")
            val body = resp.body ?: return null
            f.outputStream().use { o -> body.byteStream().copyTo(o, 256 * 1024) }
            val verifyKind = if (video) Media.Kind.VIDEO else Media.Kind.PHOTOS
            if (!com.klipzu.app.media.MediaVerifier.verifyFile(f, verifyKind).isValid) {
                f.delete()
                return null
            }
            return f
        }
    }

    /** Partial downloads and other temporary files Klipzu made (never your saved media). */
    fun tempBytes(context: Context): Long {
        val keep = partialsToKeep()
        return listOfNotNull(
            File(context.cacheDir, "dl").listFiles()?.filter { it.name !in keep }, File(context.cacheDir, "lookups").listFiles()?.toList(),
            File(context.cacheDir, "trim").listFiles()?.toList(), File(context.cacheDir, "update").listFiles()?.toList(),
        ).flatten().sumOf { it.walkBottomUp().filter { f -> f.isFile }.sumOf { f -> f.length() } }
    }

    /** Deletes temporary files that nothing is using. Saved media and paused downloads are kept. */
    fun clearTemp(context: Context) {
        cleanOrphans()
        File(context.cacheDir, "lookups").listFiles()?.forEach { it.delete() }
        File(context.cacheDir, "trim").deleteRecursively()
        File(context.cacheDir, "cookies").deleteRecursively()
        Engine.forgetAll()
    }

    @Suppress("unused")
    private fun SavedFile.isMissing(context: Context) = !MediaSaver.exists(context, this)
}
