package com.klipzu.app.eq

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.klipzu.app.R
import com.klipzu.app.audio.MixerActivity
import com.klipzu.app.audio.MixerDsp
import com.klipzu.app.audio.MixerParams
import com.klipzu.app.audio.MixerStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Live connection status of Klipzu's opt-in System-Wide Global Equalizer. */
data class GlobalEqStatus(
    val running: Boolean = false,
    val activePackage: String? = null,
    val activeAppName: String? = null,
    val usingDynamicsProcessing: Boolean = false,
    val attachedSessions: Int = 0,
)

/** Pure JVM-testable session filtering rules so Klipzu never double-EQs its own audio engine. */
object GlobalEqSessionFilter {
    fun shouldAttach(packageName: String?, selfPackage: String, sessionId: Int, allowGlobalZero: Boolean = false): Boolean {
        if (sessionId < 0) return false
        if (sessionId == 0 && !allowGlobalZero) return false
        if (!packageName.isNullOrBlank() && packageName == selfPackage) return false
        return true
    }

    fun friendlyAppName(packageName: String?): String? = when (packageName) {
        null, "" -> null
        "com.spotify.music" -> "Spotify"
        "com.google.android.apps.youtube.music" -> "YouTube Music"
        "com.google.android.youtube" -> "YouTube"
        "com.apple.android.music" -> "Apple Music"
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill" -> "TikTok"
        "com.soundcloud.android" -> "SoundCloud"
        else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }
}

/**
 * Opt-in foreground service applying Klipzu's 10-band Equalizer (with automatic negative preamp & limiting)
 * to external Android music apps such as Spotify, YouTube Music, Apple Music, and TikTok.
 *
 * Strictly ignores [packageName] so Klipzu's own internal Music & DJ DSP never gets double-EQ'd.
 */
class GlobalEqService : Service() {
    companion object {
        private const val TAG = "KlipzuGlobalEq"
        private const val CHANNEL_ID = "klipzu_global_eq"
        private const val NOTIF_ID = 2208
        const val ACTION_STOP = "com.klipzu.app.eq.STOP"

        private val _status = MutableStateFlow(GlobalEqStatus())
        val status: StateFlow<GlobalEqStatus> = _status

        fun start(context: Context) {
            val intent = Intent(context, GlobalEqService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, GlobalEqService::class.java))
        }
    }

    private class SessionHandle(
        val sessionId: Int,
        val pkg: String?,
        var dp: DynamicsProcessing? = null,
        var eq: Equalizer? = null,
        var bass: BassBoost? = null,
        var loud: LoudnessEnhancer? = null,
    ) {
        fun release() {
            runCatching { dp?.release() }
            runCatching { eq?.release() }
            runCatching { bass?.release() }
            runCatching { loud?.release() }
            dp = null; eq = null; bass = null; loud = null
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessions = LinkedHashMap<Int, SessionHandle>()
    private var receiverRegistered = false

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR_BAD_VALUE)
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
            when (action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                    if (GlobalEqSessionFilter.shouldAttach(pkg, packageName, sessionId)) {
                        attachSession(sessionId, pkg)
                    }
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    detachSession(sessionId)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        MixerStore.init(applicationContext)
        ensureChannel()
        startForeground(NOTIF_ID, buildNotification(null))

        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(this, sessionReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true

        publishStatus()
        scope.launch {
            MixerStore.state.collect { state ->
                applyAll(state.params)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        applyAll(MixerStore.state.value.params)
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        if (receiverRegistered) {
            runCatching { unregisterReceiver(sessionReceiver) }
            receiverRegistered = false
        }
        sessions.values.forEach { it.release() }
        sessions.clear()
        _status.value = GlobalEqStatus(running = false)
        super.onDestroy()
    }

    private fun attachSession(sessionId: Int, pkg: String?) {
        sessions.remove(sessionId)?.release()
        val handle = SessionHandle(sessionId, pkg)
        val params = MixerStore.state.value.params
        var attached = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            attached = runCatching {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    true,
                    MixerDsp.BANDS_HZ.size,
                    false,
                    0,
                    false,
                    0,
                    true,
                ).build()
                val dp = DynamicsProcessing(0, sessionId, cfg)
                handle.dp = dp
                applyToDynamicsProcessing(dp, params)
                dp.enabled = params.enabled
                true
            }.onFailure {
                Log.w(TAG, "DynamicsProcessing unavailable for session=$sessionId (${it.message}); falling back to Equalizer")
            }.getOrDefault(false)
        }

        if (!attached) {
            attached = runCatching {
                val eq = Equalizer(0, sessionId)
                handle.eq = eq
                handle.bass = runCatching { BassBoost(0, sessionId) }.getOrNull()
                handle.loud = runCatching { LoudnessEnhancer(sessionId) }.getOrNull()
                applyToFallbackEq(handle, params)
                true
            }.onFailure {
                Log.w(TAG, "Fallback Equalizer unavailable for session=$sessionId (${it.message})")
                handle.release()
            }.getOrDefault(false)
        }

        if (attached) {
            sessions[sessionId] = handle
            publishStatus()
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIF_ID, buildNotification(GlobalEqSessionFilter.friendlyAppName(pkg)))
        }
    }

    private fun detachSession(sessionId: Int) {
        sessions.remove(sessionId)?.release()
        publishStatus()
    }

    private fun applyAll(params: MixerParams) {
        sessions.values.forEach { handle ->
            handle.dp?.let { dp ->
                runCatching {
                    applyToDynamicsProcessing(dp, params)
                    dp.enabled = params.enabled
                }
            } ?: runCatching {
                applyToFallbackEq(handle, params)
            }
        }
    }

    private fun applyToDynamicsProcessing(dp: DynamicsProcessing, params: MixerParams) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val clamped = params.clamped()
        val effectiveBands = List(MixerDsp.BANDS_HZ.size) { idx ->
            var g = clamped.bands.getOrElse(idx) { 0f }
            if (clamped.bassDb > 0f && idx <= 2) g += clamped.bassDb * (if (idx < 2) 0.75f else 0.45f)
            if (clamped.trebleDb > 0f && idx >= 8) g += clamped.trebleDb * 0.75f
            if (clamped.vocal > 0f) {
                if (idx == 3) g -= 2.0f * clamped.vocal
                if (idx == 7) g += 3.5f * clamped.vocal
            }
            g.coerceIn(-MixerDsp.MAX_BAND_DB, MixerDsp.MAX_BAND_DB)
        }
        val preamp = clamped.preampDb + if (clamped.autoLevel) MixerDsp.recommendedPreampDb(effectiveBands) else 0f
        dp.setInputGainAllChannelsTo(preamp.coerceIn(-12f, 6f))
        val eq = DynamicsProcessing.Eq(true, true, MixerDsp.BANDS_HZ.size)
        MixerDsp.BANDS_HZ.forEachIndexed { idx, hz ->
            val cutoff = if (idx < MixerDsp.BANDS_HZ.lastIndex) (hz + MixerDsp.BANDS_HZ[idx + 1]) * 0.5f else 20_000f
            eq.setBand(idx, DynamicsProcessing.EqBand(true, cutoff, effectiveBands[idx]))
        }
        dp.setPreEqAllChannelsTo(eq)
        val limiter = DynamicsProcessing.Limiter(true, true, 0, 2f, 80f, 4f, -0.5f, 0f)
        dp.setLimiterAllChannelsTo(limiter)
    }

    private fun applyToFallbackEq(handle: SessionHandle, params: MixerParams) {
        val clamped = params.clamped()
        val eq = handle.eq ?: return
        val bandCount = eq.numberOfBands.toInt().coerceAtLeast(1)
        val range = eq.bandLevelRange
        val minMb = range[0].toInt()
        val maxMb = range[1].toInt()
        val preampOffset = if (clamped.autoLevel) MixerDsp.recommendedPreampDb(clamped.bands) else 0f
        for (b in 0 until bandCount) {
            val centerHz = eq.getCenterFreq(b.toShort()) / 1000f
            val nearest = MixerDsp.BANDS_HZ.indices.minByOrNull { kotlin.math.abs(MixerDsp.BANDS_HZ[it] - centerHz) } ?: 0
            val db = (clamped.bands.getOrElse(nearest) { 0f } + preampOffset).coerceIn(-12f, 12f)
            val mb = (db * 100f).roundToInt().coerceIn(minMb, maxMb).toShort()
            eq.setBandLevel(b.toShort(), mb)
        }
        eq.enabled = clamped.enabled
        handle.bass?.let { bb ->
            val s = ((clamped.bassDb / MixerDsp.MAX_TONE_DB) * 1000f).roundToInt().coerceIn(0, 1000).toShort()
            bb.setStrength(s)
            bb.enabled = clamped.enabled && s > 0
        }
        handle.loud?.let { le ->
            le.setTargetGain(0)
            le.enabled = false
        }
    }

    private fun publishStatus() {
        val latest = sessions.values.lastOrNull()
        _status.value = GlobalEqStatus(
            running = true,
            activePackage = latest?.pkg,
            activeAppName = GlobalEqSessionFilter.friendlyAppName(latest?.pkg),
            usingDynamicsProcessing = latest?.dp != null,
            attachedSessions = sessions.size,
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, getString(R.string.eq_global_title), NotificationManager.IMPORTANCE_LOW).apply {
                        setShowBadge(false)
                    }
                )
            }
        }
    }

    private fun buildNotification(appName: String?): Notification {
        val openPi = PendingIntent.getActivity(
            this, 0, Intent(this, MixerActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, GlobalEqService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = if (appName != null) getString(R.string.eq_global_active_on, appName) else getString(R.string.eq_global_ready)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_klipzu)
            .setContentTitle(getString(R.string.eq_global_title))
            .setContentText(text)
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(0, getString(R.string.stop), stopPi)
            .build()
    }
}
