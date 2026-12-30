package com.klipzu.app.dj

import android.content.SharedPreferences
import com.klipzu.app.dj.PartySfxBoard.Pad
import kotlin.math.abs
import kotlin.random.Random

/**
 * What suits a kind of music: its sound, how to mix it, which tricks it can take and which effects belong to it.
 * [preset] is the name of a [DjPreset].
 */
internal enum class DjStyle(
    val preset: String,
    /** How often the DJ does something in a steady part, 0f..1f. Before a real drop it's more. */
    val busy: Float,
    val mixes: List<Mix>,
    val tricks: List<Trick>,
    val shouts: List<Pad>,
) {
    PARTY("Party Boost", 0.4f, listOf(Mix.BLEND, Mix.FILTER, Mix.LOOP, Mix.BUILD, Mix.DROP_SWAP, Mix.WASH_OUT, Mix.CHOP, Mix.SCRATCH, Mix.STOP), listOf(Trick.ECHO, Trick.DUB_ECHO, Trick.FILTER_ROLL, Trick.REPLAY, Trick.BASS_DROP, Trick.SWEEP, Trick.STUTTER, Trick.RISE, Trick.CUTS, Trick.SCRATCH, Trick.JUGGLE, Trick.STOP), listOf(Pad.AIRHORN, Pad.CHEER, Pad.IMPACT)),
    BUDOTS("Budots", 0.6f, listOf(Mix.BUILD, Mix.DROP_SWAP, Mix.CHOP, Mix.LOOP, Mix.BLEND, Mix.SCRATCH, Mix.STOP), listOf(Trick.FILTER_ROLL, Trick.DUB_ECHO, Trick.STUTTER, Trick.GATE, Trick.DRUMS, Trick.REPLAY, Trick.RISE, Trick.BASS_DROP, Trick.JUGGLE, Trick.CUTS, Trick.STOP, Trick.REVERSE), listOf(Pad.TRUCK_HORN, Pad.SIREN, Pad.AIRHORN, Pad.LASER)),
    EDM("EDM", 0.5f, listOf(Mix.BUILD, Mix.DROP_SWAP, Mix.WASH_OUT, Mix.BLEND, Mix.FILTER, Mix.CHOP, Mix.STOP), listOf(Trick.RISE, Trick.FILTER_ROLL, Trick.DUB_ECHO, Trick.GATE, Trick.SWEEP, Trick.STUTTER, Trick.JET, Trick.BASS_DROP, Trick.STOP, Trick.REVERSE, Trick.JUGGLE), listOf(Pad.IMPACT, Pad.SUB_DROP, Pad.LASER)),
    HOUSE("House", 0.4f, listOf(Mix.BLEND, Mix.LOOP, Mix.FILTER, Mix.DROP_SWAP, Mix.WASH_OUT, Mix.BUILD), listOf(Trick.SWEEP, Trick.FILTER_ROLL, Trick.DUB_ECHO, Trick.BASS_DROP, Trick.JET, Trick.ECHO, Trick.DRUMS, Trick.REVERSE, Trick.JUGGLE), listOf(Pad.IMPACT, Pad.CHEER)),
    HIP_HOP("Hip-hop", 0.4f, listOf(Mix.SCRATCH, Mix.SLAM, Mix.DROP_SWAP, Mix.CHOP, Mix.LOOP, Mix.SPIN, Mix.STOP), listOf(Trick.CUTS, Trick.SCRATCH, Trick.JUGGLE, Trick.REPLAY, Trick.ECHO, Trick.DUB_ECHO, Trick.STUTTER, Trick.BASS_DROP, Trick.STOP, Trick.REVERSE), listOf(Pad.AIRHORN, Pad.SCRATCH, Pad.TRIPLE_HORN, Pad.SUB_DROP)),
    POP("Pop", 0.3f, listOf(Mix.BLEND, Mix.FILTER, Mix.WASH_OUT, Mix.LOOP, Mix.BUILD, Mix.STOP), listOf(Trick.ECHO, Trick.DUB_ECHO, Trick.FILTER_ROLL, Trick.SWEEP, Trick.REPLAY, Trick.BASS_DROP, Trick.RISE, Trick.STOP, Trick.REVERSE), listOf(Pad.CHEER, Pad.IMPACT)),
    KPOP("K-pop", 0.4f, listOf(Mix.BUILD, Mix.DROP_SWAP, Mix.BLEND, Mix.CHOP, Mix.FILTER, Mix.STOP), listOf(Trick.FILTER_ROLL, Trick.REPLAY, Trick.STUTTER, Trick.SWEEP, Trick.RISE, Trick.ECHO, Trick.DUB_ECHO, Trick.JUGGLE, Trick.STOP, Trick.REVERSE), listOf(Pad.CHEER, Pad.IMPACT)),
    ROCK("Rock", 0.15f, listOf(Mix.SLAM, Mix.FILTER, Mix.BLEND, Mix.STOP), listOf(Trick.ECHO, Trick.JET, Trick.SWEEP, Trick.STOP), listOf(Pad.CHEER, Pad.IMPACT)),
    REGGAE("Reggae", 0.4f, listOf(Mix.ECHO, Mix.WASH_OUT, Mix.BLEND, Mix.LOOP, Mix.STOP), listOf(Trick.DUB_ECHO, Trick.ECHO, Trick.BASS_DROP, Trick.REPLAY, Trick.STOP, Trick.CUTS), listOf(Pad.SIREN, Pad.AIRHORN)),
    RNB("R&B", 0.25f, listOf(Mix.BLEND, Mix.FILTER, Mix.WASH_OUT, Mix.LOOP), listOf(Trick.DUB_ECHO, Trick.ECHO, Trick.SWEEP, Trick.FILTER_ROLL, Trick.DRUMS), emptyList()),
    JAZZ("Jazz", 0f, listOf(Mix.BLEND, Mix.FILTER), emptyList(), emptyList()),
    ACOUSTIC("Acoustic", 0f, listOf(Mix.BLEND, Mix.FILTER), emptyList(), emptyList()),
    CHILL("Chill", 0.15f, listOf(Mix.BLEND, Mix.FILTER, Mix.WASH_OUT), listOf(Trick.DUB_ECHO, Trick.ECHO, Trick.SWEEP), emptyList());

    enum class Tier { CLUB, GROOVE, CALM }

    val tier: Tier get() = when (this) {
        JAZZ, ACOUSTIC, CHILL -> Tier.CALM
        RNB -> Tier.GROOVE
        else -> Tier.CLUB
    }

    /** Good for jokes and shouts (club-tier tracks only). */
    val loud get() = shouts.isNotEmpty()

    /** True for groovy mid-tempo tracks (R&B) that get tasteful club-remix treatment without meme/scratch spam. */
    val groovy get() = tier == Tier.GROOVE

    /** How well a song of this style follows one of [other]: 0f is best. */
    fun step(other: DjStyle): Float = when {
        this == other -> 0f
        loud && other.loud -> 0.03f
        tier == other.tier -> 0.04f
        groovy && other.loud || loud && other.groovy -> 0.055f
        else -> 0.12f
    }

    companion object {
        private val words: List<Pair<Regex, DjStyle>> = listOf(
            "budots|bomb ?(tek|remix)|sayaw remix|dj rowel|disco remix|tekno pinoy" to BUDOTS,
            "acoustic|unplugged|piano|harana|kundiman|ballad" to ACOUSTIC,
            "lo-?fi|chill|slowed|sleep|study|relax" to CHILL,
            "jazz|bossa|swing|saxophone|blues" to JAZZ,
            "reggae|dancehall|ska\\b|dub\\b|marley" to REGGAE,
            "k-?pop|\\bbts\\b|blackpink|twice|newjeans|stray kids|seventeen|aespa|le sserafim|\\p{IsHangul}" to KPOP,
            "hip[- ]?hop|\\brap\\b|\\btrap\\b|\\bdrill\\b|freestyle|cypher|flow g|ex battalion|shanti dope|drake|eminem|kendrick|50 cent|travis scott" to HIP_HOP,
            "\\br ?& ?b\\b|\\brnb\\b|soul\\b|slow jam|\\bswv\\b|tlc\\b|boyz ii men|usher|alicia keys|sza\\b" to RNB,
            "house\\b|disco|funk\\b|garage\\b|80s|90s dance" to HOUSE,
            "\\bedm\\b|techno|trance|dubstep|hardstyle|festival|electro|drum (and|&|n) bass|\\bdnb\\b|phonk|big room|rave\\b" to EDM,
            "rock\\b|metal\\b|punk|grunge|guitar|parokya|eraserheads|kamikazee|linkin park" to ROCK,
            "\\bpop\\b|\\bopm\\b|taylor swift|dua lipa|bruno mars|ariana|justin bieber|bini\\b|sb19" to POP,
            "party|dance|remix|\\bmix\\b|club" to PARTY,
        ).map { (r, s) -> Regex(r, RegexOption.IGNORE_CASE) to s }

        private fun named(text: String): DjStyle? = words.firstOrNull { it.first.containsMatchIn(text) }?.second

        /** Goes by the song's name first, then by what you asked for ([wish]), then by how it sounds. */
        fun of(title: String, artist: String?, wish: String?, info: TrackInfo?): DjStyle {
            val byName = named("$title ${artist.orEmpty()}")
            // "Remix" or "dance" in a title says less than what you asked for.
            if (byName != null && byName != PARTY) return byName
            return wish?.let(::named) ?: byName ?: info?.let(::heard) ?: PARTY
        }

        private fun mean(b: ByteArray): Float { var s = 0L; for (x in b) s += x.toInt() and 255; return if (b.isEmpty()) 0f else s.toFloat() / b.size }

        /** How much of the sound is bass, about 0.3f (a guitar) to 1f (a club track). */
        fun bassShare(info: TrackInfo): Float = mean(info.bass) / mean(info.peaks).coerceAtLeast(1f)

        private fun heard(info: TrackInfo): DjStyle {
            val bass = bassShare(info)
            val steady = info.bpm > 0f && SongParts.of(info).steady
            return when {
                !steady -> if (bass < 0.45f) ACOUSTIC else PARTY
                bass < 0.35f -> ACOUSTIC
                info.bpm in 58f..77f && bass >= 0.42f -> RNB
                info.bpm in 117f..131f && bass > 0.6f -> HOUSE
                info.bpm in 131f..152f && bass > 0.7f -> EDM
                info.bpm in 78f..106f && bass > 0.65f -> HIP_HOP
                else -> POP
            }
        }

        /** The preset's sound, with a little less bass for a song that has plenty, and more for one that lacks it. */
        fun sound(style: DjStyle, info: TrackInfo?): DjFxParams {
            val fx = DjPresets.first { it.name == style.preset }.fx
            if (info == null || info.peaks.isEmpty()) return fx
            val by = (1.35f - 0.55f * bassShare(info)).coerceIn(0.75f, 1.2f)
            return fx.copy(bassBoost = (fx.bassBoost * by).coerceAtMost(0.95f))
        }
    }
}

/**
 * Decides what the DJ does at the end of a phrase and how tracks transition, learning from the user's live
 * performance (manual tricks, completed mixes vs. mid-mix takeovers) and persisting preferences across sessions.
 * Pure logic, unit tested.
 */
internal class DjBrain(var random: Random = Random.Default) {
    /** What to do: a trick, a sound right on the beat after it, and the verified event that triggered it. */
    class Idea(val trick: Trick, val shout: Pad?, val event: MusicalEvent = MusicalEvent.NONE)

    /** Structured debug trace for every Auto DJ mid-song decision (logged to KlipzuDj & unit-tested). */
    data class DecisionTrace(
        val mode: DjEnergy,
        val event: MusicalEvent,
        val action: String? = null,
        val skipReason: String? = null,
    ) {
        fun format(): String = if (action != null) "MODE=$mode EVENT=$event -> $action" else "MODE=$mode EVENT=$event SKIP=$skipReason"
    }

    /** One pre-planned, bar-locked mid-song move inside a track's [PerformanceScript]. */
    data class PlannedMove(
        val bar: Int,
        val atMs: Float,
        val trick: Trick,
        val safetyClass: Trick.SafetyClass,
        val score: Float,
        val event: MusicalEvent,
        val shout: Pad? = null,
        /** Optional club drum-bed genre flip triggered on high-energy chorus drops in Remix / Battle / Fiesta modes. */
        val genreFlip: GenreFlip = GenreFlip.OFF,
    )

    /** Deterministic track-level remix script generated when a song loads or mode/length changes. */
    data class PerformanceScript(
        val mixInMs: Float,
        val mixOutMs: Float,
        val energy: DjEnergy,
        val moves: List<PlannedMove>,
    )

    /** Full musical compatibility snapshot evaluated before choosing any transition playbook. */
    data class TransitionContext(
        val from: DjStyle,
        val to: DjStyle,
        val beatSureA: Float = 1f,
        val beatSureB: Float = 1f,
        val phraseSureA: Float = 1f,
        val phraseSureB: Float = 1f,
        val bpmDelta: Float = 0f,
        val isHalfDouble: Boolean = false,
        val keyCompat: Int = 0,
        val deckAVocal: Boolean = false,
        val deckBVocal: Boolean = false,
        val phaseLocked: Boolean = true,
        val together: Boolean = true,
        val keyLock: Boolean = true,
        val deckBEarlyVocal: Boolean = false,
        val deckBDropReady: Boolean = false,
        val phaseErrMs: Float = 0f,
        val remixMode: Boolean = false,
    )

    /** At most 1 build-up FX and at most 1 Beat-1 drop impact per transition (never stacked). */
    data class TransitionPads(val buildUp: Pad?, val dropImpact: Pad?)

    var energy = DjEnergy.SKILLED
    var persona = DjPersona.CLUB_RESIDENT
    private val wild get() = energy == DjEnergy.AGGRESSIVE
    private val smooth get() = energy == DjEnergy.SMOOTH

    /** Most recent mid-song & transition traces for observability and deterministic tests. */
    var lastTrace: DecisionTrace? = null
        private set
    var lastTransitionTrace: String = ""
        private set

    private val recentTricks = ArrayDeque<Trick>()
    private val recentMixes = ArrayDeque<Mix>()
    private var shoutedAt = -1_000_000L
    private var jokedAt = -1_000_000L
    private var lastTrickAtMs = -1_000_000L
    private var lastAccentAtMs = -1_000_000L

    /** Learned per-transition and per-trick preference weights (1f = neutral baseline). */
    private val mixWeights = HashMap<Mix, Float>()
    private val trickWeights = HashMap<Trick, Float>()

    fun newSong() {
        lastTrickAtMs = -1_000_000L
        lastAccentAtMs = -1_000_000L
    }

    private fun rememberTrick(t: Trick) {
        recentTricks.addLast(t)
        while (recentTricks.size > 2) recentTricks.removeFirst()
    }

    private fun rememberMix(m: Mix) {
        recentMixes.addLast(m)
        while (recentMixes.size > 2) recentMixes.removeFirst()
    }

    /** Teaches Auto DJ how well [mix] worked (positive = completed cleanly, negative = overridden/cancelled). */
    fun learnMix(mix: Mix, delta: Float) {
        val cur = mixWeights[mix] ?: 1f
        mixWeights[mix] = (cur + delta).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
    }

    /** Teaches Auto DJ your favorite tricks (positive = manual tap or clean finish, negative = stopped early). */
    fun learnTrick(trick: Trick, delta: Float) {
        val cur = trickWeights[trick] ?: 1f
        trickWeights[trick] = (cur + delta).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
    }

    fun mixWeight(mix: Mix): Float = mixWeights[mix] ?: 1f
    fun trickWeight(trick: Trick): Float = trickWeights[trick] ?: 1f

    fun loadFrom(prefs: SharedPreferences) {
        for (m in Mix.entries) {
            val w = prefs.getFloat("brain_mix_${m.name}", 1f)
            if (w != 1f) mixWeights[m] = w.coerceIn(MIN_WEIGHT, MAX_WEIGHT)
        }
        for (t in Trick.entries) {
            val w = prefs.getFloat("brain_trick_${t.name}", 1f)
            if (w != 1f) trickWeights[t] = w.coerceIn(MIN_WEIGHT, MAX_WEIGHT)
        }
    }

    fun saveTo(prefs: SharedPreferences) {
        val edit = prefs.edit()
        for ((m, w) in mixWeights) edit.putFloat("brain_mix_${m.name}", w)
        for ((t, w) in trickWeights) edit.putFloat("brain_trick_${t.name}", w)
        edit.apply()
    }

    private fun <T> weightedPick(options: List<T>, weightOf: (T) -> Float): T {
        if (options.size == 1) return options[0]
        var total = 0f
        for (o in options) total += weightOf(o).coerceAtLeast(0.05f)
        var r = random.nextFloat() * total
        for (o in options) {
            r -= weightOf(o).coerceAtLeast(0.05f)
            if (r <= 0f) return o
        }
        return options.last()
    }

    private fun skip(event: MusicalEvent, reason: String): Idea? {
        lastTrace = DecisionTrace(energy, event, action = null, skipReason = reason)
        return null
    }

    /**
     * Unified event-driven mid-song brain across Smooth, Skilled, and Aggressive modes.
     * Golden Rule: if nothing musically meaningful happens ([MusicalEvent.NONE]), do nothing and let the groove breathe.
     * Universal Hard Guard: [MusicalEvent.MID_VOCAL] strictly blocks abrasive tricks in ALL modes.
     */
    fun idea(parts: SongParts, n: Int, style: DjStyle, now: Long, jokes: Boolean): Idea? {
        val event = parts.eventAt(n)
        if (style.tier == DjStyle.Tier.CALM) return skip(event, "CALM_STYLE")
        if (event == MusicalEvent.NONE) return skip(event, "NO_MUSICAL_EVENT")
        if (event == MusicalEvent.MID_VOCAL) return skip(event, "MID_VOCAL")

        val beatMs = parts.beat
        val lowBeatSure = parts.beatSure < MIN_BEAT_SURE
        if (lowBeatSure && event != MusicalEvent.VOCAL_END) {
            return skip(event, "LOW_BEAT_CONFIDENCE")
        }

        // Disciplined per-mode cadence (no random dice-roll spam):
        // - Smooth: pure & uninterrupted (at most a subtle warm VOCAL_END echo breath every >= 60s).
        // - Skilled: sparse, well-earned club punctuation (~1 moment every 45-90s, 30s on verified PRE_DROP).
        // - Aggressive: 1-2 standout moments per minute max (26s baseline, 14s on verified PRE_DROP).
        val cooldownMs = when (energy) {
            DjEnergy.SMOOTH -> SMOOTH_COOLDOWN_MS
            DjEnergy.SKILLED -> if (event == MusicalEvent.PRE_DROP) SKILLED_DROP_COOLDOWN_MS else SKILLED_COOLDOWN_MS
            DjEnergy.AGGRESSIVE -> if (event == MusicalEvent.PRE_DROP) AGGRESSIVE_DROP_COOLDOWN_MS else minOf((24f * beatMs).toLong(), AGGRESSIVE_COOLDOWN_MS)
        }
        if (now - lastTrickAtMs < cooldownMs) return skip(event, "COOLDOWN")

        val accentCooldownMs = minOf((32f * beatMs).toLong(), AGGRESSIVE_ACCENT_CAP_MS)
        val accentReady = !wild || now - lastAccentAtMs >= accentCooldownMs

        var candidates = when (energy) {
            DjEnergy.SMOOTH -> when (event) {
                MusicalEvent.VOCAL_END -> listOf(Trick.ECHO)
                else -> return skip(event, "SMOOTH_PURE")
            }
            DjEnergy.SKILLED -> when (event) {
                MusicalEvent.VOCAL_END -> listOf(Trick.DUB_ECHO)
                MusicalEvent.PRE_DROP -> listOf(Trick.SWEEP, Trick.RISE, Trick.BASS_DROP)
                MusicalEvent.INSTRUMENTAL_POCKET -> {
                    if (parts.beatSure < MIN_POCKET_BEAT_SURE) return skip(event, "LOW_BEAT_CONFIDENCE")
                    listOf(Trick.DUB_ECHO, Trick.DRUMS, Trick.REPLAY)
                }
                else -> emptyList()
            }
            DjEnergy.AGGRESSIVE -> when (event) {
                MusicalEvent.VOCAL_END -> listOf(Trick.DUB_ECHO)
                MusicalEvent.PRE_DROP -> buildList {
                    if (parts.hasCleanVocalBeforeBeat1(n)) add(Trick.ACAPELLA_FLASH)
                    add(Trick.RISE)
                    add(Trick.FILTER_ROLL)
                    add(Trick.SWEEP)
                    add(Trick.BASS_DROP)
                }
                MusicalEvent.INSTRUMENTAL_POCKET -> {
                    if (parts.beatSure < MIN_POCKET_BEAT_SURE) return skip(event, "LOW_BEAT_CONFIDENCE")
                    listOf(Trick.SCRATCH, Trick.CUTS, Trick.JUGGLE, Trick.STUTTER, Trick.DRUMS, Trick.REVERSE, Trick.GATE)
                }
                else -> emptyList()
            }
        }
        if (!accentReady) candidates = candidates.filter { it != Trick.CUTS }
        if (candidates.isEmpty()) return skip(event, "NO_CANDIDATE")

        // 2-deep repetition prevention: never repeat the last 2 tricks back-to-back.
        val pool = candidates.filter { it !in recentTricks }
            .ifEmpty { candidates.filter { it != recentTricks.lastOrNull() } }
            .ifEmpty { candidates }
        val t = weightedPick(pool, ::trickWeight)
        rememberTrick(t)
        lastTrickAtMs = now
        if (t == Trick.CUTS) lastAccentAtMs = now

        // Only Aggressive adds a drop hype accent on verified PRE_DROP; Smooth & Skilled stay pad-clean mid-song.
        val pad = if (wild && event == MusicalEvent.PRE_DROP && t != Trick.ECHO && t != Trick.DUB_ECHO) {
            shout(style, now, jokes, drop = true, beatMs = beatMs)
        } else null
        lastTrace = DecisionTrace(energy, event, action = t.name)
        return Idea(t, pad, event)
    }

    /**
     * Mid-phrase fill: strictly Aggressive-only, strictly inside a verified [MusicalEvent.INSTRUMENTAL_POCKET]
     * with high `beatSure >= 0.62f` and disciplined cooldown. Never fires on `MID_VOCAL`, `NONE`, or `CALM`.
     */
    fun fill(parts: SongParts, n: Int, style: DjStyle, now: Long = 0L): Trick? {
        if (!wild || style.tier == DjStyle.Tier.CALM) return null
        val event = parts.eventAt(n)
        if (event != MusicalEvent.INSTRUMENTAL_POCKET || parts.beatSure < MIN_POCKET_BEAT_SURE) {
            lastTrace = DecisionTrace(energy, event, skipReason = if (event == MusicalEvent.MID_VOCAL) "MID_VOCAL" else "NOT_INSTRUMENTAL_POCKET")
            return null
        }
        if (now > 0L && now - lastTrickAtMs < AGGRESSIVE_FILL_COOLDOWN_MS) return null
        val allowed = if (style.tier == DjStyle.Tier.CLUB) fills else grooveFills
        val pool = allowed.filter { it !in recentTricks }
            .ifEmpty { allowed.filter { it != recentTricks.lastOrNull() } }
            .ifEmpty { allowed }
        val t = weightedPick(pool, ::trickWeight).also(::rememberTrick)
        if (now > 0L) lastTrickAtMs = now
        lastTrace = DecisionTrace(energy, event, action = "FILL_${t.name}")
        return t
    }

    /**
     * A sound for the first beat of a verified drop.
     * - Smooth: never fires shouts/horns.
     * - Skilled: sparse 16-bar / 40s cadence on club drops only.
     * - Aggressive: minimum 8 bars (32 beats), capped at <= 20s so slow R&B and 1-min sets stay hyped.
     * - When [jokes] is false, ZERO meme/comedy pads can ever fire.
     */
    fun shout(style: DjStyle, now: Long, jokes: Boolean, drop: Boolean, beatMs: Float = 500f): Pad? {
        if (smooth || style.tier == DjStyle.Tier.CALM) return null
        if (!style.loud && !wild) return null
        val minCooldownMs = if (wild) {
            minOf((32f * beatMs).toLong(), AGGRESSIVE_ACCENT_CAP_MS)
        } else {
            maxOf(SHOUT_EVERY_MS, (64f * beatMs).toLong())
        }
        val jokeCooldownMs = if (wild) 55_000L else JOKE_EVERY_MS
        if (jokes && style.loud && now - jokedAt > jokeCooldownMs && now - shoutedAt >= minCooldownMs && random.nextFloat() < 0.45f) {
            jokedAt = now; shoutedAt = now
            return funny.random(random)
        }
        if (!drop || now - shoutedAt < minCooldownMs) return null
        shoutedAt = now
        val hypePool = if (style.shouts.isNotEmpty()) style.shouts + if (wild) listOf(Pad.LETS_GO) else emptyList()
        else listOf(Pad.LETS_GO, Pad.SUB_DROP, Pad.IMPACT)
        return hypePool.random(random)
    }

    /**
     * Picks an appropriate club drum-bed [GenreFlip] for high-energy chorus drops when Remix mode is ON
     * or in `3Style Battle` / `Pinoy Fiesta` / `Aggressive` sets. Returns [GenreFlip.OFF] for calm tracks.
     */
    fun autoGenreFlipFor(style: DjStyle, persona: DjPersona = this.persona, remixMode: Boolean = false): GenreFlip {
        if (style.tier == DjStyle.Tier.CALM) return GenreFlip.OFF
        val enabled = remixMode || persona == DjPersona.BATTLE_3STYLE || persona == DjPersona.PINOY_FIESTA
        if (!enabled) return GenreFlip.OFF
        return when {
            persona == DjPersona.PINOY_FIESTA || style == DjStyle.BUDOTS -> GenreFlip.BUDOTS
            style == DjStyle.REGGAE -> GenreFlip.DEMBOW
            style == DjStyle.HIP_HOP -> GenreFlip.TRAP_808
            persona == DjPersona.BATTLE_3STYLE && (style == DjStyle.PARTY || style == DjStyle.RNB) -> GenreFlip.JERSEY_CLUB
            style == DjStyle.HOUSE || style == DjStyle.EDM || style == DjStyle.POP || style == DjStyle.KPOP -> GenreFlip.HOUSE
            else -> GenreFlip.BUDOTS
        }
    }

    /**
     * Pre-plans a deterministic, well-spaced, non-repeating track-level [PerformanceScript] across `[mixInMs, mixOutMs]`.
     * - `CALM` tracks or low `beatSure < 0.55f`: empty script (stays smooth & respectful).
     * - `Smooth`: 0 abrasive moves (at most 1 subtle `VOCAL_END` echo on long tracks).
     * - `Skilled`: 1 standout musical move per ~45-60s (plus tasteful mid-track remix moments when [remixMode] is ON).
     * - `Aggressive`: 2-3 distinct non-repeating moves per 1-minute window (3-4 on 2-min), choosing Class A
     *   Vocal-Safe moves during active vocals and unlocking Class B turntablist moves + Fader Chop / Stutter /
     *   Pre-Drop Mute / optional auto Genre-Flip drops on verified high-energy turnarounds.
     */
    fun buildScript(
        parts: SongParts,
        style: DjStyle,
        mixInMs: Float,
        mixOutMs: Float,
        mode: DjEnergy = energy,
        jokes: Boolean = false,
        remixMode: Boolean = false,
    ): PerformanceScript {
        if (style.tier == DjStyle.Tier.CALM || parts.beatSure < MIN_BEAT_SURE || mixOutMs <= mixInMs + 8f * parts.beat) {
            return PerformanceScript(mixInMs, mixOutMs, mode, emptyList())
        }
        val windowMs = (mixOutMs - mixInMs).coerceAtLeast(0f)
        val bpm = if (parts.beat > 0f) 60_000f / parts.beat else 120f
        val activeRemix = remixMode || mode == DjEnergy.AGGRESSIVE || persona == DjPersona.BATTLE_3STYLE || persona == DjPersona.PINOY_FIESTA
        // Aggressive / Remix / Battle / Fiesta check tighter 16-beat (4-bar) & 32-beat (8-bar) phrase turnarounds.
        val stepBeats = when {
            activeRemix && (mode == DjEnergy.AGGRESSIVE || remixMode) -> 16
            bpm < 95f || windowMs <= 75_000f -> 16
            else -> SongParts.PHRASE
        }
        val allBars = parts.turnaroundBars(mixInMs, mixOutMs, stepBeats)
        if (allBars.isEmpty()) return PerformanceScript(mixInMs, mixOutMs, mode, emptyList())

        if (mode == DjEnergy.SMOOTH && !remixMode) {
            val bestVocalEnd = if (windowMs >= 75_000f) {
                allBars.filter { it.event == MusicalEvent.VOCAL_END }.maxByOrNull { it.score }
            } else null
            val moves = if (bestVocalEnd != null) {
                listOf(PlannedMove(bestVocalEnd.bar, bestVocalEnd.atMs, Trick.ECHO, Trick.ECHO.safetyClass, bestVocalEnd.score, bestVocalEnd.event))
            } else emptyList()
            return PerformanceScript(mixInMs, mixOutMs, mode, moves)
        }

        val targetCount = when {
            mode == DjEnergy.AGGRESSIVE -> (windowMs / if (persona.allowTurntablistTricks || remixMode) 18_000f else 22_000f).toInt().coerceIn(2, 5)
            remixMode -> (windowMs / 28_000f).toInt().coerceIn(2, 4)
            mode == DjEnergy.SKILLED -> (windowMs / 50_000f).toInt().coerceIn(1, 3)
            else -> 0
        }
        val minSpacingMs = when {
            mode == DjEnergy.AGGRESSIVE -> (windowMs / (targetCount + 1.15f)).coerceIn(9_500f, 22_000f)
            remixMode -> (windowMs / (targetCount + 1.15f)).coerceIn(14_000f, 28_000f)
            mode == DjEnergy.SKILLED -> (windowMs / (targetCount + 1.2f)).coerceIn(26_000f, 48_000f)
            else -> 60_000f
        }

        // Greedily pick top-scoring turnaround bars that maintain clean spacing, then sort chronologically.
        val chosenBars = ArrayList<SongParts.TurnaroundBar>()
        for (cand in allBars.sortedByDescending { it.score }) {
            if (chosenBars.size >= targetCount) break
            if (chosenBars.none { abs(it.atMs - cand.atMs) < minSpacingMs }) {
                chosenBars += cand
            }
        }
        chosenBars.sortBy { it.atMs }

        val planned = ArrayList<PlannedMove>()
        val usedHere = ArrayDeque<Trick>(recentTricks)
        var lastShoutAtMs = -1_000_000L
        val accentCapMs = minOf((32f * parts.beat).toLong(), AGGRESSIVE_ACCENT_CAP_MS)
        val chorusFlip = autoGenreFlipFor(style, persona, remixMode)

        for (bar in chosenBars) {
            val pocketSafe = bar.event == MusicalEvent.INSTRUMENTAL_POCKET && parts.beatSure >= MIN_POCKET_BEAT_SURE && !persona.vocalProtectionStrict
            val candidates: List<Trick> = when {
                mode == DjEnergy.AGGRESSIVE -> when {
                    persona == DjPersona.RNB_SELECTOR -> listOf(Trick.DUB_ECHO, Trick.SWEEP, Trick.BASS_CUT, Trick.ECHO)
                    bar.event == MusicalEvent.PRE_DROP -> buildList {
                        if (bar.hasVocalBeforeBeat1) add(Trick.ACAPELLA_FLASH)
                        if (persona.allowTurntablistTricks) add(Trick.SCRATCH)
                        add(Trick.BASS_DROP) // crisp 1-beat pre-drop mute breath
                        add(Trick.RISE)      // 1 -> 1/2 -> 1/4 stutter build into chorus
                        add(Trick.GATE)      // 4-beat Fader Chop fill
                        add(Trick.BASS_CUT)
                        add(Trick.SWEEP)
                        add(Trick.FILTER_ROLL)
                        add(Trick.DRUMS)
                    }
                    bar.event == MusicalEvent.VOCAL_END -> listOf(Trick.DUB_ECHO, Trick.BASS_CUT, Trick.SWEEP, Trick.DRUMS)
                    pocketSafe -> listOf(Trick.GATE, Trick.STUTTER, Trick.SCRATCH, Trick.CUTS, Trick.JUGGLE, Trick.DRUMS, Trick.BASS_CUT)
                    else -> buildList {
                        // Class A Vocal-Safe moves ONLY when singing / dense mids fill the barline!
                        add(Trick.BASS_CUT)
                        add(Trick.SWEEP)
                        add(Trick.DUB_ECHO)
                        add(Trick.DRUMS)
                        if (bar.hasVocalBeforeBeat1 && bar.score >= 0.45f) add(Trick.ACAPELLA_FLASH)
                    }
                }
                mode == DjEnergy.SKILLED || remixMode -> when {
                    bar.event == MusicalEvent.VOCAL_END -> listOf(Trick.DUB_ECHO)
                    bar.event == MusicalEvent.PRE_DROP -> if (activeRemix) {
                        listOf(Trick.BASS_DROP, Trick.RISE, Trick.GATE, Trick.SWEEP, Trick.BASS_CUT)
                    } else {
                        listOf(Trick.SWEEP, Trick.BASS_CUT, Trick.RISE)
                    }
                    pocketSafe -> if (activeRemix) {
                        listOf(Trick.GATE, Trick.DUB_ECHO, Trick.DRUMS, Trick.BASS_CUT, Trick.REPLAY)
                    } else {
                        listOf(Trick.DUB_ECHO, Trick.DRUMS, Trick.BASS_CUT, Trick.REPLAY)
                    }
                    else -> listOf(Trick.BASS_CUT, Trick.SWEEP, Trick.DUB_ECHO, Trick.DRUMS)
                }
                else -> emptyList()
            }
            if (candidates.isEmpty()) continue
            val freshPool = candidates.filter { it !in usedHere }
                .ifEmpty { candidates.filter { it != usedHere.lastOrNull() } }
                .ifEmpty { candidates }
            val trick = weightedPick(freshPool, ::trickWeight)
            usedHere.addLast(trick)
            while (usedHere.size > 2) usedHere.removeFirst()

            val shoutPad = if (mode == DjEnergy.AGGRESSIVE &&
                (bar.event == MusicalEvent.PRE_DROP || pocketSafe) &&
                trick != Trick.ECHO && trick != Trick.DUB_ECHO &&
                bar.atMs.toLong() - lastShoutAtMs >= accentCapMs
            ) {
                shout(style, bar.atMs.toLong(), jokes, drop = true, beatMs = parts.beat)?.also {
                    lastShoutAtMs = bar.atMs.toLong()
                }
            } else null

            // Optional auto Genre-Flip drop on high-energy PRE_DROP choruses when Remix / Battle / Fiesta is active.
            val dropFlip = if (bar.event == MusicalEvent.PRE_DROP && bar.score >= 0.65f && chorusFlip != GenreFlip.OFF) {
                chorusFlip
            } else GenreFlip.OFF

            planned += PlannedMove(bar.bar, bar.atMs, trick, trick.safetyClass, bar.score, bar.event, shoutPad, dropFlip)
        }
        return PerformanceScript(mixInMs, mixOutMs, mode, planned)
    }

    /**
     * Curated transition pads for [mix]: guarantees at most 1 build-up FX and at most 1 Beat-1 drop impact.
     * - Smooth: zero loud horn/impact pads (completely clean).
     * - Skilled: minimal subtle build FX (`RISER`/`WHOOSH` only, no loud horn clutter).
     * - Aggressive: 1 build FX + 1 Beat-1 impact (`SUB_DROP`/`IMPACT`/`BIG_DROP`), strictly meme-free when [jokes] is false.
     */
    fun transitionPads(style: DjStyle, mix: Mix?, now: Long, jokes: Boolean, beatMs: Float = 500f): TransitionPads {
        if (mix == null || smooth || style.tier == DjStyle.Tier.CALM) return TransitionPads(null, null)
        val buildUp = when {
            wild -> when (mix) {
                Mix.BUILD -> if (random.nextFloat() < 0.50f) Pad.DRUM_ROLL else Pad.RISER
                Mix.DROP_SWAP, Mix.MASHUP_DROP, Mix.LOOP_ROLL_DROP, Mix.TEMPO_RAMP_BRIDGE -> Pad.RISER
                Mix.WORD_ECHO_OUT, Mix.WASH_OUT, Mix.STOP, Mix.SPIN, Mix.ECHO, Mix.SLAM -> Pad.WHOOSH
                else -> Pad.WHOOSH
            }
            // Skilled: subtle riser/whoosh only on builds, loop rolls, tempo ramps, and word-echo washes.
            mix == Mix.BUILD || mix == Mix.DROP_SWAP || mix == Mix.LOOP_ROLL_DROP || mix == Mix.TEMPO_RAMP_BRIDGE -> Pad.RISER
            mix == Mix.WORD_ECHO_OUT || mix == Mix.WASH_OUT -> Pad.WHOOSH
            else -> null
        }
        val impact = when {
            wild -> shout(style, now, jokes, drop = true, beatMs = beatMs) ?: clubImpacts.random(random)
            else -> null // Skilled keeps transitions clean without loud Beat-1 horn clutter.
        }
        return TransitionPads(buildUp, impact)
    }

    /**
     * Dual Pro Transition Engine shared by Smooth, Skilled, and Aggressive modes:
     * - Bank A (`BEATMATCHED`): high `beatSure >= 0.55f`, BPM within ±6% (or clean 0.5x/2.0x), and no key clash.
     * - Bank B (`OPEN_FORMAT`): rotates across 6 distinct open-format playbooks (`WORD_ECHO_OUT`, `WASH_OUT`,
     *   `LOOP_ROLL_DROP`, `STOP`, `SPIN`, and Key-Lock-gated `TEMPO_RAMP_BRIDGE`) with 2-deep no-repeat history.
     */
    fun mix(ctx: TransitionContext): Mix {
        val calm = ctx.from.tier == DjStyle.Tier.CALM || ctx.to.tier == DjStyle.Tier.CALM
        val minBeatSure = minOf(ctx.beatSureA, ctx.beatSureB)
        val minPhraseSure = minOf(ctx.phraseSureA, ctx.phraseSureB)
        val bpmAbs = abs(ctx.bpmDelta)

        // All 5 strict locks required for MASHUP_DROP:
        val canMashup = !calm &&
            minBeatSure >= MIN_MASHUP_BEAT_SURE &&
            minPhraseSure >= MIN_MASHUP_PHRASE_SURE &&
            ctx.keyCompat <= 1 &&
            bpmAbs <= (if (ctx.isHalfDouble) 0.04f else 0.05f) &&
            ctx.deckAVocal && !ctx.deckBVocal &&
            ctx.phaseLocked && ctx.together

        val bankAMaxBpm = if (ctx.keyLock) 0.08f else 0.06f
        val canBeatmatch = ctx.together && minBeatSure >= MIN_BEAT_SURE && bpmAbs <= bankAMaxBpm
        val keysClash = ctx.keyCompat >= 3
        val canScratchCut = !calm && !ctx.deckAVocal && minBeatSure >= MIN_MASHUP_BEAT_SURE && canBeatmatch
        // TEMPO_RAMP_BRIDGE is strictly gated on Key Lock ON + moderate 8%-14% BPM gap + confident beatgrid.
        val canTempoRamp = !calm && ctx.keyLock && minBeatSure >= 0.60f && bpmAbs in bankAMaxBpm..0.14f && !keysClash
        val canAcapellaEcho = !calm && ctx.deckAVocal && !ctx.deckBVocal && canBeatmatch && !keysClash
        val viralEnabled = !calm && (ctx.remixMode || persona == DjPersona.BATTLE_3STYLE || persona == DjPersona.PINOY_FIESTA)

        val prevSnapshot = recentMixes.toList()
        val (bank, candidates, reason) = when {
            calm -> {
                if (canBeatmatch && !keysClash) Triple("BEATMATCHED", listOf(Mix.BLEND, Mix.FILTER), "CALM_MATCHED")
                else Triple("OPEN_FORMAT", listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT), "CALM_ECHO_FALLBACK")
            }
            minBeatSure < MIN_BEAT_SURE -> {
                Triple("OPEN_FORMAT", listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT), "LOW_BEAT_CONFIDENCE")
            }
            !canBeatmatch -> {
                val pct = (bpmAbs * 100f).toInt()
                val r = "BPM_GAP(${pct}%)"
                val list = when (energy) {
                    DjEnergy.SMOOTH -> listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT)
                    DjEnergy.SKILLED -> buildList {
                        add(Mix.WORD_ECHO_OUT); add(Mix.WASH_OUT); add(Mix.LOOP_ROLL_DROP); add(Mix.STOP)
                        if (canTempoRamp) add(Mix.TEMPO_RAMP_BRIDGE)
                        if (viralEnabled) {
                            add(Mix.SYLLABLE_STUTTER_SWITCH)
                            add(Mix.STUTTER_ESCALATE_BREATH_DROP)
                        }
                    }
                    DjEnergy.AGGRESSIVE -> buildList {
                        if (viralEnabled) {
                            add(Mix.SYLLABLE_STUTTER_SWITCH)
                            add(Mix.STUTTER_ESCALATE_BREATH_DROP)
                        }
                        add(Mix.WORD_ECHO_OUT); add(Mix.WASH_OUT); add(Mix.LOOP_ROLL_DROP); add(Mix.STOP); add(Mix.SPIN)
                        if (canTempoRamp) add(Mix.TEMPO_RAMP_BRIDGE)
                    }
                }
                Triple("OPEN_FORMAT", list, r)
            }
            keysClash -> {
                val r = "KEY_CLASH"
                val list = when (energy) {
                    DjEnergy.SMOOTH -> listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT)
                    DjEnergy.SKILLED -> buildList {
                        add(Mix.WORD_ECHO_OUT); add(Mix.WASH_OUT); add(Mix.LOOP_ROLL_DROP); add(Mix.STOP)
                        if (viralEnabled) add(Mix.SYLLABLE_STUTTER_SWITCH)
                    }
                    DjEnergy.AGGRESSIVE -> buildList {
                        if (viralEnabled) {
                            add(Mix.SYLLABLE_STUTTER_SWITCH)
                            add(Mix.STUTTER_ESCALATE_BREATH_DROP)
                        }
                        add(Mix.WORD_ECHO_OUT); add(Mix.WASH_OUT); add(Mix.LOOP_ROLL_DROP); add(Mix.STOP); add(Mix.SPIN)
                    }
                }
                Triple("OPEN_FORMAT", list, r)
            }
            else -> when (energy) {
                DjEnergy.SMOOTH -> Triple(
                    "BEATMATCHED",
                    buildList {
                        add(Mix.BLEND)
                        add(Mix.FILTER)
                        if (ctx.deckBEarlyVocal) add(Mix.INTRO_LOOP_BLEND)
                    },
                    if (ctx.deckBEarlyVocal) "SMOOTH_INTRO_LOOP" else "SMOOTH_LOCKED",
                )
                DjEnergy.SKILLED -> Triple(
                    "BEATMATCHED",
                    buildList {
                        add(Mix.BLEND)
                        add(Mix.FILTER)
                        if (ctx.deckBEarlyVocal) add(Mix.INTRO_LOOP_BLEND)
                        if (ctx.deckBDropReady) add(Mix.RUNNING_DROP_SWAP)
                        if (canAcapellaEcho) add(Mix.ACAPELLA_ECHO_OUT)
                        if (viralEnabled) add(Mix.HOOK_TEASE_MASHUP)
                        add(Mix.WORD_ECHO_OUT)
                        if (canMashup) add(Mix.MASHUP_DROP)
                    },
                    if (canMashup) "SKILLED_MASHUP_READY" else "SKILLED_LOCKED",
                )
                DjEnergy.AGGRESSIVE -> Triple(
                    "BEATMATCHED",
                    buildList {
                        if (viralEnabled) {
                            add(Mix.HOOK_TEASE_MASHUP)
                            add(Mix.STUTTER_ESCALATE_BREATH_DROP)
                            add(Mix.SYLLABLE_STUTTER_SWITCH)
                        }
                        if (canMashup) add(Mix.MASHUP_DROP)
                        if (ctx.deckBDropReady) add(Mix.RUNNING_DROP_SWAP)
                        if (canAcapellaEcho) add(Mix.ACAPELLA_ECHO_OUT)
                        if (ctx.deckBEarlyVocal) add(Mix.INTRO_LOOP_BLEND)
                        if (persona == DjPersona.BATTLE_3STYLE || (ctx.deckBDropReady && !ctx.deckAVocal)) add(Mix.TONE_PLAY)
                        add(Mix.BUILD)
                        add(Mix.DROP_SWAP)
                        if (canScratchCut) {
                            add(Mix.SCRATCH)
                            add(Mix.CHOP)
                        }
                        add(Mix.WORD_ECHO_OUT)
                    },
                    if (viralEnabled) "VIRAL_REMIX_ACTIVE" else if (canMashup) "ALL_5_GATES_PASS" else if (canScratchCut) "INSTRUMENTAL_CUT_READY" else "AGGRESSIVE_LOCKED",
                )
            }
        }

        // Persona-tailored playbook preference (still strictly respecting Bank A/B compatibility gates).
        val personaPreferred = when (persona) {
            DjPersona.CLUB_RESIDENT -> candidates.filter { it in setOf(Mix.BLEND, Mix.FILTER, Mix.INTRO_LOOP_BLEND, Mix.RUNNING_DROP_SWAP, Mix.BUILD, Mix.WORD_ECHO_OUT) }
            DjPersona.BATTLE_3STYLE -> candidates.filter { it in setOf(Mix.SYLLABLE_STUTTER_SWITCH, Mix.STUTTER_ESCALATE_BREATH_DROP, Mix.HOOK_TEASE_MASHUP, Mix.TONE_PLAY, Mix.SCRATCH, Mix.CHOP, Mix.DROP_SWAP, Mix.LOOP_ROLL_DROP, Mix.SPIN) }
            DjPersona.RNB_SELECTOR -> candidates.filter { it in setOf(Mix.ACAPELLA_ECHO_OUT, Mix.WORD_ECHO_OUT, Mix.BLEND, Mix.INTRO_LOOP_BLEND, Mix.FILTER) }
            DjPersona.PINOY_FIESTA -> candidates.filter { it in setOf(Mix.HOOK_TEASE_MASHUP, Mix.STUTTER_ESCALATE_BREATH_DROP, Mix.SYLLABLE_STUTTER_SWITCH, Mix.BUILD, Mix.DROP_SWAP, Mix.LOOP_ROLL_DROP, Mix.TEMPO_RAMP_BRIDGE, Mix.RUNNING_DROP_SWAP) }
            DjPersona.WORKOUT_ESCALATOR -> candidates.filter { it in setOf(Mix.RUNNING_DROP_SWAP, Mix.BUILD, Mix.DROP_SWAP, Mix.TEMPO_RAMP_BRIDGE, Mix.BLEND) }
        }.ifEmpty { candidates }
        val pool = personaPreferred.filter { it !in recentMixes }
            .ifEmpty { candidates.filter { it !in recentMixes } }
            .ifEmpty { candidates.filter { it != recentMixes.lastOrNull() } }
            .ifEmpty { candidates }
        val chosen = weightedPick(pool, ::mixWeight).also(::rememberMix)
        val diag = "beatSureA=${"%.2f".format(ctx.beatSureA)} beatSureB=${"%.2f".format(ctx.beatSureB)} phaseErr=${"%.1f".format(ctx.phaseErrMs)}ms bpmDelta=${"%.1f".format(bpmAbs * 100f)}% keyCompat=${ctx.keyCompat} persona=$persona"
        lastTransitionTrace = "TRANSITION bank=$bank playbook=$chosen mode=$energy reason=$reason $diag prev=$prevSnapshot"
        return chosen
    }

    /** Convenience overload for callers/tests passing basic compatibility flags. */
    fun mix(from: DjStyle, to: DjStyle, together: Boolean, keysFit: Boolean): Mix = mix(
        TransitionContext(
            from = from,
            to = to,
            bpmDelta = if (together) 0.02f else 0.15f,
            keyCompat = if (keysFit) 1 else 3,
            together = together,
        )
    )

    companion object {
        private const val MIN_WEIGHT = 0.35f
        private const val MAX_WEIGHT = 3.0f
        /** Beatgrid & structural confidence thresholds shared across all 3 modes. */
        internal const val MIN_BEAT_SURE = 0.55f
        internal const val MIN_POCKET_BEAT_SURE = 0.62f
        internal const val MIN_MASHUP_BEAT_SURE = 0.65f
        internal const val MIN_MASHUP_PHRASE_SURE = 0.55f
        /** Disciplined per-mode mid-song cadences. */
        private const val SMOOTH_COOLDOWN_MS = 60_000L
        private const val SKILLED_COOLDOWN_MS = 50_000L
        private const val SKILLED_DROP_COOLDOWN_MS = 30_000L
        private const val AGGRESSIVE_COOLDOWN_MS = 26_000L
        private const val AGGRESSIVE_DROP_COOLDOWN_MS = 14_000L
        private const val AGGRESSIVE_FILL_COOLDOWN_MS = 18_000L
        private const val AGGRESSIVE_ACCENT_CAP_MS = 20_000L
        private val fills = listOf(Trick.SCRATCH, Trick.JUGGLE, Trick.STUTTER, Trick.REVERSE, Trick.GATE, Trick.DUB_ECHO)
        private val grooveFills = listOf(Trick.DUB_ECHO, Trick.SWEEP, Trick.STUTTER, Trick.JUGGLE, Trick.SCRATCH)
        private const val SHOUT_EVERY_MS = 40_000L
        private const val JOKE_EVERY_MS = 100_000L
        /** Pure meme/comedy pads — zero overlap with club shouts or transition impacts. */
        internal val funny = listOf(Pad.MEME_BOOM, Pad.BOING, Pad.COWBELL, Pad.LEVEL_UP, Pad.RIMSHOT, Pad.WOW)
        internal val clubTransitionPads = listOf(Pad.RISER, Pad.DRUM_ROLL, Pad.WHOOSH, Pad.SUB_DROP, Pad.IMPACT, Pad.BIG_DROP, Pad.LETS_GO)
        private val clubImpacts = listOf(Pad.SUB_DROP, Pad.IMPACT, Pad.BIG_DROP)
        /** Everything the DJ plays by itself (preloaded in PartySfxBoard). */
        internal val sounds: Set<Pad> get() = DjStyle.entries.flatMap { it.shouts }.toSet() + funny + clubTransitionPads

        /**
         * How well a song goes after the one that plays: 0f is best.
         * - [tempo]: fractional speed change needed (or null when unknown); ±6-8% is smooth, >8% is penalized.
         * - [keyCompat]: 0 (same key), 1 (±1/relative), 2 (+2/+7 energy boost), 3 (clash/unknown).
         * - [camelotDist]: circular Camelot distance (0..6) to strongly penalize harsh jumps like 8A -> 3A.
         * - [artistRecency]: 0 = fresh artist, 1 = current artist, 2 = 1 track ago, 3 = 2 tracks ago.
         */
        fun step(
            tempo: Float?,
            keyFits: Boolean,
            style: Float,
            sameArtist: Boolean,
            lift: Float,
            wantLift: Boolean,
            keyCompat: Int = if (keyFits) 1 else 3,
            camelotDist: Int = if (keyCompat <= 1) 1 else if (keyCompat == 2) 2 else 5,
            artistRecency: Int = if (sameArtist) 1 else 0,
            recencyPenalty: Float = 0f,
        ): Float {
            val tempoCost = tempo?.let { if (abs(it) > 0.08f) 0.30f + abs(it) else abs(it) } ?: 0.35f
            val keyCost = when (keyCompat) {
                0 -> 0f
                1 -> 0.006f
                2 -> if (wantLift) 0.012f else 0.028f
                else -> 0.090f + 0.020f * (camelotDist - 2).coerceAtLeast(0)
            }
            val artistCost = when (artistRecency) {
                1 -> 0.40f
                2 -> 0.30f
                3 -> 0.16f
                else -> 0f
            }
            return tempoCost + keyCost + style + artistCost + recencyPenalty +
                (if (wantLift) -lift else lift).coerceIn(-0.5f, 0.5f) * 0.035f
        }
    }
}

/** 5 selectable Auto DJ Personas shaping transition playbooks, trick density, and set energy arc. */
enum class DjPersona(
    val title: String,
    /** Preferred mix window length in beats. */
    val preferredMixBeats: Int,
    /** Strictly avoids overlapping vocals or abrasive tricks over singing. */
    val vocalProtectionStrict: Boolean,
    /** Skips sleepy intros/breakdowns aggressively for zero-dead-air momentum. */
    val skipSleepyIntros: Boolean,
    /** Actively schedules turntablist mid-track stabs, scratches, and loop cuts. */
    val allowTurntablistTricks: Boolean,
    /** Whether hype airhorns / shout pads fit this selector's style. */
    val allowAirhorns: Boolean,
    /** Target hook-to-hook span cap in ms when Aggressive mode is active (0 = use user SongLength). */
    val aggressiveHookSpanMs: Long,
) {
    CLUB_RESIDENT("Club Resident", preferredMixBeats = 32, vocalProtectionStrict = true, skipSleepyIntros = false, allowTurntablistTricks = false, allowAirhorns = false, aggressiveHookSpanMs = 75_000L),
    BATTLE_3STYLE("3Style Battle", preferredMixBeats = 16, vocalProtectionStrict = false, skipSleepyIntros = true, allowTurntablistTricks = true, allowAirhorns = true, aggressiveHookSpanMs = 55_000L),
    RNB_SELECTOR("90s/00s R&B", preferredMixBeats = 16, vocalProtectionStrict = true, skipSleepyIntros = false, allowTurntablistTricks = false, allowAirhorns = false, aggressiveHookSpanMs = 70_000L),
    PINOY_FIESTA("Pinoy Fiesta", preferredMixBeats = 16, vocalProtectionStrict = false, skipSleepyIntros = true, allowTurntablistTricks = true, allowAirhorns = true, aggressiveHookSpanMs = 60_000L),
    WORKOUT_ESCALATOR("Workout", preferredMixBeats = 8, vocalProtectionStrict = false, skipSleepyIntros = true, allowTurntablistTricks = false, allowAirhorns = false, aggressiveHookSpanMs = 55_000L),
}

/**
 * Full-set Energy Arc pacing (`Warm-Up -> Build -> Peak Hour -> Groove Reset -> Finale`)
 * guiding target energy and BPM direction across multi-song sessions.
 */
object EnergyArc {
    enum class Stage(val targetEnergy: Float, val wantBpmClimb: Boolean) {
        WARM_UP(0.55f, true),
        BUILD(0.72f, true),
        PEAK_HOUR(0.90f, false),
        GROOVE_RESET(0.65f, false),
        FINALE(0.94f, true),
    }

    fun stage(playedCount: Int, persona: DjPersona = DjPersona.CLUB_RESIDENT): Stage {
        if (persona == DjPersona.WORKOUT_ESCALATOR) {
            return when {
                playedCount < 2 -> Stage.BUILD
                playedCount < 6 -> Stage.PEAK_HOUR
                else -> Stage.FINALE
            }
        }
        return when (playedCount.coerceAtLeast(0) % 10) {
            0, 1 -> Stage.WARM_UP
            2, 3 -> Stage.BUILD
            4, 5, 6 -> Stage.PEAK_HOUR
            7 -> Stage.GROOVE_RESET
            else -> Stage.FINALE
        }
    }
}

/**
 * Lookahead Setlist Optimizer: orders unpinned Auto DJ / Live DJ candidate tracks into a smooth harmonic &
 * tempo-staircase chain with 3-track artist cooldown, cross-session freshness bias, and EnergyArc + Persona pacing.
 */
internal object SetlistOptimizer {
    data class Item<T>(
        val value: T,
        val bpm: Float,
        val key: Int,
        val style: DjStyle,
        val artist: String?,
        val energy: Float,
        val recencyPenalty: Float = 0f,
    )

    private fun recencyOf(artist: String?, history: List<String>): Int {
        val norm = artist?.trim()?.takeIf { it.isNotEmpty() } ?: return 0
        for (back in 1..minOf(3, history.size)) {
            if (history[history.size - back].equals(norm, ignoreCase = true)) return back
        }
        return 0
    }

    private fun pairCost(
        from: Item<*>,
        to: Item<*>,
        history: List<String>,
        wantLift: Boolean,
        stage: EnergyArc.Stage,
        persona: DjPersona,
    ): Float {
        val tempo = if (from.bpm > 0f && to.bpm > 0f) DjMath.syncSpeed(from.bpm, to.bpm) - 1f else null
        val compat = DjKey.compatibility(from.key, to.key)
        val dist = DjKey.camelotDistance(from.key, to.key)
        val recency = recencyOf(to.artist, history)
        val lift = to.energy - from.energy
        val arcDelta = kotlin.math.abs(to.energy - stage.targetEnergy) * 0.04f
        val workoutPenalty = if (persona == DjPersona.WORKOUT_ESCALATOR && from.bpm > 0f && to.bpm > 0f && to.bpm < from.bpm - 1f) 0.14f else 0f
        return DjBrain.step(
            tempo = tempo,
            keyFits = compat <= 1,
            style = to.style.step(from.style),
            sameArtist = recency == 1,
            lift = lift,
            wantLift = wantLift,
            keyCompat = compat,
            camelotDist = dist,
            artistRecency = recency,
            recencyPenalty = to.recencyPenalty,
        ) + arcDelta + workoutPenalty
    }

    /**
     * Chains [candidates] after [anchor] using 2-step lookahead so the DJ builds smooth Camelot & BPM staircases
     * while enforcing a 3-track artist cooldown across both [recentArtists] and already-queued items.
     */
    fun <T> order(
        anchor: Item<*>?,
        candidates: List<Item<T>>,
        recentArtists: List<String> = emptyList(),
        playedCount: Int = 0,
        lookahead: Int = 5,
        persona: DjPersona = DjPersona.CLUB_RESIDENT,
    ): List<T> {
        if (candidates.size <= 1) return candidates.map { it.value }
        val remaining = candidates.toMutableList()
        val ordered = ArrayList<T>(candidates.size)
        val artistHistory = recentArtists.toMutableList()
        var current = anchor ?: remaining.removeAt(0).also { first ->
            ordered += first.value
            first.artist?.trim()?.takeIf { it.isNotEmpty() }?.let { artistHistory += it }
        }
        var stepIdx = playedCount
        while (remaining.isNotEmpty()) {
            val stage = EnergyArc.stage(stepIdx, persona)
            val nextStage = EnergyArc.stage(stepIdx + 1, persona)
            val wantLift = stage != EnergyArc.Stage.GROOVE_RESET
            val nextWantLift = nextStage != EnergyArc.Stage.GROOVE_RESET
            val bestIdx = remaining.indices.minBy { i ->
                val cand = remaining[i]
                val c1 = pairCost(current, cand, artistHistory, wantLift, stage, persona)
                if (remaining.size == 1 || ordered.size >= lookahead) c1
                else {
                    val nextHist = cand.artist?.trim()?.takeIf { it.isNotEmpty() }?.let { artistHistory + it } ?: artistHistory
                    var bestNext = Float.MAX_VALUE
                    for (j in remaining.indices) {
                        if (j == i) continue
                        val c2 = pairCost(cand, remaining[j], nextHist, nextWantLift, nextStage, persona)
                        if (c2 < bestNext) bestNext = c2
                    }
                    c1 + 0.45f * bestNext
                }
            }
            val chosen = remaining.removeAt(bestIdx)
            ordered += chosen.value
            chosen.artist?.trim()?.takeIf { it.isNotEmpty() }?.let { artistHistory += it }
            current = chosen
            stepIdx++
        }
        return ordered
    }
}
