package com.klipzu.app.dj

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.SoundPool
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.klipzu.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Somewhere the sound of the pads goes besides the speaker, such as a recording. */
internal interface PadListener {
    /** Asks for the phone's sound. False during a call. */
    fun mayPlay(): Boolean
    /** False when nobody needs the sound now, which saves reading it. */
    val listening: Boolean
    /** The next piece of one sound; every sound that plays has a [voice] of its own. */
    fun heard(voice: PartySfxBoard.Voice, pcm: FloatArray, frames: Int, channels: Int, rate: Int, volume: Float)
}

/**
 * The sound pads. All built-in sounds are real recordings from the public domain (assets/pads, with their makers in
 * SOURCES.txt); [mine] are your own. Short sounds sit ready in a [SoundPool], so they play the moment you tap and over
 * each other. Long ones play from the file ([SoundTape]) until they're over or you tap again.
 */
class PartySfxBoard internal constructor(context: Context, private val listener: PadListener? = null) {
    enum class Group(val label: Int) {
        HYPE(R.string.dj_pads_hype), LAUGH(R.string.dj_pads_laugh), MEME(R.string.dj_pads_memes), SILLY(R.string.dj_pads_silly),
        TEASE(R.string.dj_pads_tease), MOMENT(R.string.dj_pads_moment), MINE(R.string.dj_pads_mine),
    }

    /** The names are written the way DJs and memes write them, the same in every language. [bed]: music to talk over. */
    enum class Pad(val label: String, val icon: String, val group: Group, val bed: Boolean = false) {
        AIRHORN("Airhorn", "📣", Group.HYPE),
        TRIPLE_HORN("Horn x3", "📣", Group.HYPE),
        REAL_HORN("Long horn", "📯", Group.HYPE),
        TRUCK_HORN("Truck horn", "🚛", Group.HYPE),
        SIREN("Dub siren", "🚨", Group.HYPE),
        HARD_SIREN("Rave siren", "🚨", Group.HYPE),
        SCRATCH("Scratch", "💿", Group.HYPE),
        REWIND("Rewind", "⏪", Group.HYPE),
        RISER("Riser", "🚀", Group.HYPE),
        REVERSE("Reverse", "🌀", Group.HYPE),
        SUB_DROP("Sub drop", "🔊", Group.HYPE),
        BIG_DROP("Huge drop", "💥", Group.HYPE),
        IMPACT("Impact", "💣", Group.HYPE),
        WHOOSH("Whoosh", "💨", Group.HYPE),
        LASER("Laser", "🔫", Group.HYPE),
        GLITCH("Glitch", "👾", Group.HYPE),
        DRUM_ROLL("Drum roll", "🥁", Group.HYPE),
        COWBELL("Cowbell", "🔔", Group.HYPE),
        FIREWORKS("Fireworks", "🎆", Group.HYPE),
        GONG("Gong", "🥇", Group.HYPE),
        COUNTDOWN("Countdown", "⏱️", Group.HYPE),
        LETS_GO("Let's go!", "🙌", Group.HYPE),
        CHEER("Cheer", "🎉", Group.HYPE),
        APPLAUSE("Applause", "👏", Group.HYPE),

        CROWD_LAUGH("Sitcom laugh", "📺", Group.LAUGH),
        SMALL_LAUGH("Group laugh", "😆", Group.LAUGH),
        MAN_LAUGH("Man laughs", "😂", Group.LAUGH),
        MOCKING("Mocking", "🤣", Group.LAUGH),
        CRAZY_LAUGH("Crazy laugh", "🤪", Group.LAUGH),
        WOMAN_LAUGH("Woman laughs", "😄", Group.LAUGH),
        GIGGLE("Giggle", "🤭", Group.LAUGH),
        BABY_LAUGH("Baby laugh", "👶", Group.LAUGH),
        EVIL_LAUGH("Evil laugh", "😈", Group.LAUGH),
        WITCH("Witch", "🧙", Group.LAUGH),

        MEME_BOOM("Meme boom", "🗿", Group.MEME),
        SUSPENSE("Dun dun dun", "😱", Group.MEME),
        RIMSHOT("Ba dum tss", "🥁", Group.MEME),
        TROMBONE("Sad trombone", "😞", Group.MEME),
        PARTY_FAIL("Fail horn", "🎺", Group.MEME),
        TINY_VIOLIN("Tiny violin", "🎻", Group.MEME),
        CRICKETS("Crickets", "🦗", Group.MEME),
        BUZZER("Wrong", "❌", Group.MEME),
        DING("Correct", "✅", Group.MEME),
        CENSOR("Censor beep", "🤬", Group.MEME),
        WOW("Wow", "🤩", Group.MEME),
        UH_OH("Uh-oh", "😬", Group.MEME),
        SHOCK("Crowd shock", "😮", Group.MEME),
        BOO("Boo", "👎", Group.MEME),
        SCREAM("Scream", "😨", Group.MEME),
        FANFARE("Fanfare", "👑", Group.MEME),
        LEVEL_UP("Level up", "🎮", Group.MEME),
        CASH("Cha-ching", "💰", Group.MEME),

        GOAT("Goat man", "🐐", Group.SILLY),
        SLAP("Slap", "🖐️", Group.SILLY),
        GLASS("Glass break", "🍷", Group.SILLY),
        BOING("Boing", "🤸", Group.SILLY),
        SLIDE("Slide down", "🛝", Group.SILLY),
        SQUEAK("Squeak", "🐤", Group.SILLY),
        KAZOO("Kazoo", "🎶", Group.SILLY),
        VUVUZELA("Vuvuzela", "📯", Group.SILLY),
        FART("Fart", "💩", Group.SILLY),
        BURP("Burp", "🍺", Group.SILLY),
        SNORE("Snore", "😴", Group.SILLY),
        BABY_CRY("Baby cry", "😭", Group.SILLY),
        CAT("Cat", "🐱", Group.SILLY),
        QUACK("Quack", "🦆", Group.SILLY),
        ROOSTER("Rooster", "🐓", Group.SILLY),
        HORSE("Horse", "🐴", Group.SILLY),
        CLOCK("Clock", "⏰", Group.SILLY),

        WHISTLE("Wolf whistle", "😗", Group.TEASE),
        KISS("Kiss", "💋", Group.TEASE),
        SMOOCH("Smooch", "😘", Group.TEASE),
        MMM("Mmm", "😋", Group.TEASE),
        HELLO("Hello there", "😏", Group.TEASE),
        CROWD_OOH("Crowd ooh", "😯", Group.TEASE),
        HOO_HOO("Ooh hoo hoo", "🔥", Group.TEASE),
        OH_GASP("Gasp ooh!", "😳", Group.TEASE),
        SAX("Sexy sax", "🎷", Group.TEASE),
        PURR("Purr", "😻", Group.TEASE),

        SAD_PIANO("Sad piano", "🎹", Group.MOMENT, bed = true),
        EMO_PIANO("Emotional piano", "🎹", Group.MOMENT, bed = true),
        MELANCHOLY("Soft piano", "🌧️", Group.MOMENT, bed = true),
        PIANO_VIOLIN("Piano and violin", "🎻", Group.MOMENT, bed = true),
        SAD_VIOLIN("Sad violin", "💔", Group.MOMENT, bed = true),
        STRINGS("Touching strings", "🎻", Group.MOMENT, bed = true),
        SOFT_GUITAR("Soft guitar", "🎸", Group.MOMENT, bed = true),
        MUSIC_BOX("Music box", "🎁", Group.MOMENT, bed = true),
        AWW("Crowd aww", "🥹", Group.MOMENT),
        HEARTBEAT("Heartbeat", "💓", Group.MOMENT),
        BIRTHDAY("Happy birthday", "🎂", Group.MOMENT),
        ;

        val asset get() = "pads/${name.lowercase()}.ogg"
    }

    /** One sound that plays, for whoever listens along. */
    class Voice internal constructor() {
        internal val inRecording = MixTimeline.Source()
        internal val onSpeaker = MixTimeline.Source()
    }

    private val app = context.applicationContext
    private val assets = app.assets
    val mine = MySounds(File(app.filesDir, "dj/sounds"))

    private val pool: SoundPool = SoundPool.Builder().setMaxStreams(12).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    ).build()
    /** The number of each sound in the [pool], by its [Pad] or the id of a [MySound], and which of them are ready. */
    private val inPool = ConcurrentHashMap<Any, Int>()
    private val ready = ConcurrentHashMap.newKeySet<Int>()
    private val streams = ArrayDeque<Int>()
    private val loadedGroups = ArrayDeque<Group>()
    private var poolActiveJob: kotlinx.coroutines.Job? = null
    private var poolPlaying by mutableStateOf(false)

    /** Sounds the DJ plays inside a song, and the last ones that were read. */
    private val kept = ConcurrentHashMap<Pad, FloatArray>()
    private val read = object : LruCache<Pad, FloatArray>(12_000_000) { override fun sizeOf(key: Pad, value: FloatArray) = value.size * 4 }

    private class Playing(val key: Any, val bed: Boolean, val tape: SoundTape)
    private val tapes = mutableStateListOf<Playing>()
    private var scope: CoroutineScope? = null

    /** How loud the pads are. */
    var volume by mutableStateOf(0.92f)
        private set
    /** The songs step back while music to talk over plays. */
    var lowerMusic by mutableStateOf(true)
    /** Music to talk over is on. */
    val bedOn get() = tapes.any { it.bed }
    /** Something is playing that [stopAll] would stop. */
    val anyOn get() = tapes.isNotEmpty() || poolPlaying

    fun isOn(pad: Pad) = tapes.any { it.key == pad }
    fun isOn(sound: MySound) = tapes.any { it.key == sound.id }

    init { pool.setOnLoadCompleteListener { _, id, status -> if (status == 0) ready.add(id) else Log.w("KlipzuDj", "a sound can't be loaded: $status") } }

    /** Gets the sounds ready that the DJ uses by itself. */
    fun warmup(scope: CoroutineScope) {
        this.scope = scope
        mine.loadAsync(scope)
        scope.launch(Dispatchers.IO) {
            File(app.cacheDir, "dj_sfx_v3").deleteRecursively()
            voices = listOf("cut_yeah", "cut_ahh").mapNotNull { decode("dj/$it.ogg") }
            val drums = listOf("kick", "clap", "hat").mapNotNull { decode("dj/$it.ogg") }
            if (drums.size == 3) kit = DrumKit(drums[0], drums[1], drums[2])
            for (pad in DjBrain.sounds) decode(pad)?.let { kept[pad] = brief(it) }
        }
    }

    /** Gets the sounds of [group] ready: call it when they are shown. */
    fun prepare(group: Group) {
        val scope = scope ?: return
        val own = if (group == Group.MINE) mine.all.toList() else emptyList()
        if (group != Group.MINE) {
            loadedGroups.remove(group)
            loadedGroups.addLast(group)
            // Keep at most 3 built-in SoundPool groups loaded at once to avoid exhausting native AudioTrack heap.
            while (loadedGroups.size > 3) {
                val evict = loadedGroups.removeFirst()
                scope.launch(Dispatchers.IO) {
                    for (pad in Pad.entries) if (pad.group == evict && !pad.bed) {
                        inPool.remove(pad)?.let { id -> ready.remove(id); runCatching { pool.unload(id) } }
                    }
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            for (pad in Pad.entries) if (pad.group == group && !pad.bed) inPool.computeIfAbsent(pad) {
                runCatching { assets.openFd(pad.asset).use { pool.load(it, 1) } }.getOrDefault(0)
            }
            for (s in own) {
                if (!s.long) {
                    inPool.computeIfAbsent(s.id) { runCatching { pool.load(s.file.path, 1) }.getOrDefault(0) }
                } else {
                    inPool.remove(s.id)?.let { id -> ready.remove(id); runCatching { pool.unload(id) } }
                }
            }
        }
    }

    fun setLoudness(to: Float) {
        volume = to
        tapes.forEach { it.tape.volume = to }
    }

    /** Plays [pad] at once, over whatever else plays. Music to talk over starts, or stops when it was on. */
    fun trigger(pad: Pad) = tap(pad, long = pad.bed, loops = pad.bed, bed = pad.bed) { cached(pad)?.let(::MemorySound) ?: reader(pad) }

    fun trigger(sound: MySound) = tap(sound.id, long = sound.long, loops = sound.loops, bed = false) { SoundReader { it.setDataSource(sound.file.path) } }

    private fun tap(key: Any, long: Boolean, loops: Boolean, bed: Boolean, open: () -> SoundSource) {
        if (long) {
            val on = tapes.filter { it.key == key }
            if (on.isNotEmpty()) { on.forEach(::stop); return }
            if (listener?.mayPlay() == false) return
            // One piece of music at a time: the old one fades while the new one comes in.
            if (bed) tapes.filter { it.bed }.forEach(::stop)
        } else {
            if (listener?.mayPlay() == false) return
            if (device == null && !inCall) {
                val id = inPool[key]?.takeIf { it in ready }
                val stream = if (id != null) pool.play(id, volume, volume, 1, 0, 1f) else 0
                if (stream != 0) {
                    streams.addLast(stream)
                    while (streams.size > 12) streams.removeFirst()
                    poolPlaying = true
                    poolActiveJob?.cancel()
                    poolActiveJob = scope?.launch {
                        kotlinx.coroutines.delay(5_500)
                        poolPlaying = false
                    }
                    tell(open)
                    return
                }
            }
        }
        // Cap concurrent SoundTape decoders/AudioTracks so rapid tapping can't exhaust device codecs.
        while (tapes.size >= MAX_TAPES) {
            val oldest = tapes.firstOrNull { !it.bed } ?: tapes.first()
            stop(oldest)
        }
        // A SoundPool always plays where Android wants, and only what it has read already.
        val voice = Voice()
        lateinit var playing: Playing
        val tape = SoundTape(
            "$key", open, loops, if (bed || loops) 1.5f else 0.25f, volume, { device }, { inCall },
            { pcm, frames, channels, rate, v -> listener?.heard(voice, pcm, frames, channels, rate, v) },
            { android.os.Handler(android.os.Looper.getMainLooper()).post { tapes.remove(playing) } },
        )
        playing = Playing(key, bed, tape)
        tapes += playing
        tape.start()
    }

    /** What a [SoundPool] plays can't be heard by others, so they get the sound itself. */
    private fun tell(open: () -> SoundSource) {
        val to = listener?.takeIf { it.listening } ?: return
        val v = volume
        scope?.launch(Dispatchers.IO) {
            val voice = Voice()
            runCatching { open().use { s -> while (true) { val pcm = s.next() ?: break; to.heard(voice, pcm, pcm.size / s.channels, s.channels, s.rate, v) } } }
        }
    }

    private fun stop(p: Playing) {
        p.tape.stop()
        // It's still fading, but the pad is off already.
        tapes.remove(p)
    }

    fun stopAll() {
        tapes.toList().forEach(::stop)
        streams.forEach { pool.stop(it) }
        streams.clear()
        poolActiveJob?.cancel()
        poolPlaying = false
    }

    /** Takes [sound] away for good. */
    fun remove(sound: MySound) {
        tapes.filter { it.key == sound.id }.forEach(::stop)
        inPool.remove(sound.id)?.let { ready.remove(it); pool.unload(it) }
        mine.remove(sound)
    }

    /** The speaker you chose for the music, or null for the one Android picks. */
    @Volatile internal var device: AudioDeviceInfo? = null
    @Volatile internal var inCall = false

    /** The sound itself, for playing it inside a song. Null until it's ready. */
    internal fun pcm(pad: Pad): FloatArray? = kept[pad]

    /** Drums for the DJ's own beat. */
    @Volatile internal var kit: DrumKit? = null
        private set
    /** Voices for the DJ to scratch. Empty until they're ready. */
    @Volatile internal var voices: List<FloatArray> = emptyList()
        private set

    private fun reader(pad: Pad) = reader(pad.asset)
    private fun reader(asset: String) = SoundReader { x -> assets.openFd(asset).use { x.setDataSource(it.fileDescriptor, it.startOffset, it.length) } }

    private fun cached(pad: Pad): FloatArray? = if (pad.bed) null else read.get(pad) ?: decode(pad)

    private fun decode(pad: Pad): FloatArray? = decode(pad.asset)?.also { read.put(pad, it) }

    private fun decode(asset: String): FloatArray? = try {
        reader(asset).use { r ->
            val all = ArrayList<FloatArray>()
            while (true) all += r.next() ?: break
            check(r.rate == SAMPLE_RATE && r.channels == 1) { "$asset is ${r.rate} Hz with ${r.channels} channels" }
            val pcm = FloatArray(all.sumOf { it.size })
            var at = 0
            for (x in all) { x.copyInto(pcm, at); at += x.size }
            pcm
        }
    } catch (e: Exception) { Log.w("KlipzuDj", "$asset can't be read", e); null }

    /** Over a song, a sound has to be over soon. */
    private fun brief(pcm: FloatArray): FloatArray {
        val most = SAMPLE_RATE * 3
        if (pcm.size <= most) return pcm
        val fade = SAMPLE_RATE * 0.8f
        return FloatArray(most) { pcm[it] * minOf(1f, (most - it) / fade) }
    }

    fun release() {
        tapes.forEach { it.tape.stop(now = true) }
        tapes.clear()
        runCatching { pool.release() }
        inPool.clear()
        ready.clear()
    }

    companion object {
        const val SAMPLE_RATE = 44_100
        private const val MAX_TAPES = 6
    }
}
