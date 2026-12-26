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
    RNB("R&B", 0.2f, listOf(Mix.BLEND, Mix.FILTER, Mix.WASH_OUT, Mix.LOOP), listOf(Trick.DUB_ECHO, Trick.ECHO, Trick.SWEEP), emptyList()),
    JAZZ("Jazz", 0f, listOf(Mix.BLEND, Mix.FILTER), emptyList(), emptyList()),
    ACOUSTIC("Acoustic", 0f, listOf(Mix.BLEND, Mix.FILTER), emptyList(), emptyList()),
    CHILL("Chill", 0.15f, listOf(Mix.BLEND, Mix.FILTER, Mix.WASH_OUT), listOf(Trick.DUB_ECHO, Trick.ECHO, Trick.SWEEP), emptyList());

    /** Good for jokes and shouts. */
    val loud get() = shouts.isNotEmpty()

    /** How well a song of this style follows one of [other]: 0f is best. */
    fun step(other: DjStyle): Float = when {
        this == other -> 0f
        loud && other.loud -> 0.03f
        loud == other.loud -> 0.04f
        else -> 0.10f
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
            "\\br ?& ?b\\b|\\brnb\\b|soul\\b|slow jam" to RNB,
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

    var energy = DjEnergy.SKILLED
    private val wild get() = energy == DjEnergy.AGGRESSIVE

    private var lastTrick: Trick? = null
    private var lastMix: Mix? = null
    private var lastBusy = Int.MIN_VALUE
    private var shoutedAt = -1_000_000L
    private var jokedAt = -1_000_000L

    /** Learned per-transition and per-trick preference weights (1f = neutral baseline). */
    private val mixWeights = HashMap<Mix, Float>()
    private val trickWeights = HashMap<Trick, Float>()

    fun newSong() { lastBusy = Int.MIN_VALUE }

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
     * the funny sounds.
     */
    fun idea(parts: SongParts, n: Int, style: DjStyle, now: Long, jokes: Boolean): Idea? {
        val here = parts.phrase(n) ?: return null
        val next = parts.phrase(n + 1) ?: return null
        // Without beats to count on, whatever is cut off would be cut off in the wrong place.
        if (!here.steady || !next.steady) return null
        val rise = next.energy - here.energy
        val drop = next.energy > 0.72f && next.bass > 0.55f && (rise > 0.12f || next.bass - here.bass > 0.25f)
        val groove = here.energy > 0.7f && next.energy > 0.7f && !drop
        val leaving = here.energy > 0.7f && rise < -0.15f
        // The big ones take the beat away, so they need a real drop to give it back.
        val fits = when {
            drop -> listOf(Trick.RISE, Trick.FILTER_ROLL, Trick.SWEEP, Trick.BASS_DROP, Trick.STUTTER, Trick.JET, Trick.DRUMS, Trick.STOP, Trick.REVERSE, Trick.SCRATCH, Trick.CUTS)
            groove -> listOf(Trick.REPLAY, Trick.DUB_ECHO, Trick.ECHO, Trick.GATE, Trick.STUTTER, Trick.JET, Trick.BASS_DROP, Trick.SCRATCH, Trick.JUGGLE, Trick.CUTS, Trick.REVERSE)
            leaving -> listOf(Trick.DUB_ECHO, Trick.ECHO)
            here.bass < 0.5f && here.energy > 0.35f -> listOf(Trick.DRUMS, Trick.CUTS)
            else -> emptyList()
        }.filter { can(it, style) }
        val chance = when {
            wild && style.loud -> if (drop) 1f else 0.8f
            drop -> 0.5f + style.busy
            lastBusy == n - 1 -> 0f
            else -> style.busy
        } * if (energy == DjEnergy.SMOOTH) 0.6f else 1f
        if (fits.isEmpty() || random.nextFloat() >= chance) return null
        val pool = fits.filter { it != lastTrick }.ifEmpty { fits }
        val t = weightedPick(pool, ::trickWeight)
        lastTrick = t
        lastBusy = n
        return Idea(t, if (drop || groove && t != Trick.ECHO && t != Trick.DUB_ECHO) shout(style, now, jokes, drop) else null)
    }

    private fun can(t: Trick, style: DjStyle) = when (energy) {
        DjEnergy.SMOOTH -> t in style.tricks && t in gentle
        DjEnergy.SKILLED -> t in style.tricks
        // Calm music stays calm.
        DjEnergy.AGGRESSIVE -> style.loud || t in style.tricks
    }

    /** An aggressive DJ also does something short halfway through phrase [n], when the music is full enough to take it. */
    fun fill(parts: SongParts, n: Int, style: DjStyle): Trick? {
        val here = parts.phrase(n) ?: return null
        if (!wild || !style.loud || !here.steady || here.energy < 0.6f || random.nextFloat() >= 0.6f) return null
        val pool = fills.filter { it != lastTrick }
        return weightedPick(pool, ::trickWeight).also { lastTrick = it }
    }

    /** A sound for the first beat of the drop, not too often. */
    fun shout(style: DjStyle, now: Long, jokes: Boolean, drop: Boolean): Pad? {
        if (!style.loud) return null
        val pause = when (energy) { DjEnergy.SMOOTH -> 2f; DjEnergy.SKILLED -> 1f; DjEnergy.AGGRESSIVE -> 0.6f }
        if (jokes && now - jokedAt > JOKE_EVERY_MS * pause && now - shoutedAt > SHOUT_EVERY_MS * pause && random.nextFloat() < 0.5f) {
            jokedAt = now; shoutedAt = now
            return funny.random(random)
        }
        if (!drop || now - shoutedAt < SHOUT_EVERY_MS * pause || random.nextFloat() < 0.3f) return null
        shoutedAt = now
        return style.shouts.random(random)
    }

    /** How to get from one song to the next. [together]: their beats can be laid over each other. */
    fun mix(from: DjStyle, to: DjStyle, together: Boolean, keysFit: Boolean): Mix {
        val calm = !from.loud || !to.loud
        val all = when {
            !together -> if (calm) listOf(Mix.WASH_OUT, Mix.ECHO) else listOf(Mix.WASH_OUT, Mix.ECHO, Mix.SPIN, Mix.SLAM, Mix.STOP)
            // Two melodies in keys that clash: the songs shouldn't be heard together for long.
            !keysFit -> to.mixes.filter { it in listOf(Mix.CHOP, Mix.BUILD, Mix.DROP_SWAP, Mix.SCRATCH) || it.apart }.ifEmpty { listOf(Mix.FILTER) }
            wild && !calm -> listOf(Mix.DROP_SWAP, Mix.SCRATCH, Mix.CHOP, Mix.BUILD, Mix.WASH_OUT, Mix.SLAM, Mix.SPIN, Mix.STOP, Mix.LOOP)
            else -> to.mixes
        }.filter { !(calm || energy == DjEnergy.SMOOTH) || it !in listOf(Mix.CHOP, Mix.BUILD, Mix.DROP_SWAP, Mix.SPIN, Mix.SLAM, Mix.SCRATCH, Mix.STOP) }
            .ifEmpty { listOf(if (together) Mix.FILTER else Mix.WASH_OUT) }
        val pool = all.filter { it != lastMix }.ifEmpty { all }
        return weightedPick(pool, ::mixWeight).also { lastMix = it }
    }

    companion object {
        private const val MIN_WEIGHT = 0.35f
        private const val MAX_WEIGHT = 3.0f
        private val gentle = listOf(Trick.DUB_ECHO, Trick.ECHO, Trick.SWEEP, Trick.BASS_DROP, Trick.JET, Trick.DRUMS)
        private val fills = listOf(Trick.SCRATCH, Trick.JUGGLE, Trick.STUTTER, Trick.REVERSE, Trick.GATE, Trick.DUB_ECHO)
        private const val SHOUT_EVERY_MS = 40_000L
        private const val JOKE_EVERY_MS = 100_000L
        private val funny = listOf(Pad.MEME_BOOM, Pad.TRIPLE_HORN, Pad.BOING, Pad.COWBELL, Pad.LEVEL_UP, Pad.RIMSHOT)
        /** Everything the DJ plays by itself. */
        internal val sounds: Set<Pad> get() = DjStyle.entries.flatMap { it.shouts }.toSet() + funny + Pad.RISER

        /**
         * How well a song goes after the one that plays: 0f is best. [tempo] is the change of speed it needs,
         * as a part of its own (or null when unknown). [keyCompat] is 0 (exact), 1 (Camelot ±1/relative),
         * 2 (+2 energy boost modulation), or 3 (clash/unknown).
         */
        fun step(
            tempo: Float?,
            keyFits: Boolean,
            style: Float,
            sameArtist: Boolean,
            lift: Float,
            wantLift: Boolean,
            keyCompat: Int = if (keyFits) 1 else 3,
        ): Float {
            val tempoCost = tempo?.let { if (abs(it) > 0.08f) 0.3f + abs(it) else abs(it) } ?: 0.35f
            val keyCost = when (keyCompat) {
                0 -> 0f
                1 -> 0.008f
                2 -> if (wantLift) 0.015f else 0.025f
                else -> 0.040f
            }
            return tempoCost + keyCost + style +
                (if (sameArtist) 0.045f else 0f) + (if (wantLift) -lift else lift).coerceIn(-0.5f, 0.5f) * 0.035f
        }
    }
}
