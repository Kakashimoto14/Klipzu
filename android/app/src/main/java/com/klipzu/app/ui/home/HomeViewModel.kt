package com.klipzu.app.ui.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.klipzu.app.R
import com.klipzu.app.data.DefaultKind
import com.klipzu.app.data.Diagnostics
import com.klipzu.app.data.Profile
import com.klipzu.app.data.Redact
import com.klipzu.app.data.Settings
import com.klipzu.app.data.ShareAction
import com.klipzu.app.data.SiteCookies
import com.klipzu.app.download.Downloads
import com.klipzu.app.download.Notifications
import com.klipzu.app.engine.Collections
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.EngineException
import com.klipzu.app.engine.ErrorKind
import com.klipzu.app.engine.Errors
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.MediaCollection
import com.klipzu.app.engine.Quality
import com.klipzu.app.engine.SearchVideo
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.Platforms
import com.klipzu.app.ui.browser.BrowserBridge
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A playlist or channel being picked from. */
data class CollectionPick(
    val collection: MediaCollection,
    val selected: Set<Int> = emptySet(),
    val loadingMore: Boolean = false,
    val audio: Boolean = false,
)

data class HomeState(
    val input: String = "",
    val loading: Boolean = false,
    val media: Media? = null,
    val error: String? = null,
    val errorKind: ErrorKind? = null,
    val mode: Media.Kind = Media.Kind.VIDEO,
    val quality: Quality? = null,
    val audioOption: com.klipzu.app.engine.AudioOption? = null,
    val profile: Profile = Profile.BEST,
    val clipboardLink: String? = null,
    /** Shown under the loading card, e.g. while the engine updates itself for a site. */
    val loadingNote: String? = null,
    /** yt-dlp's own words for the last error, for the "Details" view (redacted). */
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
    val pick: CollectionPick? = null,
    /** Links you went through to get here (a channel, then its Videos tab), for Back. */
    val trail: List<String> = emptyList(),
    /** Built-in Ad-Free Home Video Search state (YouTube-like live autocomplete + in-app WatchActivity). */
    val searchQuery: String = "",
    val searchLoading: Boolean = false,
    val searchLoadingMore: Boolean = false,
    val searchLimit: Int = 15,
    val searchResults: List<SearchVideo> = emptyList(),
    val searchError: String? = null,
    val recentSearches: List<String> = emptyList(),
    val searchSuggestions: List<String> = emptyList(),
    val searchBarExpanded: Boolean = false,
    val watchingVideoId: String? = null,
)

/** Errors only an account can fix. */
private val NEEDS_ACCOUNT = setOf(ErrorKind.PRIVATE, ErrorKind.AGE)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 4)
    /** One-off messages for a snackbar. */
    val events: SharedFlow<Event> = _events
    private var job: Job? = null
    private var searchJob: Job? = null
    private var suggestJob: Job? = null
    @Volatile private var latestSettings = com.klipzu.app.data.AppSettings()

    /** A snackbar message; [toDownloads] adds a "View" button. */
    data class Event(val message: String, val toDownloads: Boolean = false)

    private val _openBrowser = MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** Links to open in browser mode (the activity starts it). */
    val openBrowser: SharedFlow<String> = _openBrowser

    private fun str(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)
    private fun say(id: Int, vararg args: Any, toDownloads: Boolean = false) = _events.tryEmit(Event(str(id, *args), toDownloads))

    init {
        // A video found in browser mode shows up here like a normal lookup.
        viewModelScope.launch {
            BrowserBridge.found.collect { media ->
                BrowserBridge.consumed()
                job?.cancel()
                val s = settings.current()
                _state.update {
                    it.copy(
                        input = media.url,
                        loading = false, loadingNote = null, error = null, errorKind = null, errorDetail = null, canTryBrowser = false,
                        media = media, mode = media.kind,
                        quality = media.qualities.firstOrNull(),
                        audioOption = defaultAudioOption(media, s),
                    )
                }
            }
        }
        viewModelScope.launch {
            var initialized = false
            settings.flow.collect { s ->
                latestSettings = s
                if (!initialized) {
                    initialized = true
                    _state.update { it.copy(profile = s.defaultProfile) }
                }
            }
        }
    }

    private fun defaultAudioOption(media: Media, s: com.klipzu.app.data.AppSettings): com.klipzu.app.engine.AudioOption? =
        media.audioOptions.firstOrNull { it.format == s.audioFormat && (s.audioFormat == "original" || it.qualityArg == s.audioQuality) }
            ?: media.audioOptions.firstOrNull { it.format == s.audioFormat }
            ?: media.audioOptions.firstOrNull { it.isRecommended }
            ?: media.audioOptions.firstOrNull()

    fun openInBrowser() {
        val link = _state.value.media?.url ?: Format.findLink(_state.value.input) ?: return
        _openBrowser.tryEmit(link)
    }

    private var dismissedClip: String? = null
    private var lastSucceededClip: String? = null

    fun setInput(text: String) {
        val links = Format.findLinks(text)
        val trimmed = text.trim()
        val isQuery = trimmed.isNotEmpty() && Format.findLink(trimmed) == null
        _state.update {
            it.copy(
                input = text,
                error = null,
                errorKind = null,
                batch = if (links.size > 1) links else emptyList(),
                searchSuggestions = if (isQuery) it.searchSuggestions else emptyList(),
            )
        }
        suggestJob?.cancel()
        if (isQuery) {
            suggestJob = viewModelScope.launch {
                kotlinx.coroutines.delay(160)
                val suggestions = com.klipzu.app.engine.SearchSuggest.fetchSuggestions(trimmed, limit = 8)
                _state.update { cur ->
                    if (cur.input.trim() == trimmed) cur.copy(searchSuggestions = suggestions) else cur
                }
            }
        }
    }

    fun setSearchBarExpanded(expanded: Boolean) = _state.update {
        it.copy(searchBarExpanded = expanded)
    }

    fun removeRecentSearch(query: String) = _state.update {
        it.copy(recentSearches = it.recentSearches.filterNot { r -> r.equals(query, ignoreCase = true) })
    }

    fun setSaveAs(v: String) = _state.update { it.copy(saveAs = v) }
    fun setProfile(p: Profile) = _state.update { st ->
        val cap = com.klipzu.app.data.Profiles.resolve(p, latestSettings).maxHeight
        val q = when {
            cap == null -> st.quality
            cap == 0 -> st.media?.qualities?.firstOrNull()
            else -> st.media?.qualities?.firstOrNull { it.short <= cap } ?: st.media?.qualities?.lastOrNull() ?: st.quality
        }
        st.copy(profile = p, quality = q)
    }

    /**
     * Several links pasted at once: look each one up and queue it with the default profile
     * (photos for photo posts). Runs on while you use the rest of the app.
     */
    fun downloadAll() {
        val links = _state.value.batch.ifEmpty { return }
        _state.update { it.copy(batch = emptyList(), input = "", batchLeft = links.size) }
        say(R.string.batch_getting_ready, links.size)
        viewModelScope.launch {
            val s = settings.current()
            var queued = 0
            var failed = 0
            links.forEach { rawLink ->
                val link = Platforms.normalizeUrl(rawLink)
                try {
                    val media = Engine.analyze(link, s.allowHdr, s.preferH264, s.secureDns)
                    val kind = pickKind(media, s.defaultKind)
                    val q = (if (s.maxHeight > 0) media.qualities.firstOrNull { it.short <= s.maxHeight } else null) ?: media.qualities.firstOrNull()
                    if (media.isOnlyCollection) failed++ else {
                        Downloads.enqueue(getApplication(), media, kind, q, profile = s.defaultProfile, audioOption = defaultAudioOption(media, s))
                        queued++
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    failed++
                }
                _state.update { it.copy(batchLeft = (it.batchLeft - 1).coerceAtLeast(0)) }
            }
            if (failed == 0) say(R.string.batch_queued_all, queued, toDownloads = true)
            else say(R.string.batch_queued_some, queued, failed, toDownloads = true)
        }
    }

    private fun pickKind(media: Media, pref: DefaultKind): Media.Kind = when {
        media.photos.isNotEmpty() -> Media.Kind.PHOTOS
        pref == DefaultKind.AUDIO && media.hasAudio -> Media.Kind.AUDIO
        media.hasVideo -> Media.Kind.VIDEO
        else -> Media.Kind.AUDIO
    }

    /**
     * Klipzu came to the front with a link on the clipboard (only read while Klipzu is open and focused).
     * Automatically analyzes supported media URLs (without auto-downloading unless separately enabled).
     * Never permanently ignores a URL after a failed attempt so retry works naturally.
     */
    fun onClipboard(text: String?) {
        val rawLink = Format.findLink(text) ?: return
        val link = Platforms.normalizeUrl(rawLink)
        if (!Platforms.isSupportedAutoAnalyzeUrl(link)) return
        // Skip only if user explicitly dismissed this link, it is already loaded, or it's currently loading.
        if (link == dismissedClip || link == lastSucceededClip || link == _state.value.media?.url ||
            (link == _state.value.input && _state.value.loading)
        ) return
        // It just failed, and its error may still be showing: only "Get download" or Retry asks again.
        if (Engine.backoff.shouldWait(link)) {
            if (_state.value.error == null && _state.value.input.isBlank()) _state.update { it.copy(input = link) }
            return
        }
        viewModelScope.launch {
            val s = settings.current()
            if (!s.clipboardSuggest && !s.clipboardAutoAnalyze && !s.clipboardAutoDownload) return@launch
            when {
                s.clipboardAutoDownload -> {
                    analyze(link, auto = true) { media ->
                        lastSucceededClip = link
                        if (!media.isOnlyCollection) {
                            downloadWith(media, pickKind(media, s.defaultKind), s.defaultProfile)
                            Notifications.autoDownload(getApplication(), media.title)
                        }
                    }
                }
                s.clipboardAutoAnalyze -> {
                    analyze(link, auto = true) {
                        lastSucceededClip = link
                    }
                }
                s.clipboardSuggest -> {
                    dismissedClip = null
                    _state.update { it.copy(clipboardLink = link, input = link) }
                    if (!Platforms.isFacebookShareLink(link)) {
                        Engine.prefetch(link, s.allowHdr, s.preferH264, s.secureDns)
                    }
                }
            }
        }
    }

    fun dismissClipboard() {
        dismissedClip = _state.value.clipboardLink
        _state.update { it.copy(clipboardLink = null) }
    }

    fun clear() {
        job?.cancel()
        lastSucceededClip = null
        _state.update { HomeState(clipboardLink = it.clipboardLink, profile = it.profile) }
    }

    /** A link shared from another app. May download right away, depending on settings. */
    fun onShared(text: String) {
        val link = Format.findLink(text)?.let(Platforms::normalizeUrl) ?: text
        dismissedClip = link
        _state.update { it.copy(clipboardLink = null) }
        viewModelScope.launch {
            val s = settings.current()
            analyze(link) { media ->
                when (s.shareAction) {
                    ShareAction.VIDEO -> if (media.photos.isNotEmpty()) download(Media.Kind.PHOTOS) else if (media.hasVideo) download(Media.Kind.VIDEO)
                    ShareAction.AUDIO -> if (media.hasAudio) download(Media.Kind.AUDIO)
                    ShareAction.ASK -> Unit
                }
            }
        }
    }

    /** Back from a list inside a list (a channel's tab) to the list before it. */
    fun back(): Boolean {
        val trail = _state.value.trail
        if (trail.isEmpty()) return false
        _state.update { it.copy(trail = trail.dropLast(1)) }
        analyze(trail.last(), keepTrail = true)
        return true
    }

    /** [auto]: Klipzu started this by itself (a copied link), so it never opens another screen. */
    fun analyze(raw: String = _state.value.input, keepTrail: Boolean = false, auto: Boolean = false, then: ((Media) -> Unit)? = null) {
        val extracted = Format.findLink(raw)
        if (raw.isBlank()) { _state.update { it.copy(error = str(R.string.err_paste_first), errorKind = ErrorKind.INVALID_URL) }; return }
        if (extracted == null) { _state.update { it.copy(error = str(R.string.err_not_a_link), errorKind = ErrorKind.INVALID_URL) }; return }
        val link = Platforms.normalizeUrl(extracted)
        if (link == dismissedClip || link == _state.value.clipboardLink) dismissClipboard()
        // Paid streaming with copy protection: say so at once instead of trying.
        if (Platforms.isDrmService(link)) {
            _state.update { it.copy(input = link, loading = false, media = null, pick = null, error = str(R.string.err_drm_service), errorKind = ErrorKind.DRM, errorDetail = null, canTryBrowser = false, signInSite = null) }
            return
        }
        // Trying again after an error, or looking up the same link again: really ask the site.
        if (_state.value.error != null || _state.value.media?.url == link) Engine.forget(link)
        job?.cancel()
        _state.update {
            it.copy(
                input = link, loading = true, error = null, errorKind = null, media = null, pick = null, loadingNote = null,
                errorDetail = null, canTryBrowser = false, signInSite = null, trail = if (keepTrail) it.trail else emptyList(),
            )
        }
        job = viewModelScope.launch {
            try {
                val s = settings.current()
                var targetUrl = link

                // Facebook /share/r/, /share/v/, /share/p/, and fb.watch/ links are redirect tokens.
                // Resolve them on-device first (using local Facebook cookies if signed in) so public
                // links analyze seamlessly without kicking the user out; fall back to Browser Mode
                // only when Facebook requires browser JS or sign-in to resolve the canonical Reel/post.
                if (Platforms.isFacebookShareLink(targetUrl)) {
                    _state.update { it.copy(loadingNote = "Resolving Facebook share link…") }
                    val fbAuth = SiteCookies.cookieHeaderFor(targetUrl)
                    val resolution = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.klipzu.app.engine.FacebookUrl.resolveShareRedirect(targetUrl, fbAuth?.first, fbAuth?.second)
                    }
                    when (resolution) {
                        is com.klipzu.app.engine.FacebookUrl.RedirectResolution.Resolved -> {
                            targetUrl = resolution.canonicalUrl
                            _state.update { it.copy(input = targetUrl, loadingNote = null) }
                        }
                        is com.klipzu.app.engine.FacebookUrl.RedirectResolution.NeedsBrowser -> {
                            _state.update {
                                it.copy(
                                    input = targetUrl, loading = false, loadingNote = null, media = null, pick = null,
                                    error = "This Facebook share link needs Browser Mode to finish redirecting. Wait for the video to load, then tap Download.",
                                    errorKind = ErrorKind.AUTH, errorDetail = resolution.reason, canTryBrowser = true,
                                    signInSite = if (!SiteCookies.isSignedIn(targetUrl)) "facebook.com" else null,
                                )
                            }
                            Engine.backoff.failed(link, ErrorKind.AUTH)
                            if (!auto) _openBrowser.tryEmit(targetUrl)
                            return@launch
                        }
                    }
                }

                Engine.collectionLimit = s.maxCollection
                val media = try {
                    Engine.analyze(targetUrl, s.allowHdr, s.preferH264, s.secureDns)
                } catch (e: EngineException) {
                    // The site may have changed: get the newest engine (at most hourly) and try once more.
                    // yt-dlp's answers to YouTube's bot check change often, so that's worth an update too, but less often.
                    val updateEvery = when {
                        Errors.isBotCheck(e.raw) -> 12 * 60 * 60 * 1000L
                        Errors.looksOutdated(e.raw) -> 60 * 60 * 1000L
                        else -> throw e
                    }
                    if (System.currentTimeMillis() - s.lastEngineUpdate < updateEvery) throw e
                    _state.update { it.copy(loadingNote = str(R.string.loading_updating_engine)) }
                    val updated = runCatching { Engine.updateEngine(getApplication(), s.nightlyEngine) }.getOrDefault(false)
                    settings.update { it.copy(lastEngineUpdate = System.currentTimeMillis()) }
                    if (!updated) throw e
                    _state.update { it.copy(loadingNote = str(R.string.loading_trying_again)) }
                    Engine.analyze(targetUrl, s.allowHdr, s.preferH264, s.secureDns)
                }
                val pref = if (s.maxHeight > 0) media.qualities.firstOrNull { it.short <= s.maxHeight } else null
                _state.update {
                    it.copy(
                        input = targetUrl,
                        loading = false, media = media, loadingNote = null, saveAs = Downloads.SaveAs.AS_IS,
                        mode = pickKind(media, s.defaultKind),
                        quality = pref ?: media.qualities.firstOrNull(),
                        audioOption = defaultAudioOption(media, s),
                        pick = media.collection?.let { c -> CollectionPick(c, selected = Collections.selectable(c).map { e -> e.index }.toSet()) },
                    )
                }
                then?.invoke(media)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val raw = (t as? EngineException)?.raw
                val note = (t as? EngineException)?.note
                val kind = Errors.classify(raw)
                val browserHelps = Errors.browserMayHelp(raw)
                Engine.backoff.failed(link, kind)
                Diagnostics.log("lookup", "${Redact.link(link)} — ${Errors.detail(raw, note) ?: t.message}")
                _state.update {
                    it.copy(
                        loading = false, loadingNote = null, error = t.message ?: str(R.string.err_generic), errorKind = kind,
                        errorDetail = Errors.detail(raw, note)?.let(Redact::text), canTryBrowser = kind != ErrorKind.DRM && (browserHelps || raw != null),
                        signInSite = Engine.siteKey(link)?.takeIf { Errors.signInMayHelp(raw) && !SiteCookies.isSignedIn(link) },
                    )
                }
                // Sites that refuse apps but work in a browser: go straight to browser mode, like Snaptube.
                // That includes "log in" answers, because most of those posts are public and open there
                // without an account. Private and age-restricted ones don't.
                // Facebook has a native yt-dlp extractor and should stay in the normal download flow.
                // Keep Browser Mode available through the error card, but never launch it automatically.
                if (!auto && browserHelps && kind !in NEEDS_ACCOUNT && kind != ErrorKind.DRM && Engine.siteKey(link) != "facebook.com") {
                    _openBrowser.tryEmit(link)
                }
            }
        }
    }

    fun setMode(mode: Media.Kind) = _state.update { it.copy(mode = mode) }
    fun setQuality(q: Quality) = _state.update { it.copy(quality = q, profile = Profile.CUSTOM) }
    fun setAudioOption(opt: com.klipzu.app.engine.AudioOption) = _state.update { it.copy(audioOption = opt) }

    fun download(kind: Media.Kind = _state.value.mode, photoIndex: Int? = null, saveAs: String? = null) {
        val media = _state.value.media ?: return
        val how = saveAs ?: if (kind == Media.Kind.PHOTOS) _state.value.saveAs else Downloads.SaveAs.AS_IS
        downloadWith(media, kind, _state.value.profile, photoIndex, how)
    }

    private fun downloadWith(media: Media, kind: Media.Kind, profile: Profile, photoIndex: Int? = null, how: String = Downloads.SaveAs.AS_IS) {
        val quality = if (kind == Media.Kind.VIDEO) (_state.value.quality?.takeIf { _state.value.media == media } ?: media.qualities.firstOrNull()) else null
        val audioOpt = if (kind == Media.Kind.AUDIO) (_state.value.audioOption?.takeIf { _state.value.media == media } ?: media.audioOptions.firstOrNull()) else null
        val result = Downloads.enqueue(getApplication(), media, kind, quality, photoIndex, how, profile, audioOpt)
        if (result.duplicate) { say(R.string.already_in_queue, toDownloads = true); return }
        when {
            how == Downloads.SaveAs.LIVE -> say(R.string.toast_making_live, toDownloads = true)
            how == Downloads.SaveAs.VIDEO -> say(R.string.toast_making_video, toDownloads = true)
            kind == Media.Kind.VIDEO && profile == Profile.AUDIO_ONLY -> say(R.string.toast_downloading_audio, toDownloads = true)
            kind == Media.Kind.VIDEO -> say(R.string.toast_downloading_video, toDownloads = true)
            kind == Media.Kind.AUDIO -> say(R.string.toast_downloading_audio, toDownloads = true)
            photoIndex != null -> say(R.string.toast_saving_photo, photoIndex + 1, toDownloads = true)
            else -> say(R.string.toast_saving_photos, media.photos.size, toDownloads = true)
        }
    }

    // --- Playlists and channels ---

    fun toggle(index: Int) = _state.update { st ->
        val p = st.pick ?: return@update st
        st.copy(pick = p.copy(selected = if (index in p.selected) p.selected - index else p.selected + index))
    }

    fun selectAll(all: Boolean) = _state.update { st ->
        val p = st.pick ?: return@update st
        st.copy(pick = p.copy(selected = if (all) Collections.selectable(p.collection).map { it.index }.toSet() else emptySet()))
    }

    fun setCollectionAudio(audio: Boolean) = _state.update { st -> st.copy(pick = st.pick?.copy(audio = audio)) }

    /** Lists the next page of a long playlist or channel. */
    fun loadMore() {
        val p = _state.value.pick ?: return
        if (p.loadingMore || !p.collection.hasMore) return
        val link = _state.value.media?.url ?: return
        _state.update { it.copy(pick = p.copy(loadingMore = true)) }
        viewModelScope.launch {
            val s = settings.current()
            val page = runCatching { Engine.collectionPage(link, p.collection.entries.size + 1, s.maxCollection, s.secureDns) }.getOrNull()
            _state.update { st ->
                val cur = st.pick ?: return@update st
                if (page == null) st.copy(pick = cur.copy(loadingMore = false, collection = cur.collection.copy(hasMore = false)))
                else st.copy(pick = cur.copy(loadingMore = false, collection = Collections.merge(cur.collection, page)))
            }
        }
    }

    /** Opens a list inside the list (a channel's Videos tab), remembering where you came from. */
    fun openEntry(entry: MediaCollection.Entry) {
        val from = _state.value.media?.url
        _state.update { it.copy(trail = it.trail + listOfNotNull(from)) }
        analyze(entry.url, keepTrail = true)
    }

    /** Queues the ticked items. */
    fun downloadSelected() {
        val st = _state.value
        val p = st.pick ?: return
        val entries = Collections.selectable(p.collection).filter { it.index in p.selected }
        if (entries.isEmpty()) return
        val added = Downloads.enqueueCollection(getApplication(), p.collection, entries, p.audio, st.profile)
        if (added == 0) say(R.string.already_in_queue, toDownloads = true) else say(R.string.collection_queued, added, toDownloads = true)
    }

    // --- Ad-Free Home Video Search & Native In-App Watch ---

    fun searchVideos(rawQuery: String) {
        val q = rawQuery.trim()
        if (q.isEmpty()) return
        searchJob?.cancel()
        suggestJob?.cancel()
        _state.update { st ->
            val updatedRecent = (listOf(q) + st.recentSearches.filterNot { it.equals(q, true) }).take(8)
            st.copy(
                input = q,
                media = null,
                pick = null,
                error = null,
                searchQuery = q,
                searchLimit = 15,
                searchLoading = true,
                searchLoadingMore = false,
                searchError = null,
                searchBarExpanded = false,
                searchSuggestions = emptyList(),
                recentSearches = updatedRecent,
            )
        }
        searchJob = viewModelScope.launch {
            val s = settings.current()
            try {
                val results = Engine.searchVideos(q, limit = 15, secureDns = s.secureDns)
                _state.update {
                    it.copy(
                        searchLoading = false,
                        searchResults = results,
                        searchError = if (results.isEmpty()) "No videos found for \"$q\"." else null,
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update {
                    it.copy(
                        searchLoading = false,
                        searchError = t.message ?: "Search couldn't complete. Try again.",
                    )
                }
            }
        }
    }

    fun loadMoreSearch() {
        val cur = _state.value
        val q = cur.searchQuery.trim()
        if (q.isEmpty() || cur.searchLoading || cur.searchLoadingMore || cur.searchLimit >= 35) return
        val nextLimit = (cur.searchLimit + 15).coerceAtMost(35)
        _state.update { it.copy(searchLoadingMore = true, searchLimit = nextLimit) }
        searchJob = viewModelScope.launch {
            val s = settings.current()
            runCatching { Engine.searchVideos(q, limit = nextLimit, secureDns = s.secureDns) }
                .onSuccess { results ->
                    _state.update { it.copy(searchLoadingMore = false, searchResults = results.ifEmpty { it.searchResults }) }
                }
                .onFailure {
                    _state.update { it.copy(searchLoadingMore = false) }
                }
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        suggestJob?.cancel()
        _state.update {
            it.copy(
                searchQuery = "",
                searchLoading = false,
                searchLoadingMore = false,
                searchLimit = 15,
                searchResults = emptyList(),
                searchError = null,
                searchSuggestions = emptyList(),
                searchBarExpanded = false,
                watchingVideoId = null,
            )
        }
    }
}
