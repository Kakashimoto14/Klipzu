package com.klipzu.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class ShareAction { ASK, VIDEO, AUDIO }

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    /** 0 = best available. */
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
    /** YouTube: cut out sponsor, self-promo and "subscribe" segments (SponsorBlock). */
    val sponsorBlock: Boolean = false,
    /** Keep the video's chapters so players can jump between them. */
    val embedChapters: Boolean = true,
    val shareAction: ShareAction = ShareAction.ASK,
    val clipboardSuggest: Boolean = true,
    val autoUpdateApp: Boolean = true,
    val autoUpdateEngine: Boolean = true,
    val nightlyEngine: Boolean = false,
    val lastEngineUpdate: Long = 0,
    val onboarded: Boolean = false,
)

class Settings(private val context: Context) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic")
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
        val sponsor = booleanPreferencesKey("sponsorblock")
        val chapters = booleanPreferencesKey("embed_chapters")
        val share = stringPreferencesKey("share_action")
        val clip = booleanPreferencesKey("clipboard")
        val autoApp = booleanPreferencesKey("auto_app")
        val autoEngine = booleanPreferencesKey("auto_engine")
        val nightly = booleanPreferencesKey("nightly")
        val lastEngine = longPreferencesKey("last_engine")
        val onboarded = booleanPreferencesKey("onboarded")
    }

    val flow: Flow<AppSettings> = context.store.data.map { p -> p.toSettings() }

    suspend fun current(): AppSettings = flow.first()

    private fun Preferences.toSettings() = AppSettings(
        theme = this[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
        dynamicColor = this[K.dynamic] ?: false,
        maxHeight = this[K.maxHeight] ?: 0,
        preferH264 = this[K.h264] ?: true,
        audioFormat = this[K.audioFormat] ?: "mp3",
        audioQuality = this[K.audioQuality] ?: "0",
        embedMetadata = this[K.embed] ?: true,
        allowHdr = this[K.hdr] ?: false,
        secureDns = this[K.secureDns] ?: true,
        turbo = this[K.turbo] ?: true,
        embedSubs = this[K.subs] ?: false,
        sponsorBlock = this[K.sponsor] ?: false,
        embedChapters = this[K.chapters] ?: true,
        shareAction = this[K.share]?.let { runCatching { ShareAction.valueOf(it) }.getOrNull() } ?: ShareAction.ASK,
        clipboardSuggest = this[K.clip] ?: true,
        autoUpdateApp = this[K.autoApp] ?: true,
        autoUpdateEngine = this[K.autoEngine] ?: true,
        nightlyEngine = this[K.nightly] ?: false,
        lastEngineUpdate = this[K.lastEngine] ?: 0,
        onboarded = this[K.onboarded] ?: false,
    )

    suspend fun update(block: (AppSettings) -> AppSettings) {
        context.store.edit { p ->
            val s = block(p.toSettings())
            p[K.theme] = s.theme.name
            p[K.dynamic] = s.dynamicColor
            p[K.maxHeight] = s.maxHeight
            p[K.h264] = s.preferH264
            p[K.audioFormat] = s.audioFormat
            p[K.audioQuality] = s.audioQuality
            p[K.embed] = s.embedMetadata
            p[K.hdr] = s.allowHdr
            p[K.secureDns] = s.secureDns
            p[K.turbo] = s.turbo
            p[K.subs] = s.embedSubs
            p[K.sponsor] = s.sponsorBlock
            p[K.chapters] = s.embedChapters
            p[K.share] = s.shareAction.name
            p[K.clip] = s.clipboardSuggest
            p[K.autoApp] = s.autoUpdateApp
            p[K.autoEngine] = s.autoUpdateEngine
            p[K.nightly] = s.nightlyEngine
            p[K.lastEngine] = s.lastEngineUpdate
            p[K.onboarded] = s.onboarded
        }
    }
}
