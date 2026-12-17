package com.klipzu.app.data

/**
 * Download profiles. Each one is a real set of yt-dlp choices (see [resolve] and Engine.download),
 * not a label: the cap on resolution, the codec preference, subtitles and the audio bitrate.
 * They never promise more than the site has: Best is "the best this post has that plays here".
 */
enum class Profile { BEST, DATA_SAVER, AUDIO_ONLY, COMPATIBLE, SUBTITLES, CUSTOM }

/** What a profile means for one download. Null fields fall back to Settings. */
data class ProfilePlan(
    /** "VIDEO" or "AUDIO"; null keeps the kind you picked on the card. */
    val kind: String?,
    /** Highest resolution (short side), 0 = no cap. Null = the quality you picked on the card. */
    val maxHeight: Int?,
    val h264: Boolean?,
    val subs: Boolean?,
    val audioQuality: String?,
    /** True when the exact stream picked on the card should be used (Custom). */
    val useExactFormat: Boolean,
)

object Profiles {
    fun resolve(profile: Profile, settings: AppSettings): ProfilePlan = when (profile) {
        Profile.BEST -> ProfilePlan(null, settings.maxHeight.takeIf { it > 0 } ?: 0, null, null, null, useExactFormat = true)
        // Small files on mobile data: up to 480p, AAC sound, 128 kbps audio.
        Profile.DATA_SAVER -> ProfilePlan(null, 480, true, null, "128K", useExactFormat = false)
        Profile.AUDIO_ONLY -> ProfilePlan("AUDIO", null, null, null, null, useExactFormat = false)
        // H.264 + AAC in MP4 up to 1080p: plays in every app, editor and older TV.
        Profile.COMPATIBLE -> ProfilePlan(null, 1080, true, null, null, useExactFormat = false)
        Profile.SUBTITLES -> ProfilePlan(null, settings.maxHeight.takeIf { it > 0 } ?: 0, null, true, null, useExactFormat = true)
        Profile.CUSTOM -> ProfilePlan(null, null, null, null, null, useExactFormat = true)
    }
}
