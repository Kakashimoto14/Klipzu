package com.klipzu.app.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class ShareAction { ASK, VIDEO, AUDIO }
enum class Accent { LIME, MINT }

/** What to do when a file with the same name is already in the folder. */
enum class DuplicateMode { KEEP_BOTH, SKIP, REPLACE }

/** Which kind of media a link opens on: the post's own kind, or always video / audio. */
enum class DefaultKind { AUTO, VIDEO, AUDIO }

@Immutable
data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val accent: Accent = Accent.LIME,
    /** 0 = best available. Used by the Custom profile and as the cap for Best. */
    val maxHeight: Int = 0,
    val preferH264: Boolean = true,
    val audioFormat: String = "mp3",
    val audioQuality: String = "0",
    val embedMetadata: Boolean = true,
    /** HDR only when the phone can decode it. Off by default: many gallery apps show HDR wrong. */
    val allowHdr: Boolean = false,
    /** Look names up over HTTPS when the normal lookup fails or is blocked. */
    val secureDns: Boolean = true,
    val turbo: Boolean = true,
    /** Put the video's subtitles inside the file (you turn them on in the player). */
    val embedSubs: Boolean = false,
    /** Subtitle languages to fetch (yt-dlp --sub-langs). */
    val subLangs: String = "en.*,fil,tl",
    /** YouTube: cut out sponsor, self-promo and "subscribe" segments (SponsorBlock). */
    val sponsorBlock: Boolean = false,
    /** Keep the video's chapters so players can jump between them. */
    val embedChapters: Boolean = true,
    val shareAction: ShareAction = ShareAction.ASK,
    val clipboardSuggest: Boolean = true,
    /** Look a copied link up as soon as Klipzu opens (shows the result, doesn't download). */
    val clipboardAutoAnalyze: Boolean = true,
    /** Download a copied link right away with the default profile. Off unless you turn it on. */
    val clipboardAutoDownload: Boolean = false,
    val autoUpdateApp: Boolean = true,
    val autoUpdateEngine: Boolean = true,
    val nightlyEngine: Boolean = false,
    val lastEngineUpdate: Long = 0,
    val onboarded: Boolean = false,
    // Queue
    val maxConcurrent: Int = 3,
    val wifiOnly: Boolean = false,
    val notifyFinished: Boolean = true,
    // Quality profiles and files
    val defaultProfile: Profile = Profile.BEST,
    val defaultKind: DefaultKind = DefaultKind.AUTO,
    val filenameTemplate: String = MediaFile.DEFAULT_TEMPLATE,
    val duplicateMode: DuplicateMode = DuplicateMode.KEEP_BOTH,
    /** Folders you picked (Storage Access Framework tree links). Null = Movies/Music/Pictures/Klipzu. */
    val folderVideo: String? = null,
    val folderMusic: String? = null,
    val folderPhoto: String? = null,
    /** Playlists and channels: ask before queuing more than this many. */
    val maxCollection: Int = 200,
    // Player & DJ Cache
    val resumePlayback: Boolean = true,
    val playbackSpeed: Float = 1f,
    /** Local DJ streaming LRU cache cap in MB (250 / 500 / 1024). */
    val djCacheLimitMb: Int = 500,
    // Browser & Ad blocking (Klipzu Shields)
    val browserAdBlock: Boolean = true,
    val browserShieldsAggressive: Boolean = true,
    val browserBlockPopups: Boolean = true,
    val browserCosmeticFilter: Boolean = true,
    val browserStripTrackers: Boolean = true,
    val browserShieldsAllowlist: Set<String> = emptySet(),
    val lastClipboardLink: String = "",
)

class Settings(private val context: Context) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic")
        val accent = stringPreferencesKey("accent")
        val maxHeight = intPreferencesKey("max_height")
        val h264 = booleanPreferencesKey("h264")
        val audioFormat = stringPreferencesKey("audio_format")
        val audioQuality = stringPreferencesKey("audio_quality")
        val embed = booleanPreferencesKey("embed")
        val hdr = booleanPreferencesKey("hdr")
        val secureDns = booleanPreferencesKey("secure_dns")
        // v1.0.5 turned turbo on for everyone (a new key, so the old stored "off" doesn't stick).
        val turbo = booleanPreferencesKey("turbo_v2")
        val subs = booleanPreferencesKey("embed_subs")
        val subLangs = stringPreferencesKey("sub_langs")
        val sponsor = booleanPreferencesKey("sponsorblock")
        val chapters = booleanPreferencesKey("embed_chapters")
        val share = stringPreferencesKey("share_action")
        val clip = booleanPreferencesKey("clipboard")
        val clipAnalyze = booleanPreferencesKey("clipboard_auto_analyze")
        val clipDownload = booleanPreferencesKey("clipboard_auto_download")
        val autoApp = booleanPreferencesKey("auto_app")
        val autoEngine = booleanPreferencesKey("auto_engine")
        val nightly = booleanPreferencesKey("nightly")
        val lastEngine = longPreferencesKey("last_engine")
        val onboarded = booleanPreferencesKey("onboarded")
        val maxConcurrent = intPreferencesKey("max_concurrent")
        val wifiOnly = booleanPreferencesKey("wifi_only")
        val notifyFinished = booleanPreferencesKey("notify_finished")
        val profile = stringPreferencesKey("default_profile")
        val defaultKind = stringPreferencesKey("default_kind")
        val template = stringPreferencesKey("filename_template")
        val duplicate = stringPreferencesKey("duplicate_mode")
        val folderVideo = stringPreferencesKey("folder_video")
        val folderMusic = stringPreferencesKey("folder_music")
        val folderPhoto = stringPreferencesKey("folder_photo")
        val maxCollection = intPreferencesKey("max_collection")
        val resume = booleanPreferencesKey("resume_playback")
        val speed = floatPreferencesKey("playback_speed")
        val djCacheLimitMb = intPreferencesKey("dj_cache_limit_mb")
        val browserAdBlock = booleanPreferencesKey("browser_ad_block")
        val browserShieldsAggressive = booleanPreferencesKey("browser_shields_aggressive")
        val browserBlockPopups = booleanPreferencesKey("browser_block_popups")
        val browserCosmeticFilter = booleanPreferencesKey("browser_cosmetic_filter")
        val browserStripTrackers = booleanPreferencesKey("browser_strip_trackers")
        val browserShieldsAllowlist = stringSetPreferencesKey("browser_shields_allowlist")
        val lastClip = stringPreferencesKey("last_clipboard_link")
        val studioSpots = stringPreferencesKey("studio_spots")
    }

    val flow: Flow<AppSettings> = context.store.data.map { p -> p.toSettings() }

    suspend fun current(): AppSettings = flow.first()

    /** Watermark Studio's remembered areas, as [com.klipzu.app.studio.StudioSpots] writes them. */
    val studioSpots: Flow<String?> = context.store.data.map { it[K.studioSpots] }

    suspend fun updateStudioSpots(block: (String?) -> String) {
        context.store.edit { it[K.studioSpots] = block(it[K.studioSpots]) }
    }

    private inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
        this?.let { v -> enumValues<T>().firstOrNull { it.name == v } } ?: default

    private fun Preferences.toSettings() = AppSettings(
        theme = this[K.theme].toEnum(ThemeMode.SYSTEM),
        dynamicColor = this[K.dynamic] ?: false,
        accent = this[K.accent].toEnum(Accent.LIME),
        maxHeight = this[K.maxHeight] ?: 0,
        preferH264 = this[K.h264] ?: true,
        audioFormat = this[K.audioFormat] ?: "mp3",
        audioQuality = this[K.audioQuality] ?: "0",
        embedMetadata = this[K.embed] ?: true,
        allowHdr = this[K.hdr] ?: false,
        secureDns = this[K.secureDns] ?: true,
        turbo = this[K.turbo] ?: true,
        embedSubs = this[K.subs] ?: false,
        subLangs = this[K.subLangs] ?: "en.*,fil,tl",
        sponsorBlock = this[K.sponsor] ?: false,
        embedChapters = this[K.chapters] ?: true,
        shareAction = this[K.share].toEnum(ShareAction.ASK),
        clipboardSuggest = this[K.clip] ?: true,
        clipboardAutoAnalyze = this[K.clipAnalyze] ?: true,
        clipboardAutoDownload = this[K.clipDownload] ?: false,
        autoUpdateApp = this[K.autoApp] ?: true,
        autoUpdateEngine = this[K.autoEngine] ?: true,
        nightlyEngine = this[K.nightly] ?: false,
        lastEngineUpdate = this[K.lastEngine] ?: 0,
        onboarded = this[K.onboarded] ?: false,
        maxConcurrent = (this[K.maxConcurrent] ?: 3).coerceIn(1, 6),
        wifiOnly = this[K.wifiOnly] ?: false,
        notifyFinished = this[K.notifyFinished] ?: true,
        defaultProfile = this[K.profile].toEnum(Profile.BEST),
        defaultKind = this[K.defaultKind].toEnum(DefaultKind.AUTO),
        filenameTemplate = this[K.template]?.ifBlank { null } ?: MediaFile.DEFAULT_TEMPLATE,
        duplicateMode = this[K.duplicate].toEnum(DuplicateMode.KEEP_BOTH),
        folderVideo = this[K.folderVideo],
        folderMusic = this[K.folderMusic],
        folderPhoto = this[K.folderPhoto],
        maxCollection = (this[K.maxCollection] ?: 200).coerceIn(10, 2000),
        resumePlayback = this[K.resume] ?: true,
        playbackSpeed = this[K.speed] ?: 1f,
        djCacheLimitMb = (this[K.djCacheLimitMb] ?: 500).let { if (it in setOf(250, 500, 1024)) it else 500 },
        browserAdBlock = this[K.browserAdBlock] ?: true,
        browserShieldsAggressive = this[K.browserShieldsAggressive] ?: true,
        browserBlockPopups = this[K.browserBlockPopups] ?: true,
        browserCosmeticFilter = this[K.browserCosmeticFilter] ?: true,
        browserStripTrackers = this[K.browserStripTrackers] ?: true,
        browserShieldsAllowlist = this[K.browserShieldsAllowlist] ?: emptySet(),
        lastClipboardLink = this[K.lastClip] ?: "",
    )

    private fun <T> MutablePreferences.put(key: Preferences.Key<T>, value: T?) {
        if (value == null) remove(key) else this[key] = value
    }

    suspend fun update(block: (AppSettings) -> AppSettings) {
        context.store.edit { p ->
            val s = block(p.toSettings())
            p[K.theme] = s.theme.name
            p[K.dynamic] = s.dynamicColor
            p[K.accent] = s.accent.name
            p[K.maxHeight] = s.maxHeight
            p[K.h264] = s.preferH264
            p[K.audioFormat] = s.audioFormat
            p[K.audioQuality] = s.audioQuality
            p[K.embed] = s.embedMetadata
            p[K.hdr] = s.allowHdr
            p[K.secureDns] = s.secureDns
            p[K.turbo] = s.turbo
            p[K.subs] = s.embedSubs
            p[K.subLangs] = s.subLangs
            p[K.sponsor] = s.sponsorBlock
            p[K.chapters] = s.embedChapters
            p[K.share] = s.shareAction.name
            p[K.clip] = s.clipboardSuggest
            p[K.clipAnalyze] = s.clipboardAutoAnalyze
            p[K.clipDownload] = s.clipboardAutoDownload
            p[K.autoApp] = s.autoUpdateApp
            p[K.autoEngine] = s.autoUpdateEngine
            p[K.nightly] = s.nightlyEngine
            p[K.lastEngine] = s.lastEngineUpdate
            p[K.onboarded] = s.onboarded
            p[K.maxConcurrent] = s.maxConcurrent.coerceIn(1, 6)
            p[K.wifiOnly] = s.wifiOnly
            p[K.notifyFinished] = s.notifyFinished
            p[K.profile] = s.defaultProfile.name
            p[K.defaultKind] = s.defaultKind.name
            p[K.template] = s.filenameTemplate
            p[K.duplicate] = s.duplicateMode.name
            p.put(K.folderVideo, s.folderVideo)
            p.put(K.folderMusic, s.folderMusic)
            p.put(K.folderPhoto, s.folderPhoto)
            p[K.maxCollection] = s.maxCollection
            p[K.resume] = s.resumePlayback
            p[K.speed] = s.playbackSpeed
            p[K.djCacheLimitMb] = if (s.djCacheLimitMb in setOf(250, 500, 1024)) s.djCacheLimitMb else 500
            p[K.browserAdBlock] = s.browserAdBlock
            p[K.browserShieldsAggressive] = s.browserShieldsAggressive
            p[K.browserBlockPopups] = s.browserBlockPopups
            p[K.browserCosmeticFilter] = s.browserCosmeticFilter
            p[K.browserStripTrackers] = s.browserStripTrackers
            p[K.browserShieldsAllowlist] = s.browserShieldsAllowlist
            p[K.lastClip] = s.lastClipboardLink
        }
    }
}
