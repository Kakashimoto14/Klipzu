package com.klipzu.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.klipzu.app.dj.DjAudioProcessor
import com.klipzu.app.dj.DjFxParams
import com.klipzu.app.dj.DjPlan
import com.klipzu.app.dj.DjRide
import com.klipzu.app.dj.PartySfxBoard
import com.klipzu.app.dj.SongParts
import com.klipzu.app.dj.TrackInfo
import com.klipzu.app.dj.Trick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** The DJ's plans have to be carried out exactly on time, whatever pieces the sound arrives in. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class DjPlanTest {
    private val rate = 48_000

    /** Plays [sound] from [fromMs] of the song in pieces of [size] frames. */
    private fun play(p: DjAudioProcessor, sound: FloatArray, fromMs: Double, size: Int = 1_152): FloatArray {
        val out = FloatArray(sound.size)
        var at = 0
        while (at < sound.size) {
            val n = minOf(size, sound.size - at)
            val b = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until n) b.putFloat(sound[at + i])
            b.flip()
            p.songUs = ((fromMs + at * 1000.0 / rate) * 1000).toLong()
            p.queueInput(b)
            val o = p.output
            for (i in 0 until n) out[at + i] = o.getFloat()
            at += n
        }
        return out
    }

    private fun processor(plan: DjPlan) = DjAudioProcessor().apply {
        configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_FLOAT)); flush()
        this.plan = plan
    }

    private fun tone(ms: Int, hz: Double = 440.0) = FloatArray(rate / 1000 * ms) { (0.4 * sin(2 * PI * hz * it / rate)).toFloat() }
    private fun loud(x: FloatArray, fromMs: Int, toMs: Int) = (fromMs * 48 until toMs * 48).maxOf { abs(x[it]) }

    @Test fun theSoundChangesExactlyOnTime() {
        val plan = DjPlan(100_000f, 100_500f) { DjRide(cut = 1f) }
        for (size in listOf(441, 1_152, 4_096)) {
            val out = play(processor(plan), tone(2_000), 99_500.0, size)
            assertTrue("before", loud(out, 480, 500) > 0.38f)
            assertTrue("gone at once", loud(out, 560, 990) < 0.01f)
            assertTrue("back on the beat", loud(out, 1_040, 1_060) > 0.35f)
        }
    }

    @Test fun rollsRepeatWhatPlaysOnTheBeat() {
        // Counting up, so every moment of the song can be told from the others.
        val song = FloatArray(rate * 2) { it / (rate * 4f) }
        val plan = DjPlan(1_000f, 1_500f, rolls = listOf(DjPlan.Roll(1_000f, 1_500f, 125f)))
        val out = play(processor(plan), song, 0.0)
        for (ms in listOf(1_060, 1_185, 1_310, 1_435)) assertEquals("$ms", song[1_060 * 48], out[ms * 48], 0.0005f)
        assertEquals("then on as if nothing happened", song[1_600 * 48], out[1_600 * 48], 0.0005f)
    }

    @Test fun effectsStartOnceAndOnTheBeat() {
        val hit = DjPlan.Hit(1_000f, FloatArray(4_410) { 0.5f }, 1f)
        val out = play(processor(DjPlan(0f, 1_000f, hits = listOf(hit))), FloatArray(rate * 2), 0.0, 1_000)
        val first = out.indexOfFirst { abs(it) > 0.1f }
        assertEquals(48_000f, first.toFloat(), 60f)
        assertEquals("100 ms long", 4_800f, out.count { abs(it) > 0.1f }.toFloat(), 80f)
    }

    @Test fun aPlanThatIsTakenBackLeavesNothing() {
        val p = processor(DjPlan(0f, 5_000f, rolls = listOf(DjPlan.Roll(0f, 5_000f, 100f))) { DjRide(cut = 0.5f) })
        val song = tone(3_000, 437.0)
        play(p, song.copyOf(rate), 0.0)
        p.plan = null
        val out = play(p, song.copyOfRange(rate, rate * 3), 1_000.0)
        for (i in rate until rate + 500) assertEquals(song[rate + i], out[i], 0.001f)
    }

    /** A music video: people talk for 30 s, then the song, a scene without music, and credits. */
    @Test fun aVideosStoryIsSkipped() {
        val beat = 25 // half a second
        fun kick(i: Int, loud: Int) = if (i % beat < 5) loud else loud / 3
        val n = 50 * 240
        val level = IntArray(n) { i -> when (i / 50) { in 0 until 30 -> 25 + (i * 7919 % 23); in 30 until 46 -> 120; in 46 until 130 -> 230; in 130 until 150 -> 8; in 150 until 210 -> 230; else -> 4 } }
        val talk = { i: Int -> i / 50 < 30 }
        val p = SongParts.of(TrackInfo(120f, 0f, ByteArray(n) { (if (talk(it)) level[it] else kick(it, level[it])).toByte() }, ByteArray(n) { (if (talk(it)) 3 else kick(it, level[it])).toByte() }))
        assertEquals(46_000f, p.drop, 600f)
        assertEquals("not in the talking", 30_000f, p.music, 2_100f)
        assertTrue(p.startBefore(64) >= 28_000)
        assertTrue("a long mix has music under it", p.entry(32_000f) - 32_000f >= 28_000f)
        assertTrue("out before the scene: ${p.end(150_000, 240_000, 16_000)}", p.end(150_000, 240_000, 16_000) + 16_000 <= 130_500)
        assertEquals("not into the credits", 211_000f, p.over(240_000).toFloat(), 2_100f)
    }

    @Test fun yourOwnLoopOutlivesThePlan() {
        val p = processor(DjPlan(0f, 5_000f, rolls = listOf(DjPlan.Roll(0f, 5_000f, 100f))))
        play(p, tone(500), 0.0)
        p.takeOver(); p.plan = null
        p.startLoop(0.05)
        val out = play(p, FloatArray(rate), 500.0)
        assertTrue("still going", loud(out, 900, 990) > 0.3f)
    }

    @Test fun theEchoRingsOverTheNextPhrase() {
        val plan = Trick.ECHO.plan(4_000f, 500f)
        // The song stops at the end of the phrase, so only the echo is left.
        val song = tone(6_000).also { it.fill(0f, 4_000 * 48) }
        val out = play(processor(plan), song, 0.0)
        assertTrue("rings", loud(out, 4_300, 4_600) > 0.03f)
        assertTrue("and dies away", loud(out, 5_700, 5_990) < 0.01f)
    }

    @Test fun tricksGiveTheBeatBackOnTheOne() {
        val kit = com.klipzu.app.dj.DrumKit(FloatArray(100), FloatArray(100), FloatArray(100))
        for (t in Trick.entries) {
            val plan = t.plan(16_000f, 500f, kit = kit, riser = FloatArray(44_100))
            assertEquals("$t", 0f, plan.at(16_001f).bassOut + plan.at(16_001f).cut + abs(plan.at(16_001f).filter), 0f)
            assertEquals("$t", null, plan.rollAt(16_000f))
            assertEquals("$t starts on a beat", 0f, plan.from.mod(500f), 0f)
            for (r in plan.rolls) assertEquals("$t rolls on the beat", 0f, r.from.mod(r.length), 0.01f)
            for (h in plan.hits) assertTrue("$t", h.at >= plan.from && h.at < 16_000f)
        }
    }

    @Test fun everyPadHasARecordingAndNamesItsMaker() {
        val dir = java.io.File("src/main/assets/pads")
        val sources = java.io.File(dir, "SOURCES.txt").readText()
        for (pad in PartySfxBoard.Pad.entries) {
            val file = java.io.File("src/main/assets", pad.asset)
            assertTrue("$pad is there", file.length() > 1_000)
            assertEquals("OggS", String(file.inputStream().use { x -> ByteArray(4).also { x.read(it) } }))
            assertTrue("$pad names its maker", Regex("(?m)^${file.name}  by .+  https://freesound.org/").containsMatchIn(sources))
        }
        assertEquals("nothing is left over", PartySfxBoard.Pad.entries.size, dir.list { _, n -> n.endsWith(".ogg") }!!.size)
    }

    @Test fun aRiserIsAtItsTopOnTheDrop() {
        val riser = FloatArray(88_200) { it.toFloat() } // 2 s
        val whole = com.klipzu.app.dj.riseTo(10_000f, 4_000f, riser)
        assertEquals(8_000f, whole.at, 1f)
        assertEquals(riser.size, whole.pcm.size)
        val short = com.klipzu.app.dj.riseTo(10_000f, 9_000f, riser)
        assertEquals(9_000f, short.at, 1f)
        assertEquals("its end is kept", riser.last(), short.pcm.last(), 0f)
    }

    // ---- Where the parts of a song are ----

    private fun song(bpm: Float, energies: List<Int>, first: Float = 100f, drums: Float = 0f): TrackInfo {
        val phrase = 32 * 60_000f / bpm
        fun level(i: Int) = energies[((i * 20f - first) / phrase).toInt().coerceIn(energies.indices)]
        fun drum(i: Int) = (i * 20f - first - drums).mod(60_000f / bpm) < 60f
        val n = (phrase * energies.size / 20).toInt()
        return TrackInfo(bpm, first, ByteArray(n) { (level(it) + if (drum(it)) 50 else 0).toByte() }, ByteArray(n) { (level(it) / 2 + if (drum(it) && level(it) > 60) 90 else 0).toByte() })
    }

    @Test fun knowsWhereASongIsFull() {
        val p = SongParts.of(song(128f, listOf(40, 170, 60, 180, 175, 40)))
        assertEquals("on a phrase", 0f, ((p.drop - 100f) / 15_000f).let { abs(it - Math.round(it)) }, 0.01f)
        val zero = Math.round((p.drop - 100f) / 15_000f)
        val energies = (0..5).map { p.phrase(it - zero)!!.energy }
        assertTrue("$energies", energies[1] > energies[2] + 0.3f && energies[3] > 0.9f && energies[5] < 0.5f)
        assertTrue(p.steady)
    }

    @Test fun leavesWhereTheSongGetsQuieter() {
        val p = SongParts.of(song(120f, listOf(40, 180, 180, 180, 60, 180, 180, 180, 60)))
        val zero = Math.round((p.drop - 100f) / 16_000f)
        val out = p.end((4 - zero) * 16_000L + 16_000, 9 * 16_000L, 8_000)
        assertEquals(100f + 4 * 16_000, out.toFloat(), 600f)
    }

    @Test fun doesNotTrustBeatsThatAreSomewhereElse() {
        assertFalse(SongParts.of(song(120f, listOf(40, 170, 170, 170), drums = 180f)).steady)
        val flat = TrackInfo(120f, 100f, ByteArray(5_000) { 120 }, ByteArray(5_000) { 50 })
        assertFalse(SongParts.of(flat).steady)
    }

    @Test fun effectiveMixBeatsClampsSlowShortSetsGracefully() {
        // 63 BPM (952 ms/beat) during a 1 min (60_000 ms) set: 64 beats = 60.9s (>38%), steps down 64 -> 32 -> 16.
        assertEquals(16, SongParts.effectiveMixBeats(64, 60_000f / 63f, 60_000L))
        // 63 BPM during a 2 min (110_000 ms) set: 32 beats = 30.5s (<= 41.8s), so 64 -> 32.
        assertEquals(32, SongParts.effectiveMixBeats(64, 60_000f / 63f, 110_000L))
        // 128 BPM (468.75 ms/beat) during a 2 min set: 64 beats = 30s (<= 41.8s), keeps full 64.
        assertEquals(64, SongParts.effectiveMixBeats(64, 60_000f / 128f, 110_000L))
        // 8 beats is never clamped lower.
        assertEquals(8, SongParts.effectiveMixBeats(8, 60_000f / 60f, 15_000L))
    }

    @Test fun songPickingPrefersHarmonicMatchesAndEnforcesArtistCooldown() {
        val brainStepHarmonic = com.klipzu.app.dj.DjBrain.step(
            tempo = 0.04f, keyFits = true, style = 0f, sameArtist = false, lift = 0f, wantLift = true, keyCompat = 1, camelotDist = 1, artistRecency = 0
        )
        val brainStepClash = com.klipzu.app.dj.DjBrain.step(
            tempo = 0.00f, keyFits = false, style = 0f, sameArtist = false, lift = 0f, wantLift = true, keyCompat = 3, camelotDist = 5, artistRecency = 0
        )
        assertTrue("8A->9A at +4% BPM ($brainStepHarmonic) must beat harsh 8A->3A clash ($brainStepClash)", brainStepHarmonic < brainStepClash)

        val freshArtist = com.klipzu.app.dj.DjBrain.step(
            tempo = 0.03f, keyFits = true, style = 0f, sameArtist = false, lift = 0f, wantLift = true, keyCompat = 1, camelotDist = 1, artistRecency = 0
        )
        val backToBackArtist = com.klipzu.app.dj.DjBrain.step(
            tempo = 0.00f, keyFits = true, style = 0f, sameArtist = true, lift = 0f, wantLift = true, keyCompat = 0, camelotDist = 0, artistRecency = 1
        )
        val twoTracksAgoArtist = com.klipzu.app.dj.DjBrain.step(
            tempo = 0.00f, keyFits = true, style = 0f, sameArtist = false, lift = 0f, wantLift = true, keyCompat = 0, camelotDist = 0, artistRecency = 2
        )
        assertTrue("fresh artist must beat back-to-back repeat", freshArtist < backToBackArtist)
        assertTrue("fresh artist must beat 2-track-ago repeat", freshArtist < twoTracksAgoArtist)
    }

    @Test fun funnyEffectsAreStrictlySeparatedAndCooldownGuarded() {
        val allShouts = com.klipzu.app.dj.DjStyle.entries.flatMap { it.shouts }.toSet()
        val overlap = com.klipzu.app.dj.DjBrain.funny.toSet().intersect(allShouts)
        assertTrue("Funny pads must never overlap club shouts (overlap=$overlap)", overlap.isEmpty())

        val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(123)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        var now = 100_000L
        for (i in 0 until 200) {
            now += 60_000L
            val s = brain.shout(com.klipzu.app.dj.DjStyle.HIP_HOP, now, jokes = false, drop = true, beatMs = 500f)
            if (s != null) assertFalse("jokes=false must never fire funny pad $s", s in com.klipzu.app.dj.DjBrain.funny)
            val tr = brain.transitionPads(com.klipzu.app.dj.DjStyle.EDM, com.klipzu.app.dj.Mix.BUILD, now, jokes = false, beatMs = 500f)
            if (tr.dropImpact != null) assertFalse("jokes=false transition must never fire funny pad", tr.dropImpact in com.klipzu.app.dj.DjBrain.funny)
        }

        // Verify 16-bar (64 * 500 ms = 32_000 ms) cooldown blocks back-to-back mid-song shouts.
        val brain2 = com.klipzu.app.dj.DjBrain(kotlin.random.Random(1)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        var firstFiredAt = -1L
        for (t in 100_000L..500_000L step 40_000L) {
            if (brain2.shout(com.klipzu.app.dj.DjStyle.EDM, t, jokes = false, drop = true, beatMs = 500f) != null) {
                firstFiredAt = t; break
            }
        }
        assertTrue("shout should fire eventually", firstFiredAt > 0L)
        // Immediately 10 seconds later (< 16 bars = 32 s), shout MUST be blocked by cooldown.
        assertEquals(null, brain2.shout(com.klipzu.app.dj.DjStyle.EDM, firstFiredAt + 10_000L, jokes = false, drop = true, beatMs = 500f))
    }

    @Test fun vocalPocketsGateAggressiveFillsAndDrumKitSynthesizesProStems() {
        val vocalPhrases = listOf(
            SongParts.Phrase(energy = 0.85f, bass = 0.70f, steady = true, midRatio = 0.80f),
            SongParts.Phrase(energy = 0.85f, bass = 0.70f, steady = true, midRatio = 0.80f),
        )
        val vocalParts = SongParts(0f, 500f, before = 0, phrases = vocalPhrases)
        val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(7)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        // Mid-phrase fills must stay off over active lead vocals.
        for (i in 0 until 20) {
            assertEquals(null, brain.fill(vocalParts, 0, com.klipzu.app.dj.DjStyle.EDM))
        }
        // DrumKit pro synthesis produces finite, bounded snare, openHat, and crash + respects bass-share kick ducking.
        val kit = com.klipzu.app.dj.DrumKit.synth()
        assertTrue(kit.snare.isNotEmpty() && kit.snare.all { it.isFinite() && abs(it) <= 1f })
        assertTrue(kit.openHat.isNotEmpty() && kit.openHat.all { it.isFinite() && abs(it) <= 1f })
        assertTrue(kit.crash.isNotEmpty() && kit.crash.all { it.isFinite() && abs(it) <= 1f })
        val thinHits = kit.pattern(0f, 500f, 8, com.klipzu.app.dj.DjStyle.HOUSE, trackBassShare = 0.35f, includeCrash = true)
        val heavyHits = kit.pattern(0f, 500f, 8, com.klipzu.app.dj.DjStyle.HOUSE, trackBassShare = 0.95f, includeCrash = false)
        assertTrue("includeCrash adds Beat-1 crash", thinHits.any { it.pcm === kit.crash && it.at == 0f })
        val thinKick = thinHits.first { it.pcm === kit.kick }.gain
        val heavyKick = heavyHits.first { it.pcm === kit.kick }.gain
        assertTrue("bass-heavy track ducks layered kick ($heavyKick < $thinKick)", heavyKick < thinKick)
    }

    @Test fun aggressiveGrooveFiresShowstopperCombosAcapellaFlashAndMashupDrop() {
        // 63 BPM vocal-rich R&B track (e.g., SWV Weak): 20 eight-bar phrases.
        val beatMs = 60_000f / 63f
        val vocalPhrases = List(20) { i ->
            SongParts.Phrase(
                energy = if (i % 3 == 0) 0.88f else 0.78f,
                bass = 0.72f,
                steady = true,
                midRatio = if (i % 2 == 0) 0.78f else 0.64f,
                trackMedianMid = 0.65f,
            )
        }
        val parts = SongParts(0f, beatMs, before = 0, phrases = vocalPhrases)
        val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(19)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        val fired = ArrayList<Trick>()
        for (p in 0 until 19) {
            val idea = brain.idea(parts, p, com.klipzu.app.dj.DjStyle.RNB, p * 30_476L, jokes = false)
            if (idea != null) fired += idea.trick
        }
        assertTrue("Aggressive R&B should fire on >=65% of phrases (${fired.size}/19)", fired.size >= 12)
        assertTrue("Aggressive vocal-rich R&B should trigger ACAPELLA_FLASH ($fired)", Trick.ACAPELLA_FLASH in fired)
        // Verify 2-deep variety: no consecutive identical tricks.
        for (i in 1 until fired.size) {
            assertFalse("No back-to-back duplicate trick at $i: ${fired[i]}", fired[i] == fired[i - 1])
        }

        // Verify showstopper transition playbooks (including MASHUP_DROP, never plain BLEND) & 2-deep variety.
        val mixes = (0 until 30).map { brain.mix(com.klipzu.app.dj.DjStyle.RNB, com.klipzu.app.dj.DjStyle.RNB, together = true, keysFit = true) }
        assertTrue("Aggressive GROOVE must use MASHUP_DROP ($mixes)", com.klipzu.app.dj.Mix.MASHUP_DROP in mixes)
        assertFalse("Aggressive GROOVE must not fall back to plain BLEND", com.klipzu.app.dj.Mix.BLEND in mixes)
        for (i in 1 until mixes.size) {
            assertFalse("No back-to-back duplicate mix playbook at $i: ${mixes[i]}", mixes[i] == mixes[i - 1])
        }

        // Verify CALM stays calm and SMOOTH stays smooth.
        val calmMixes = (0 until 20).map { brain.mix(com.klipzu.app.dj.DjStyle.JAZZ, com.klipzu.app.dj.DjStyle.JAZZ, together = true, keysFit = true) }
        assertTrue("CALM must stay gentle", calmMixes.all { it in listOf(com.klipzu.app.dj.Mix.BLEND, com.klipzu.app.dj.Mix.FILTER) })
        brain.energy = com.klipzu.app.dj.DjEnergy.SMOOTH
        val smoothMixes = (0 until 20).map { brain.mix(com.klipzu.app.dj.DjStyle.RNB, com.klipzu.app.dj.DjStyle.RNB, together = true, keysFit = true) }
        assertFalse("SMOOTH must never pick MASHUP_DROP", com.klipzu.app.dj.Mix.MASHUP_DROP in smoothMixes)

        // Verify Aggressive DrumKit presence boost & escalating snareBuild.
        val kit = com.klipzu.app.dj.DrumKit.synth()
        val politeKick = kit.pattern(0f, beatMs, 8, com.klipzu.app.dj.DjStyle.RNB, aggressive = false).first { it.pcm === kit.kick }.gain
        val aggKick = kit.pattern(0f, beatMs, 8, com.klipzu.app.dj.DjStyle.RNB, aggressive = true).first { it.pcm === kit.kick }.gain
        assertTrue("Aggressive DrumKit must be hotter ($aggKick > $politeKick)", aggKick > politeKick)
        val build = kit.snareBuild(0f, 500f, 8, com.klipzu.app.dj.DjStyle.EDM)
        assertTrue("snareBuild produces escalating hits before dead-stop", build.size >= 10 && build.all { it.at < 3_800f })
    }

    @Test fun timeCappedCooldownsKeepSlow63BpmHypedWhileBlockingStackingAndMemeLeaks() {
        val slowBeatMs = 60_000f / 63f // 952.38 ms/beat; 8 bars = 30.5s, capped to <= 20s in Aggressive.
        val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(11)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        var firstAt = -1L
        for (t in 100_000L..400_000L step 25_000L) {
            if (brain.shout(com.klipzu.app.dj.DjStyle.RNB, t, jokes = false, drop = true, beatMs = slowBeatMs) != null) {
                firstAt = t; break
            }
        }
        assertTrue("Aggressive slow R&B shout should fire", firstAt > 0L)
        // 10s later (< 20s cap): blocked.
        assertEquals(null, brain.shout(com.klipzu.app.dj.DjStyle.RNB, firstAt + 10_000L, jokes = false, drop = true, beatMs = slowBeatMs))
        // 21s later (> 20s cap even though 8 bars is 30.5s): allowed to fire again!
        var secondFired = false
        for (attempt in 0 until 20) {
            val s = brain.shout(com.klipzu.app.dj.DjStyle.RNB, firstAt + 21_000L + attempt * 100L, jokes = false, drop = true, beatMs = slowBeatMs)
            if (s != null) {
                assertFalse("jokes=false must never fire meme pad", s in com.klipzu.app.dj.DjBrain.funny)
                secondFired = true; break
            }
        }
        assertTrue("Time-capped 20s cooldown must allow 2nd hype accent on 63 BPM track", secondFired)

        // Every Aggressive CLUB/GROOVE transition gets exactly 1 build FX + 1 Beat-1 drop impact (never meme when jokes=false).
        for (style in listOf(com.klipzu.app.dj.DjStyle.EDM, com.klipzu.app.dj.DjStyle.RNB)) {
            val tr = brain.transitionPads(style, com.klipzu.app.dj.Mix.MASHUP_DROP, 600_000L, jokes = false, beatMs = slowBeatMs)
            assertTrue("$style Aggressive transition must include 1 build FX", tr.buildUp != null)
            assertTrue("$style Aggressive transition must include 1 Beat-1 drop impact", tr.dropImpact != null)
            assertFalse("$style jokes=false must never fire meme pad", tr.dropImpact in com.klipzu.app.dj.DjBrain.funny)
        }
    }
}
