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
    )

    /** At most 1 build-up FX and at most 1 Beat-1 drop impact per transition (never stacked). */
    data class TransitionPads(val buildUp: Pad?, val dropImpact: Pad?)

    var energy = DjEnergy.SKILLED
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
                Mix.DROP_SWAP, Mix.MASHUP_DROP -> Pad.RISER
                Mix.WORD_ECHO_OUT, Mix.WASH_OUT, Mix.STOP, Mix.SPIN, Mix.ECHO, Mix.SLAM -> Pad.WHOOSH
                else -> Pad.WHOOSH
            }
            // Skilled: subtle riser/whoosh only on builds and word-echo washes.
            mix == Mix.BUILD || mix == Mix.DROP_SWAP -> Pad.RISER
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
     * Strict compatibility-gated transition selector shared by Smooth, Skilled, and Aggressive modes.
     * Enforces all 5 `MASHUP_DROP` locks, `±6%` beatmatch gate, and universal `WORD_ECHO_OUT`/`WASH_OUT` fallback.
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

        val canBeatmatch = ctx.together && minBeatSure >= MIN_BEAT_SURE && bpmAbs <= 0.06f
        val keysClash = ctx.keyCompat >= 3
        val canScratchCut = !calm && !ctx.deckAVocal && minBeatSure >= MIN_MASHUP_BEAT_SURE && canBeatmatch

        val (candidates, reason) = when {
            calm -> {
                if (canBeatmatch && !keysClash) listOf(Mix.BLEND, Mix.FILTER) to "CALM_MATCHED"
                else listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT) to "CALM_ECHO_FALLBACK"
            }
            minBeatSure < MIN_BEAT_SURE -> {
                listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT) to "LOW_BEAT_CONFIDENCE"
            }
            !canBeatmatch -> {
                val r = "BPM_GAP"
                when (energy) {
                    DjEnergy.SMOOTH -> listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT) to r
                    DjEnergy.SKILLED -> listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT, Mix.ECHO) to r
                    DjEnergy.AGGRESSIVE -> listOf(Mix.WORD_ECHO_OUT, Mix.STOP, Mix.SPIN, Mix.WASH_OUT) to r
                }
            }
            keysClash -> {
                val r = "KEY_CLASH"
                when (energy) {
                    DjEnergy.SMOOTH -> listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT) to r
                    DjEnergy.SKILLED -> listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT) to r
                    DjEnergy.AGGRESSIVE -> listOf(Mix.WORD_ECHO_OUT, Mix.WASH_OUT, Mix.SLAM, Mix.STOP) to r
                }
            }
            else -> when (energy) {
                DjEnergy.SMOOTH -> listOf(Mix.BLEND, Mix.FILTER) to "SMOOTH_LOCKED"
                DjEnergy.SKILLED -> buildList {
                    add(Mix.BLEND)
                    add(Mix.FILTER)
                    add(Mix.WORD_ECHO_OUT)
                    if (canMashup) add(Mix.MASHUP_DROP)
                } to if (canMashup) "SKILLED_MASHUP_READY" else "SKILLED_LOCKED"
                DjEnergy.AGGRESSIVE -> buildList {
                    if (canMashup) add(Mix.MASHUP_DROP)
                    add(Mix.BUILD)
                    add(Mix.DROP_SWAP)
                    if (canScratchCut) {
                        add(Mix.SCRATCH)
                        add(Mix.CHOP)
                    }
                    add(Mix.WORD_ECHO_OUT)
                } to if (canMashup) "ALL_5_GATES_PASS" else if (canScratchCut) "INSTRUMENTAL_CUT_READY" else "AGGRESSIVE_LOCKED"
            }
        }

        val pool = candidates.filter { it !in recentMixes }
            .ifEmpty { candidates.filter { it != recentMixes.lastOrNull() } }
            .ifEmpty { candidates }
        val chosen = weightedPick(pool, ::mixWeight).also(::rememberMix)
        lastTransitionTrace = "TRANSITION=$chosen (mode=$energy reason=$reason)"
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
        ): Float {
            val tempoCost = tempo?.let { if (abs(it) > 0.08f) 0.30f + abs(it) else abs(it) } ?: 0.35f
            val keyCost = when (keyCompat) {
                0 -> 0f
                1 -> 0.006f
                2 -> if (wantLift) 0.012f else 0.028f
                else -> 0.090f + 0.020f * (camelotDist - 2).coerceAtLeast(0)
            }
            val artistCost = when (artistRecency) {
                1 -> 0.22f
                2 -> 0.14f
                3 -> 0.07f
                else -> 0f
            }
            return tempoCost + keyCost + style + artistCost +
                (if (wantLift) -lift else lift).coerceIn(-0.5f, 0.5f) * 0.035f
        }
    }
}
