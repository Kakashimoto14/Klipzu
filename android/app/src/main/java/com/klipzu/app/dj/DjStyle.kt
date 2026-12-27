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
    /** What to do: a trick, and a sound right on the beat after it. */
    class Idea(val trick: Trick, val shout: Pad?)

    /** At most 1 build-up FX and at most 1 Beat-1 drop impact per transition (never stacked). */
    data class TransitionPads(val buildUp: Pad?, val dropImpact: Pad?)

    var energy = DjEnergy.SKILLED
    private val wild get() = energy == DjEnergy.AGGRESSIVE

    private val recentTricks = ArrayDeque<Trick>()
    private val recentMixes = ArrayDeque<Mix>()
    private var lastBusy = Int.MIN_VALUE
    private var shoutedAt = -1_000_000L
    private var jokedAt = -1_000_000L
    private var lastTrickAtMs = -1_000_000L
    private var lastAccentAtMs = -1_000_000L

    /** Learned per-transition and per-trick preference weights (1f = neutral baseline). */
    private val mixWeights = HashMap<Mix, Float>()
    private val trickWeights = HashMap<Trick, Float>()

    fun newSong() {
        lastBusy = Int.MIN_VALUE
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

    /**
     * For phrase [n] of a song. Null: leave it alone, which is often best. [now] is a clock in ms, [jokes] allows
     * the funny sounds. In Aggressive mode, plays WITH vocals via Acapella Flash & Vocal Tension Throws and uses
     * time-capped cooldowns (<=12s tricks, <=20s hype accents) so slow R&B and 1-min sets stay hyped.
     */
    fun idea(parts: SongParts, n: Int, style: DjStyle, now: Long, jokes: Boolean): Idea? {
        val here = parts.phrase(n) ?: return null
        val next = parts.phrase(n + 1) ?: return null
        // Without beats to count on, whatever is cut off would be cut off in the wrong place.
        if (!here.steady || !next.steady) return null
        val beatMs = parts.beat
        val rise = next.energy - here.energy
        val drop = next.energy > 0.72f && next.bass > 0.55f && (rise > 0.12f || next.bass - here.bass > 0.25f)
        val groove = here.energy > 0.65f && next.energy > 0.65f && !drop
        val leaving = here.energy > 0.7f && rise < -0.15f
        // Time-capped cooldowns in Aggressive mode: tricks >= 4 bars (<= 12s), hype accents >= 8 bars (<= 20s).
        val trickCooldownMs = minOf((16f * beatMs).toLong(), AGGRESSIVE_TRICK_CAP_MS)
        val accentCooldownMs = minOf((32f * beatMs).toLong(), AGGRESSIVE_ACCENT_CAP_MS)
        val accentReady = !wild || now - lastAccentAtMs >= accentCooldownMs
        if (wild && style.tier != DjStyle.Tier.CALM && now - lastTrickAtMs < trickCooldownMs && !drop) return null

        // The big ones take the beat away, so they need a real drop to give it back.
        var fits = when {
            wild && here.vocal && style.tier != DjStyle.Tier.CALM -> {
                // Play WITH the vocals instead of going silent: Acapella Flash, Vocal Tension Throw, Bass Drop, Filter Roll, Drum Flip!
                if (drop) listOf(Trick.ACAPELLA_FLASH, Trick.RISE, Trick.FILTER_ROLL, Trick.SWEEP, Trick.BASS_DROP, Trick.DUB_ECHO, Trick.DRUMS)
                else listOf(Trick.ACAPELLA_FLASH, Trick.SWEEP, Trick.DUB_ECHO, Trick.FILTER_ROLL, Trick.BASS_DROP, Trick.DRUMS)
            }
            drop -> listOf(Trick.RISE, Trick.FILTER_ROLL, Trick.SWEEP, Trick.BASS_DROP, Trick.STUTTER, Trick.JET, Trick.DRUMS, Trick.STOP, Trick.REVERSE, Trick.SCRATCH, Trick.CUTS)
            groove -> listOf(Trick.REPLAY, Trick.DUB_ECHO, Trick.ECHO, Trick.GATE, Trick.STUTTER, Trick.JET, Trick.BASS_DROP, Trick.SCRATCH, Trick.JUGGLE, Trick.CUTS, Trick.REVERSE) +
                if (wild && style.groovy) listOf(Trick.DRUMS, Trick.ACAPELLA_FLASH) else emptyList()
            leaving -> listOf(Trick.DUB_ECHO, Trick.ECHO)
            here.bass < 0.5f && here.energy > 0.35f -> listOf(Trick.DRUMS, Trick.CUTS)
            wild && style.tier != DjStyle.Tier.CALM && here.energy > 0.45f -> listOf(Trick.DRUMS, Trick.SWEEP, Trick.DUB_ECHO, Trick.ACAPELLA_FLASH)
            else -> emptyList()
        }.filter { can(it, style) }
        // In non-Aggressive modes, keep abrasive scratch/cut/stutter out of active vocals.
        if (!wild && here.vocal) {
            fits = fits.filter { it !in vocalClashing }
        }
        // Respect time-capped hype accent cooldown on vocal-cut scratches (cut_ahh / cut_yeah).
        if (!accentReady) {
            fits = fits.filter { it != Trick.CUTS }
        }
        val chance = when {
            wild && style.loud -> if (drop) 0.95f else 0.86f
            wild && style.groovy -> if (drop) 0.85f else 0.76f
            drop -> 0.5f + style.busy
            lastBusy == n - 1 -> 0f
            else -> style.busy
        } * if (energy == DjEnergy.SMOOTH) 0.6f else 1f
        if (fits.isEmpty() || random.nextFloat() >= chance) return null
        // 2-deep repetition prevention: avoid repeating either of the last 2 tricks when alternatives exist.
        val pool = fits.filter { it !in recentTricks }
            .ifEmpty { fits.filter { it != recentTricks.lastOrNull() } }
            .ifEmpty { fits }
        val t = weightedPick(pool, ::trickWeight)
        rememberTrick(t)
        lastBusy = n
        lastTrickAtMs = now
        if (t == Trick.CUTS) lastAccentAtMs = now
        val pad = if (drop || (groove || (wild && t == Trick.ACAPELLA_FLASH)) && t != Trick.ECHO && t != Trick.DUB_ECHO) {
            shout(style, now, jokes, drop || (wild && t == Trick.ACAPELLA_FLASH), beatMs)
        } else null
        return Idea(t, pad)
    }

    private fun can(t: Trick, style: DjStyle) = when (energy) {
        DjEnergy.SMOOTH -> t in style.tricks && t in gentle
        DjEnergy.SKILLED -> t in style.tricks
        // Calm music stays calm; CLUB & GROOVE unlock full Battle-DJ Aggressive repertoire.
        DjEnergy.AGGRESSIVE -> when (style.tier) {
            DjStyle.Tier.CLUB -> true
            DjStyle.Tier.GROOVE -> t in grooveAggressiveTricks
            DjStyle.Tier.CALM -> t in style.tricks
        }
    }

    /** An aggressive DJ also fires a short mid-phrase hype move halfway through phrase [n] when music has room. */
    fun fill(parts: SongParts, n: Int, style: DjStyle): Trick? {
        val here = parts.phrase(n) ?: return null
        if (!wild || !here.steady || here.energy < 0.55f) return null
        if (style.tier == DjStyle.Tier.CALM) return null
        // On vocal phrases, only allow vocal-safe fills (Acapella Flash / Dub Echo) — never abrasive scratch over singing.
        val allowed = when {
            here.vocal -> return null
            style.tier == DjStyle.Tier.CLUB -> if (random.nextFloat() >= 0.65f) return null else fills
            else -> if (random.nextFloat() >= 0.50f) return null else grooveFills
        }
        val pool = allowed.filter { it !in recentTricks }
            .ifEmpty { allowed.filter { it != recentTricks.lastOrNull() } }
            .ifEmpty { allowed }
        return weightedPick(pool, ::trickWeight).also(::rememberTrick)
    }

    /**
     * A sound for the first beat of a drop or turnaround.
     * - Aggressive: minimum 8 bars (32 beats), capped at <= 20s so slow R&B and 1-min sets stay hyped.
     * - Skilled/Smooth: gentler 16-bar / 40-80s cadence.
     * - When [jokes] is false, ZERO meme/comedy pads can ever fire.
     */
    fun shout(style: DjStyle, now: Long, jokes: Boolean, drop: Boolean, beatMs: Float = 500f): Pad? {
        if (style.tier == DjStyle.Tier.CALM) return null
        if (!style.loud && !wild) return null
        val minCooldownMs = if (wild) {
            minOf((32f * beatMs).toLong(), AGGRESSIVE_ACCENT_CAP_MS)
        } else {
            val pause = if (energy == DjEnergy.SMOOTH) 2f else 1f
            maxOf((SHOUT_EVERY_MS * pause).toLong(), (64f * beatMs).toLong())
        }
        val jokeCooldownMs = if (wild) 55_000L else (JOKE_EVERY_MS * if (energy == DjEnergy.SMOOTH) 2f else 1f).toLong()
        if (jokes && style.loud && now - jokedAt > jokeCooldownMs && now - shoutedAt >= minCooldownMs && random.nextFloat() < 0.45f) {
            jokedAt = now; shoutedAt = now
            return funny.random(random)
        }
        if (!drop || now - shoutedAt < minCooldownMs || random.nextFloat() < (if (wild) 0.22f else 0.30f)) return null
        shoutedAt = now
        val hypePool = if (style.shouts.isNotEmpty()) style.shouts + if (wild) listOf(Pad.LETS_GO) else emptyList()
        else listOf(Pad.LETS_GO, Pad.SUB_DROP, Pad.IMPACT)
        return hypePool.random(random)
    }

    /**
     * Curated transition pads for [mix]: guarantees at most 1 build-up FX (RISER / DRUM_ROLL / WHOOSH)
     * and at most 1 Beat-1 drop impact (SUB_DROP / IMPACT / BIG_DROP or cooled-down shout).
     * In Aggressive mode on CLUB or GROOVE, EVERY transition gets 1 build FX + 1 Beat-1 drop impact.
     * Never fires meme pads when [jokes] is false, and stays silent on CALM styles.
     */
    fun transitionPads(style: DjStyle, mix: Mix?, now: Long, jokes: Boolean, beatMs: Float = 500f): TransitionPads {
        if (mix == null || style.tier == DjStyle.Tier.CALM) return TransitionPads(null, null)
        val buildUp = when {
            wild -> when (mix) {
                Mix.BUILD -> if (random.nextFloat() < 0.50f) Pad.DRUM_ROLL else Pad.RISER
                Mix.DROP_SWAP, Mix.MASHUP_DROP -> Pad.RISER
                Mix.WASH_OUT, Mix.STOP, Mix.SPIN, Mix.ECHO, Mix.SLAM -> Pad.WHOOSH
                else -> if (random.nextFloat() < 0.50f) Pad.WHOOSH else Pad.RISER
            }
            mix == Mix.BUILD || mix == Mix.DROP_SWAP -> Pad.RISER
            else -> null
        }
        // At most 1 Beat-1 drop impact pad; Aggressive guarantees a crisp club impact on every CLUB/GROOVE drop.
        val impact = when {
            wild -> {
                val shoutPad = shout(style, now, jokes, drop = true, beatMs = beatMs)
                shoutPad ?: clubImpacts.random(random)
            }
            style.loud -> shout(style, now, jokes, drop = true, beatMs = beatMs)
            else -> null
        }
        return TransitionPads(buildUp, impact)
    }

    /**
     * How to get from one song to the next, selecting from curated pro playbooks based on tempo compatibility,
     * harmonic fit, style tier, and energy mode. Never repeats the last 2 playbooks back-to-back.
     */
    fun mix(from: DjStyle, to: DjStyle, together: Boolean, keysFit: Boolean): Mix {
        val calm = from.tier == DjStyle.Tier.CALM || to.tier == DjStyle.Tier.CALM
        val all = when {
            !together -> if (calm) listOf(Mix.WASH_OUT, Mix.ECHO)
            else listOf(Mix.WASH_OUT, Mix.ECHO, Mix.SPIN, Mix.SLAM, Mix.STOP)
            // Two melodies in keys that clash: the songs shouldn't be heard together for long.
            !keysFit -> if (wild && !calm) {
                listOf(Mix.DROP_SWAP, Mix.BUILD, Mix.SCRATCH, Mix.CHOP, Mix.STOP, Mix.WASH_OUT)
            } else {
                to.mixes.filter { it in listOf(Mix.CHOP, Mix.BUILD, Mix.DROP_SWAP, Mix.SCRATCH) || it.apart }.ifEmpty { listOf(Mix.FILTER) }
            }
            // Aggressive on CLUB or GROOVE: guaranteed high-impact showstopper playbooks (never plain quiet BLEND).
            wild && !calm -> listOf(Mix.MASHUP_DROP, Mix.DROP_SWAP, Mix.BUILD, Mix.SCRATCH, Mix.CHOP, Mix.WASH_OUT, Mix.STOP, Mix.SPIN, Mix.SLAM)
            else -> to.mixes
        }.filter { !(calm || energy == DjEnergy.SMOOTH) || it !in listOf(Mix.CHOP, Mix.BUILD, Mix.DROP_SWAP, Mix.MASHUP_DROP, Mix.SPIN, Mix.SLAM, Mix.SCRATCH, Mix.STOP) }
            .ifEmpty { listOf(if (together) Mix.FILTER else Mix.WASH_OUT) }
        val pool = all.filter { it !in recentMixes }
            .ifEmpty { all.filter { it != recentMixes.lastOrNull() } }
            .ifEmpty { all }
        return weightedPick(pool, ::mixWeight).also(::rememberMix)
    }

    companion object {
        private const val MIN_WEIGHT = 0.35f
        private const val MAX_WEIGHT = 3.0f
        /** Time-capped Aggressive cooldowns so slow BPMs (60-75 BPM) and 1-min sets stay exciting. */
        private const val AGGRESSIVE_TRICK_CAP_MS = 12_000L
        private const val AGGRESSIVE_ACCENT_CAP_MS = 20_000L
        private val gentle = listOf(Trick.DUB_ECHO, Trick.ECHO, Trick.SWEEP, Trick.BASS_DROP, Trick.JET, Trick.DRUMS)
        private val grooveAggressiveTricks = listOf(
            Trick.ACAPELLA_FLASH, Trick.DRUMS, Trick.FILTER_ROLL, Trick.DUB_ECHO, Trick.ECHO,
            Trick.SWEEP, Trick.BASS_DROP, Trick.RISE, Trick.STUTTER, Trick.REPLAY, Trick.SCRATCH, Trick.JUGGLE, Trick.CUTS,
        )
        private val vocalClashing = setOf(Trick.SCRATCH, Trick.CUTS, Trick.JUGGLE, Trick.STUTTER, Trick.GATE)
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
