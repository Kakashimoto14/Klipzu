package com.klipzu.app.ui.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.klipzu.app.data.Settings
import com.klipzu.app.data.ShareAction
import com.klipzu.app.download.Downloads
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.EngineException
import com.klipzu.app.engine.Errors
import com.klipzu.app.ui.browser.BrowserBridge
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.Quality
import com.klipzu.app.ui.Format
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeState(
    val input: String = "",
    val loading: Boolean = false,
    val media: Media? = null,
    val error: String? = null,
    val mode: Media.Kind = Media.Kind.VIDEO,
    val quality: Quality? = null,
    val clipboardLink: String? = null,
    /** Shown under the loading card, e.g. while the engine updates itself for a site. */
    val loadingNote: String? = null,
    /** yt-dlp's own words for the last error, for the "Details" view. */
    val errorDetail: String? = null,
    /** True when browser mode could get around the last error. */
    val canTryBrowser: Boolean = false,
    /** Set when signing in to the link's site (Settings, Signed-in sites) could fix the last error. */
    val signInSite: String? = null,
    /** Set when the pasted text holds several links (offer to download them all). */
    val batch: List<String> = emptyList(),
    /** How to save a photo post: as is, as a video with its sound, or as a live photo. */
    val saveAs: String = Downloads.SaveAs.AS_IS,
    /** Links of a batch still being looked up. */
    val batchLeft: Int = 0,
)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** One-off messages for a snackbar. */
    val events: SharedFlow<String> = _events
    private var job: Job? = null

    private val _openBrowser = MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** Links to open in browser mode (the activity starts it). */
    val openBrowser: SharedFlow<String> = _openBrowser

    init {
        // A video found in browser mode shows up here like a normal lookup.
        viewModelScope.launch {
            BrowserBridge.found.collect { media ->
                BrowserBridge.consumed()
                job?.cancel()
                _state.update {
                    it.copy(
                        loading = false, loadingNote = null, error = null, errorDetail = null, canTryBrowser = false,
                        media = media, mode = media.kind, quality = media.qualities.firstOrNull(),
                    )
                }
            }
        }
    }

    fun openInBrowser() {
        val link = _state.value.media?.url ?: Format.findLink(_state.value.input) ?: return
        _openBrowser.tryEmit(link)
    }
    private var dismissedClip: String? = null

    fun setInput(text: String) = _state.update {
        val links = Format.findLinks(text)
        it.copy(input = text, error = null, batch = if (links.size > 1) links else emptyList())
    }

    fun setSaveAs(v: String) = _state.update { it.copy(saveAs = v) }

    /**
     * Several links pasted at once: look each one up and queue it (video in the chosen best
     * quality, photos for photo posts). Runs on while you use the rest of the app.
     */
    fun downloadAll() {
        val links = _state.value.batch.ifEmpty { return }
        _state.update { it.copy(batch = emptyList(), input = "", batchLeft = links.size) }
        _events.tryEmit("Getting ${links.size} downloads ready")
        viewModelScope.launch {
            val s = settings.current()
            var queued = 0
            var failed = 0
            links.forEach { link ->
                try {
                    val media = Engine.analyze(link, s.allowHdr, s.preferH264, s.secureDns)
                    val q = (if (s.maxHeight > 0) media.qualities.firstOrNull { it.short <= s.maxHeight } else null) ?: media.qualities.firstOrNull()
                    when {
                        media.photos.isNotEmpty() -> Downloads.enqueue(getApplication(), media, Media.Kind.PHOTOS, null)
                        media.hasVideo -> Downloads.enqueue(getApplication(), media, Media.Kind.VIDEO, q)
                        else -> Downloads.enqueue(getApplication(), media, Media.Kind.AUDIO, null)
                    }
                    queued++
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    failed++
                }
                _state.update { it.copy(batchLeft = (it.batchLeft - 1).coerceAtLeast(0)) }
            }
            _events.tryEmit(if (failed == 0) "Queued all $queued downloads" else "Queued $queued, $failed link(s) didn't work")
        }
    }

    fun offerClipboard(text: String?) {
        val link = Format.findLink(text) ?: return
        if (link == dismissedClip || link == _state.value.media?.url || link == _state.value.input) return
        viewModelScope.launch {
            val s = settings.current()
            if (s.clipboardSuggest) {
                _state.update { it.copy(clipboardLink = link) }
                // Look it up already, so tapping the suggestion shows the result at once.
                Engine.prefetch(link, s.allowHdr, s.preferH264, s.secureDns)
            }
        }
    }

    fun dismissClipboard() {
        dismissedClip = _state.value.clipboardLink
        _state.update { it.copy(clipboardLink = null) }
    }

    fun clear() {
        job?.cancel()
        _state.update { HomeState(clipboardLink = it.clipboardLink) }
    }

    /** A link shared from another app. May download right away, depending on settings. */
    fun onShared(text: String) {
        val link = Format.findLink(text) ?: text
        dismissedClip = link
        _state.update { it.copy(clipboardLink = null) }
        viewModelScope.launch {
            val action = settings.current().shareAction
            analyze(link) { media ->
                when (action) {
                    ShareAction.VIDEO -> if (media.photos.isNotEmpty()) download(Media.Kind.PHOTOS) else if (media.hasVideo) download(Media.Kind.VIDEO)
                    ShareAction.AUDIO -> if (media.hasAudio) download(Media.Kind.AUDIO)
                    ShareAction.ASK -> Unit
                }
            }
        }
    }

    fun analyze(raw: String = _state.value.input, then: ((Media) -> Unit)? = null) {
        val link = Format.findLink(raw)
        if (raw.isBlank()) { _state.update { it.copy(error = "Paste a link first.") }; return }
        if (link == null) { _state.update { it.copy(error = "That doesn't look like a link.") }; return }
        if (link == dismissedClip || link == _state.value.clipboardLink) dismissClipboard()
        // Trying again after an error, or looking up the same link again: really ask the site.
        if (_state.value.error != null || _state.value.media?.url == link) Engine.forget(link)
        job?.cancel()
        _state.update { it.copy(input = link, loading = true, error = null, media = null, loadingNote = null, errorDetail = null, canTryBrowser = false, signInSite = null) }
        job = viewModelScope.launch {
            try {
                val s = settings.current()
                val media = try {
                    Engine.analyze(link, s.allowHdr, s.preferH264, s.secureDns)
                } catch (e: EngineException) {
                    // The site may have changed: get the newest engine (at most hourly) and try once more.
                    if (!Errors.looksOutdated(e.raw) || System.currentTimeMillis() - s.lastEngineUpdate < 60 * 60 * 1000L) throw e
                    _state.update { it.copy(loadingNote = "Updating the download engine for this site…") }
                    val updated = runCatching { Engine.updateEngine(getApplication(), s.nightlyEngine) }.getOrDefault(false)
                    settings.update { it.copy(lastEngineUpdate = System.currentTimeMillis()) }
                    if (!updated) throw e
                    _state.update { it.copy(loadingNote = "Trying again with the new engine…") }
                    Engine.analyze(link, s.allowHdr, s.preferH264, s.secureDns)
                }
                val pref = if (s.maxHeight > 0) media.qualities.firstOrNull { it.short <= s.maxHeight } else null
                _state.update {
                    it.copy(
                        loading = false, media = media, loadingNote = null, saveAs = Downloads.SaveAs.AS_IS,
                        mode = media.kind,
                        quality = pref ?: media.qualities.firstOrNull(),
                    )
                }
                then?.invoke(media)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val raw = (t as? EngineException)?.raw
                val browserHelps = Errors.browserMayHelp(raw)
                _state.update {
                    it.copy(
                        loading = false, loadingNote = null, error = t.message ?: "Something went wrong.",
                        errorDetail = Errors.detail(raw), canTryBrowser = browserHelps || raw != null,
                        signInSite = Engine.siteKey(link)?.takeIf { Errors.signInMayHelp(raw) && !com.klipzu.app.data.SiteCookies.isSignedIn(link) },
                    )
                }
                // Sites that refuse apps but work in a browser: go straight to browser mode, like Snaptube.
                if (browserHelps && _state.value.signInSite == null) _openBrowser.tryEmit(link)
            }
        }
    }

    fun setMode(mode: Media.Kind) = _state.update { it.copy(mode = mode) }
    fun setQuality(q: Quality) = _state.update { it.copy(quality = q) }

    fun download(kind: Media.Kind = _state.value.mode, photoIndex: Int? = null, saveAs: String? = null) {
        val media = _state.value.media ?: return
        val how = saveAs ?: if (kind == Media.Kind.PHOTOS) _state.value.saveAs else Downloads.SaveAs.AS_IS
        Downloads.enqueue(getApplication(), media, kind, if (kind == Media.Kind.VIDEO) _state.value.quality else null, photoIndex, how)
        _events.tryEmit(
            when {
                how == Downloads.SaveAs.LIVE -> "Making a live photo"
                how == Downloads.SaveAs.VIDEO -> "Making a video of the photos"
                else -> null
            } ?: when (kind) {
                Media.Kind.VIDEO -> "Downloading video"
                Media.Kind.AUDIO -> "Downloading audio"
                Media.Kind.PHOTOS -> if (photoIndex != null) "Saving photo ${photoIndex + 1}" else "Saving ${media.photos.size} photos"
            }
        )
    }
}
