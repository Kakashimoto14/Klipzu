package com.klipzu.app.download

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.klipzu.app.data.DownloadItem
import com.klipzu.app.data.History
import com.klipzu.app.data.MediaFile
import com.klipzu.app.data.Settings
import com.klipzu.app.data.Status
import com.klipzu.app.engine.CancelledException
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.Media
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import com.klipzu.app.media.MotionPhoto
import com.klipzu.app.media.Slideshow
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** The download queue. Runs inside [DownloadService] so it survives leaving the app. */
object Downloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(3)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    object SaveAs { const val AS_IS = ""; const val VIDEO = "VIDEO"; const val LIVE = "LIVE" }

    fun enqueue(
        context: Context, media: Media, kind: Media.Kind, quality: com.klipzu.app.engine.Quality?,
        photoIndex: Int? = null, saveAs: String = SaveAs.AS_IS,
    ): String {
        val id = UUID.randomUUID().toString()
        val photoItems = when {
            kind != Media.Kind.PHOTOS -> emptyList()
            photoIndex != null -> listOfNotNull(media.photos.getOrNull(photoIndex))
            else -> media.photos
        }
        val photos = photoItems.map { it.url }
        val live = photoItems.count { it.isLive }
        History.add(DownloadItem(
            id = id, url = media.url, title = media.title, thumbnail = media.thumbnail, site = media.site,
            kind = kind.name, maxHeight = quality?.height, saveAs = saveAs,
            formatId = quality?.formatId, formatHasAudio = quality?.hasAudio ?: false, qualityLabel = when (kind) {
                Media.Kind.VIDEO -> (quality?.label ?: "Best") + if (saveAs == SaveAs.LIVE) " · Live photo" else ""
                Media.Kind.AUDIO -> "Audio"
                Media.Kind.PHOTOS -> when {
                    saveAs == SaveAs.VIDEO -> "Slideshow video"
                    saveAs == SaveAs.LIVE -> "Live photo"
                    photos.size == 1 -> (if (live > 0) "Live photo " else "Photo ") + "${(photoIndex ?: 0) + 1}"
                    live > 0 -> "${photos.size} live photos"
                    else -> "${photos.size} photos"
                }
            },
            isTikTok = media.isTikTok, photoUrls = photos, photoItems = photoItems, extras = media.extras,
            infoFile = media.infoFile,
        ))
        start(context)
        return id
    }

    fun retry(context: Context, id: String) {
        History.update(id) { it.copy(status = Status.QUEUED, progress = 0f, error = null, stage = "") }
        start(context)
    }

    fun cancel(id: String) {
        Engine.cancel(id)
        jobs[id]?.cancel()
        History.update(id) { if (it.isActive) it.copy(status = Status.CANCELLED, stage = "Cancelled") else it }
    }

    private fun start(context: Context) {
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
    }

    /** Called by the service: start every queued item that isn't running yet. */
    fun pump(context: Context) {
        History.items.value.filter { it.status == Status.QUEUED && !jobs.containsKey(it.id) }.forEach { item ->
            jobs[item.id] = scope.launch {
                try {
                    slots.withPermit { run(context.applicationContext, item.id) }
                } finally {
                    jobs.remove(item.id)
                }
            }
        }
    }

    fun hasActive(): Boolean = jobs.isNotEmpty() || History.items.value.any { it.isActive }

    private suspend fun run(context: Context, id: String) {
        val item = History.get(id)?.takeIf { it.status == Status.QUEUED } ?: return
        History.update(id) { it.copy(status = Status.RUNNING, stage = "Starting", progress = 0f) }
        val work = File(context.cacheDir, "dl/$id").apply { deleteRecursively(); mkdirs() }
        try {
            val saved = when (Media.Kind.valueOf(item.kind)) {
                Media.Kind.PHOTOS -> when (item.saveAs) {
                    SaveAs.VIDEO, SaveAs.LIVE -> makeFromPhotos(context, item, work)
                    else -> downloadPhotos(context, item, work)
                }
                else -> {
                    val s = Settings(context).current()
                    val files = Engine.download(
                        url = item.url, kind = Media.Kind.valueOf(item.kind), maxHeight = item.maxHeight,
                        formatId = item.formatId, formatHasAudio = item.formatHasAudio,
                        isTikTok = item.isTikTok,
                        options = Engine.Options(s.preferH264, s.audioFormat, s.audioQuality, s.embedMetadata, s.turbo, s.embedSubs, s.sponsorBlock, s.embedChapters),
                        secureDns = s.secureDns,
                        extras = item.extras,
                        infoFile = item.infoFile,
                        outDir = work, processId = id,
                    ) { progress, eta ->
                        History.update(id) {
                            it.copy(
                                progress = progress.coerceIn(0f, 100f), etaSec = eta,
                                stage = if (progress >= 100f) "Finishing up" else "Downloading",
                            )
                        }
                    }
                    if (item.saveAs == SaveAs.LIVE && Media.Kind.valueOf(item.kind) == Media.Kind.VIDEO) {
                        History.update(id) { it.copy(stage = "Making the live photo", progress = 100f) }
                        val clip = File(work, "live-clip.mp4")
                        val still = File(work, "live-still.jpg")
                        MotionPhoto.clipFromVideo(context, files.first(), LIVE_SECONDS, clip)
                        MotionPhoto.stillFromVideo(context, clip, still)
                        val live = File(work, "live.jpg")
                        MotionPhoto.write(still, clip, live)
                        listOf(MediaSaver.save(context, live, MediaFile.niceName(item.title, live, suffix = " live")))
                    } else {
                        History.update(id) { it.copy(stage = "Saving", progress = 100f) }
                        files.map { MediaSaver.save(context, it, MediaFile.niceName(item.title, it)) }
                    }
                }
            }
            History.update(id) { it.copy(status = Status.DONE, files = saved, stage = "Saved", progress = 100f, error = null) }
            History.get(id)?.let { Notifications.finished(context, it) }
        } catch (e: CancellationException) {
            History.update(id) { it.copy(status = Status.CANCELLED, stage = "Cancelled") }
        } catch (e: CancelledException) {
            History.update(id) { it.copy(status = Status.CANCELLED, stage = "Cancelled") }
        } catch (t: Throwable) {
            History.update(id) { it.copy(status = Status.FAILED, error = t.message ?: "Download failed.", stage = "Failed") }
            History.get(id)?.let { Notifications.finished(context, it) }
        } finally {
            work.deleteRecursively()
        }
    }

    /** How long the moving part of a live photo made from a video is. */
    private const val LIVE_SECONDS = 3.0

    /** A live photo made from a photo post plays its photos in turn, up to this long. */
    private const val LIVE_MAX_SECONDS = 15.0

    /** A photo post made into one video (photos in turn, with the post's sound) or one live photo. */
    private suspend fun makeFromPhotos(context: Context, item: DownloadItem, work: File): List<com.klipzu.app.data.SavedFile> = coroutineScope {
        val photos = item.photoItems.ifEmpty { item.photoUrls.map { com.klipzu.app.engine.Photo(it, null, null) } }
        val live = item.saveAs == SaveAs.LIVE
        if (live && photos.any { it.isLive }) return@coroutineScope realLivePhotos(context, item, photos, work)
        History.update(item.id) { it.copy(stage = "Getting the photos", progress = 5f) }
        val s = Settings(context).current()
        val sound = async(Dispatchers.IO) {
            Engine.downloadSound(item.url, s.secureDns, item.extras, item.infoFile, File(work, "sound").apply { mkdirs() })
        }
        val files = photos.mapIndexed { i, p ->
            async(Dispatchers.IO) { fetch(p.url, p.headers, File(work, "photo-${i + 1}")) ?: error("The site refused photo ${i + 1}.") }
        }.awaitAll()
        val music = sound.await()
        History.update(item.id) { it.copy(stage = if (live) "Making the live photo" else "Making the video", progress = 40f) }
        val first = photos.first()
        val video = File(work, "slideshow.mp4")
        withContext(Dispatchers.IO) {
            Slideshow.make(context, files, music, first.width, first.height, video, maxSeconds = if (live) LIVE_MAX_SECONDS else null)
        }
        History.update(item.id) { it.copy(stage = "Saving", progress = 95f) }
        if (live) {
            val out = File(work, "live.jpg")
            MotionPhoto.write(files.first(), video, out)
            listOf(MediaSaver.save(context, out, MediaFile.niceName(item.title, out, suffix = " live")))
        } else {
            listOf(MediaSaver.save(context, video, MediaFile.niceName(item.title, video)))
        }
    }

    /** The site gave each photo's own moving clip: save each as a live photo with its real motion. */
    private suspend fun realLivePhotos(
        context: Context, item: DownloadItem, photos: List<com.klipzu.app.engine.Photo>, work: File,
    ): List<com.klipzu.app.data.SavedFile> = coroutineScope {
        History.update(item.id) { it.copy(stage = "Saving live photos", progress = 5f) }
        photos.mapIndexed { i, p ->
            async(Dispatchers.IO) {
                val suffix = if (photos.size > 1) " (${i + 1}) live" else " live"
                val still = fetch(p.url, p.headers, File(work, "photo-${i + 1}")) ?: error("The site refused photo ${i + 1}.")
                val clip = p.motionUrl?.let { fetch(it, p.motionHeaders, File(work, "clip-${i + 1}"), video = true) }
                val out = if (clip != null) File(work, "live-${i + 1}.jpg").also { MotionPhoto.write(still, clip, it) } else still
                MediaSaver.save(context, out, MediaFile.niceName(item.title, out, suffix = suffix))
            }
        }.awaitAll()
    }

    private val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    /** Saves every photo at once (and each live photo's clip next to it). */
    private suspend fun downloadPhotos(context: Context, item: DownloadItem, work: File): List<com.klipzu.app.data.SavedFile> = coroutineScope {
        val photos = item.photoItems.ifEmpty { item.photoUrls.map { com.klipzu.app.engine.Photo(it, null, null) } }
        val total = photos.size + photos.count { it.isLive }
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val live = photos.any { it.isLive }
        fun tick() {
            val n = done.incrementAndGet()
            History.update(item.id) { it.copy(stage = "Saved $n of $total", progress = n * 100f / total) }
        }
        History.update(item.id) { it.copy(stage = if (live) "Saving live photos" else "Saving photos", progress = 0f) }
        val saves = photos.mapIndexed { i, p ->
            async(Dispatchers.IO) {
                val suffix = if (photos.size > 1) " (${i + 1})" else ""
                val out = mutableListOf<com.klipzu.app.data.SavedFile>()
                val photo = fetch(p.url, p.headers, File(work, "photo-${i + 1}")) ?: error("The site refused photo ${i + 1}.")
                out += MediaSaver.save(context, photo, MediaFile.niceName(item.title, photo, suffix = suffix))
                tick()
                p.motionUrl?.let { m ->
                    // The moving part of a live photo, saved as a short video next to the photo.
                    runCatching { fetch(m, p.motionHeaders, File(work, "live-${i + 1}"), video = true) }.getOrNull()?.let { clip ->
                        out += MediaSaver.save(context, clip, MediaFile.niceName(item.title, clip, suffix = "$suffix live"))
                    }
                    tick()
                }
                out
            }
        }
        saves.awaitAll().flatten()
    }

    /** Downloads [url] to [base] plus the right extension. Null if the site said no. */
    private fun fetch(url: String, headers: Map<String, String>, base: File, video: Boolean = false): File? {
        val req = Request.Builder().url(url).apply {
            header("User-Agent", headers["User-Agent"] ?: UA)
            header("Referer", headers["Referer"] ?: "https://www.tiktok.com/")
            headers["Cookie"]?.let { header("Cookie", it) }
        }.build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val type = resp.header("Content-Type").orEmpty()
            val ext = when {
                video || type.startsWith("video") -> if ("quicktime" in type) "mov" else "mp4"
                "png" in type -> "png"; "webp" in type -> "webp"; "heic" in type -> "heic"; else -> "jpg"
            }
            val f = File(base.parentFile, "${base.name}.$ext")
            f.outputStream().use { o -> resp.body!!.byteStream().copyTo(o, 256 * 1024) }
            return f
        }
    }
}
