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
        // 63 BPM vocal-rich R&B track with verified PRE_DROP (clean vocal into big Beat-1 drop) and INSTRUMENTAL_POCKETs.
        val beatMs = 60_000f / 63f
        val phrases = List(12) { i ->
            when {
                i % 3 == 0 -> SongParts.Phrase(energy = 0.62f, bass = 0.55f, steady = true, midRatio = 0.80f, trackMedianMid = 0.60f) // builds into PRE_DROP
                i % 3 == 1 -> SongParts.Phrase(energy = 0.94f, bass = 0.88f, steady = true, midRatio = 0.42f, trackMedianMid = 0.60f) // INSTRUMENTAL_POCKET drop
                else -> SongParts.Phrase(energy = 0.80f, bass = 0.72f, steady = true, midRatio = 0.40f, trackMedianMid = 0.60f)
            }
        }
        val parts = SongParts(0f, beatMs, before = 0, phrases = phrases, beatSure = 0.85f, phraseSure = 0.85f)
        val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(19)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        val fired = ArrayList<Trick>()
        for (p in 0 until 11) {
            val idea = brain.idea(parts, p, com.klipzu.app.dj.DjStyle.RNB, p * 35_000L, jokes = false)
            if (idea != null) fired += idea.trick
        }
        assertTrue("Aggressive R&B fires on verified events (${fired.size})", fired.size >= 6)
        // Verify ACAPELLA_FLASH is unlocked on verified PRE_DROP with clean vocal before Beat 1.
        val preDropTricks = (0 until 40).mapNotNull { seed ->
            com.klipzu.app.dj.DjBrain(kotlin.random.Random(seed)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
                .idea(parts, 0, com.klipzu.app.dj.DjStyle.RNB, 60_000L, jokes = false)?.trick
        }.toSet()
        assertTrue("Verified PRE_DROP with vocal should trigger ACAPELLA_FLASH ($preDropTricks)", Trick.ACAPELLA_FLASH in preDropTricks)
        // Verify 2-deep variety: no consecutive identical tricks.
        for (i in 1 until fired.size) {
            assertFalse("No back-to-back duplicate trick at $i: ${fired[i]}", fired[i] == fired[i - 1])
        }

        // Verify showstopper transition playbooks (including strictly 5-gated MASHUP_DROP, never plain BLEND) & 2-deep variety.
        val mashupCtx = com.klipzu.app.dj.DjBrain.TransitionContext(
            from = com.klipzu.app.dj.DjStyle.RNB, to = com.klipzu.app.dj.DjStyle.RNB,
            beatSureA = 0.85f, beatSureB = 0.85f, phraseSureA = 0.80f, phraseSureB = 0.80f,
            bpmDelta = 0.02f, keyCompat = 1, deckAVocal = true, deckBVocal = false, phaseLocked = true, together = true,
        )
        val mixes = (0 until 30).map { brain.mix(mashupCtx) }
        assertTrue("Aggressive GROOVE with all 5 gates passing must use MASHUP_DROP ($mixes)", com.klipzu.app.dj.Mix.MASHUP_DROP in mixes)
        assertFalse("Aggressive GROOVE must not fall back to plain BLEND", com.klipzu.app.dj.Mix.BLEND in mixes)
        for (i in 1 until mixes.size) {
            assertFalse("No back-to-back duplicate mix playbook at $i: ${mixes[i]}", mixes[i] == mixes[i - 1])
        }

        // Verify CALM stays calm and SMOOTH stays smooth.
        val calmMixes = (0 until 20).map { brain.mix(com.klipzu.app.dj.DjStyle.JAZZ, com.klipzu.app.dj.DjStyle.JAZZ, together = true, keysFit = true) }
        assertTrue("CALM must stay gentle", calmMixes.all { it in listOf(com.klipzu.app.dj.Mix.BLEND, com.klipzu.app.dj.Mix.FILTER) })
        brain.energy = com.klipzu.app.dj.DjEnergy.SMOOTH
        val smoothMixes = (0 until 20).map { brain.mix(mashupCtx) }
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

    @Test fun wordCatchEchoCapturesBeat3To35AndRingsIntoBeat4Breath() {
        // 1. Mix.WORD_ECHO_OUT: 8-beat transition -> left=2.0 (Beat 3.0) feeds echo cleanly without ringOut cut;
        //    left=1.0 (Beat 4 breath) drops dry vocal/beat cleanly (cut >= 0.8, ringOut = true) so last word rings out.
        val catchRide = com.klipzu.app.dj.Mix.WORD_ECHO_OUT.old(6.0f, 8f) // left = 2.0 beats (Beat 3.0)
        assertTrue("WORD_ECHO_OUT opens echo send on Beat 3 (${catchRide.echo})", catchRide.echo >= 0.65f)
        assertFalse("WORD_ECHO_OUT keeps input open while catching final word", catchRide.ringOut)
        assertTrue("WORD_ECHO_OUT keeps dry word audible while feeding delay", catchRide.cut < 0.25f)

        val breathRide = com.klipzu.app.dj.Mix.WORD_ECHO_OUT.old(7.0f, 8f) // left = 1.0 beat (Beat 4 breath)
        assertTrue("WORD_ECHO_OUT rings out cleanly on Beat 4 breath", breathRide.ringOut && breathRide.cut >= 0.80f && breathRide.echo >= 0.65f)

        // 2. Trick.DUB_ECHO: feeds on Beat 3.0-3.5 (left=1.5), rings out on Beat 4 breath (left=0.4).
        val dubCatch = Trick.DUB_ECHO.ride(30.5f) // left = 1.5 beats
        assertTrue("DUB_ECHO feeds delay on Beat 3-3.5 (${dubCatch.echo})", dubCatch.echo >= 0.50f && !dubCatch.ringOut)
        val dubBreath = Trick.DUB_ECHO.ride(31.6f) // left = 0.4 beats
        assertTrue("DUB_ECHO rings out cleanly on Beat 4 breath (${dubBreath.echo})", dubBreath.ringOut && dubBreath.echo >= 0.50f)

        // 3. vocalDropWindow is strictly bounded to ±8 beats even on nonstop vocals.
        val beat = 500f
        val nonstopVocals = FloatArray(200) { 0.85f }
        val parts = SongParts(0f, beat, halfBeatVocals = nonstopVocals, firstBeatMs = 0f)
        val target = 32_000f
        val snapped = parts.vocalDropWindow(target, maxDeltaBeats = 8)
        assertTrue("vocalDropWindow must stay within ±8 beats (snapped=$snapped vs target=$target)", abs(snapped - target) <= 8f * beat + 1f)
    }

    @Test fun midVocalBlocksAbrasiveTricksInAllThreeModes() {
        val beat = 500f
        // Continuous high vocal energy across the entire phrase including Beat 4 -> MusicalEvent.MID_VOCAL.
        val continuousVocals = FloatArray(128) { 0.85f }
        val phrases = listOf(
            SongParts.Phrase(energy = 0.82f, bass = 0.75f, steady = true, midRatio = 0.82f, trackMedianMid = 0.55f),
            SongParts.Phrase(energy = 0.84f, bass = 0.76f, steady = true, midRatio = 0.82f, trackMedianMid = 0.55f),
        )
        val parts = SongParts(0f, beat, before = 0, phrases = phrases, beatSure = 0.90f, phraseSure = 0.90f, halfBeatVocals = continuousVocals, firstBeatMs = 0f)
        assertEquals(com.klipzu.app.dj.MusicalEvent.MID_VOCAL, parts.eventAt(0))

        for (mode in com.klipzu.app.dj.DjEnergy.entries) {
            val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(7)).apply { energy = mode }
            for (attempt in 0 until 20) {
                val idea = brain.idea(parts, 0, com.klipzu.app.dj.DjStyle.HIP_HOP, 100_000L + attempt * 60_000L, jokes = true)
                assertEquals("$mode must block tricks on MID_VOCAL", null, idea)
                assertEquals("MID_VOCAL", brain.lastTrace?.skipReason)
                assertEquals("$mode must block fills on MID_VOCAL", null, brain.fill(parts, 0, com.klipzu.app.dj.DjStyle.HIP_HOP, 100_000L + attempt * 60_000L))
            }
        }
    }

    @Test fun preDropGatesBuildSweepAndAcapellaFlashWithZeroFakeDropsOnFlatAudio() {
        val beat = 500f
        // Flat, low-bass steady phrases -> MusicalEvent.NONE (zero fake drops in all 3 modes).
        val flatPhrases = listOf(
            SongParts.Phrase(energy = 0.65f, bass = 0.30f, steady = true, midRatio = 0.30f),
            SongParts.Phrase(energy = 0.66f, bass = 0.31f, steady = true, midRatio = 0.30f),
        )
        val flatParts = SongParts(0f, beat, before = 0, phrases = flatPhrases, beatSure = 0.90f, phraseSure = 0.90f)
        assertEquals(com.klipzu.app.dj.MusicalEvent.NONE, flatParts.eventAt(0))
        for (mode in com.klipzu.app.dj.DjEnergy.entries) {
            val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(3)).apply { energy = mode }
            assertEquals("$mode must do nothing on flat NONE phrase", null, brain.idea(flatParts, 0, com.klipzu.app.dj.DjStyle.EDM, 100_000L, jokes = false))
            assertEquals("NO_MUSICAL_EVENT", brain.lastTrace?.skipReason)
        }

        // Verified PRE_DROP (>= +20% energy + bass lift): unlocks BUILD/SWEEP/ACAPELLA_FLASH in Skilled & Aggressive, stays pure in Smooth.
        val dropPhrases = listOf(
            SongParts.Phrase(energy = 0.55f, bass = 0.45f, steady = true, midRatio = 0.78f, trackMedianMid = 0.55f),
            SongParts.Phrase(energy = 0.92f, bass = 0.88f, steady = true, midRatio = 0.40f, trackMedianMid = 0.55f),
        )
        val dropParts = SongParts(0f, beat, before = 0, phrases = dropPhrases, beatSure = 0.90f, phraseSure = 0.90f)
        assertEquals(com.klipzu.app.dj.MusicalEvent.PRE_DROP, dropParts.eventAt(0))

        val smoothBrain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(1)).apply { energy = com.klipzu.app.dj.DjEnergy.SMOOTH }
        assertEquals("Smooth stays pure even on PRE_DROP", null, smoothBrain.idea(dropParts, 0, com.klipzu.app.dj.DjStyle.EDM, 100_000L, jokes = false))

        val aggTricks = (0 until 30).mapNotNull { seed ->
            com.klipzu.app.dj.DjBrain(kotlin.random.Random(seed)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
                .idea(dropParts, 0, com.klipzu.app.dj.DjStyle.EDM, 100_000L, jokes = false)?.trick
        }.toSet()
        assertTrue("Aggressive PRE_DROP unlocks RISE/SWEEP/ACAPELLA_FLASH ($aggTricks)", Trick.RISE in aggTricks && Trick.ACAPELLA_FLASH in aggTricks)
    }

    @Test fun strictFiveGateMashupAndSmoothFallbackOnMismatchOrLowBeatSure() {
        val base = com.klipzu.app.dj.DjBrain.TransitionContext(
            from = com.klipzu.app.dj.DjStyle.HIP_HOP, to = com.klipzu.app.dj.DjStyle.EDM,
            beatSureA = 0.85f, beatSureB = 0.85f, phraseSureA = 0.80f, phraseSureB = 0.80f,
            bpmDelta = 0.02f, isHalfDouble = false, keyCompat = 1, deckAVocal = true, deckBVocal = false, phaseLocked = true, together = true,
        )
        // Failing ANY single one of the 5 gates must block MASHUP_DROP!
        val blockedCases = listOf(
            "low beatSure" to base.copy(beatSureA = 0.50f),
            "key clash" to base.copy(keyCompat = 3),
            "bpm gap > 5%" to base.copy(bpmDelta = 0.055f),
            "both decks vocal" to base.copy(deckBVocal = true),
            "not phase locked" to base.copy(phaseLocked = false),
        )
        for ((label, ctx) in blockedCases) {
            val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(5)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
            val picks = (0 until 30).map { brain.mix(ctx) }
            assertFalse("MASHUP_DROP must be blocked when $label ($picks)", com.klipzu.app.dj.Mix.MASHUP_DROP in picks)
        }

        // Low beatSure (< 0.55) falls back strictly to WORD_ECHO_OUT / WASH_OUT in ALL 3 modes.
        val lowSureCtx = base.copy(beatSureB = 0.35f)
        for (mode in com.klipzu.app.dj.DjEnergy.entries) {
            val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(9)).apply { energy = mode }
            val picks = (0 until 20).map { brain.mix(lowSureCtx) }
            assertTrue("$mode low beatSure must use WORD_ECHO_OUT/WASH_OUT ($picks)", picks.all { it == com.klipzu.app.dj.Mix.WORD_ECHO_OUT || it == com.klipzu.app.dj.Mix.WASH_OUT })
            assertTrue("trace records LOW_BEAT_CONFIDENCE", brain.lastTransitionTrace.contains("LOW_BEAT_CONFIDENCE"))
        }

        // Large BPM gap (> 6%) never forces beatmatched BLEND/MASHUP_DROP/SCRATCH.
        val bpmGapCtx = base.copy(bpmDelta = 0.14f, together = false)
        for (mode in com.klipzu.app.dj.DjEnergy.entries) {
            val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(9)).apply { energy = mode }
            val picks = (0 until 20).map { brain.mix(bpmGapCtx) }
            assertTrue("$mode BPM gap must not clash beats ($picks)", picks.none { it == com.klipzu.app.dj.Mix.BLEND || it == com.klipzu.app.dj.Mix.MASHUP_DROP || it == com.klipzu.app.dj.Mix.SCRATCH })
            assertTrue("trace records BPM_GAP", brain.lastTransitionTrace.contains("BPM_GAP"))
        }
    }

    @Test fun threeModesHaveDistinctDisciplinedPersonalities() {
        val beat = 500f
        // Construct a track with VOCAL_END (Beats 1-3 singing, Beat 4 breath) on phrase 0 and INSTRUMENTAL_POCKET on phrase 1.
        val vocals = FloatArray(128) { idx ->
            when {
                idx in 56..61 -> 0.85f // Beats 1-3 of bar 8 of phrase 0
                idx in 62..63 -> 0.12f // Beat 4 breath of phrase 0 -> VOCAL_END!
                else -> 0.10f
            }
        }
        val phrases = listOf(
            SongParts.Phrase(energy = 0.80f, bass = 0.72f, steady = true, midRatio = 0.55f),
            SongParts.Phrase(energy = 0.82f, bass = 0.75f, steady = true, midRatio = 0.20f),
            SongParts.Phrase(energy = 0.82f, bass = 0.75f, steady = true, midRatio = 0.20f),
        )
        val parts = SongParts(0f, beat, before = 0, phrases = phrases, beatSure = 0.90f, phraseSure = 0.90f, halfBeatVocals = vocals, firstBeatMs = 0f)
        assertEquals(com.klipzu.app.dj.MusicalEvent.VOCAL_END, parts.eventAt(0))
        assertEquals(com.klipzu.app.dj.MusicalEvent.INSTRUMENTAL_POCKET, parts.eventAt(1))

        // Smooth: subtle ECHO on VOCAL_END, ZERO tricks on INSTRUMENTAL_POCKET.
        val smooth = com.klipzu.app.dj.DjBrain(kotlin.random.Random(1)).apply { energy = com.klipzu.app.dj.DjEnergy.SMOOTH }
        assertEquals(Trick.ECHO, smooth.idea(parts, 0, com.klipzu.app.dj.DjStyle.HIP_HOP, 100_000L, jokes = false)?.trick)
        assertEquals(null, smooth.idea(parts, 1, com.klipzu.app.dj.DjStyle.HIP_HOP, 200_000L, jokes = false))

        // Skilled: DUB_ECHO on VOCAL_END, clean pocket trick (no scratch/stutter) on INSTRUMENTAL_POCKET, no Beat-1 horn clutter.
        val skilled = com.klipzu.app.dj.DjBrain(kotlin.random.Random(1)).apply { energy = com.klipzu.app.dj.DjEnergy.SKILLED }
        assertEquals(Trick.DUB_ECHO, skilled.idea(parts, 0, com.klipzu.app.dj.DjStyle.HIP_HOP, 100_000L, jokes = false)?.trick)
        val skilledPocket = skilled.idea(parts, 1, com.klipzu.app.dj.DjStyle.HIP_HOP, 200_000L, jokes = false)?.trick
        assertTrue("Skilled pocket trick is clean ($skilledPocket)", skilledPocket in listOf(Trick.DUB_ECHO, Trick.DRUMS, Trick.REPLAY))
        assertEquals(null, skilled.transitionPads(com.klipzu.app.dj.DjStyle.HIP_HOP, com.klipzu.app.dj.Mix.BLEND, 200_000L, jokes = false).dropImpact)

        // Aggressive: DUB_ECHO on VOCAL_END, battle-DJ tricks on INSTRUMENTAL_POCKET, 1 build + 1 impact on transitions.
        val agg = com.klipzu.app.dj.DjBrain(kotlin.random.Random(1)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        assertEquals(Trick.DUB_ECHO, agg.idea(parts, 0, com.klipzu.app.dj.DjStyle.HIP_HOP, 100_000L, jokes = false)?.trick)
        val aggPocket = agg.idea(parts, 1, com.klipzu.app.dj.DjStyle.HIP_HOP, 200_000L, jokes = false)?.trick
        assertTrue("Aggressive pocket unlocks battle tricks ($aggPocket)", aggPocket in listOf(Trick.SCRATCH, Trick.CUTS, Trick.JUGGLE, Trick.STUTTER, Trick.DRUMS, Trick.REVERSE, Trick.GATE))
        val aggTr = agg.transitionPads(com.klipzu.app.dj.DjStyle.HIP_HOP, com.klipzu.app.dj.Mix.BUILD, 250_000L, jokes = false)
        assertTrue("Aggressive transition has 1 build + 1 impact", aggTr.buildUp != null && aggTr.dropImpact != null)
    }

    @Test fun brickWalledLoudPartyTrackFires2To3VocalSafeMovesInAggressive1MinSet() {
        // Models Pump It (~153.6 BPM): brick-walled flat max loudness + continuous dense mid-range guitars/vocals.
        val beatMs = 60_000f / 153.6f
        val phrases = List(8) {
            SongParts.Phrase(energy = 0.94f, bass = 0.88f, steady = true, midRatio = 0.86f, trackMedianMid = 0.85f)
        }
        val nonstopMids = FloatArray(512) { 0.88f }
        val parts = SongParts(
            drop = 4_000f, beat = beatMs, before = 0, phrases = phrases,
            beatSure = 0.85f, phraseSure = 0.80f, halfBeatVocals = nonstopMids, firstBeatMs = 0f,
        )
        val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(42)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        val script = brain.buildScript(parts, com.klipzu.app.dj.DjStyle.PARTY, mixInMs = 4_000f, mixOutMs = 64_000f, mode = com.klipzu.app.dj.DjEnergy.AGGRESSIVE, jokes = false)

        assertTrue("Brick-walled 1-min Aggressive set must schedule 2-3 distinct moves (got ${script.moves.size}: ${script.moves.map { it.trick }})", script.moves.size in 2..3)
        assertTrue("All moves on continuous MID_VOCAL track must be Class A VOCAL_SAFE", script.moves.all { it.safetyClass == Trick.SafetyClass.VOCAL_SAFE })
        val forbidden = setOf(Trick.SCRATCH, Trick.CUTS, Trick.JUGGLE, Trick.STUTTER, Trick.STOP)
        assertTrue("Zero Class B vocal-chopping moves allowed during MID_VOCAL", script.moves.none { it.trick in forbidden })
        for (i in 1 until script.moves.size) {
            assertFalse("Zero back-to-back duplicate moves (${script.moves.map { it.trick }})", script.moves[i].trick == script.moves[i - 1].trick)
        }

        // Verify 3-mode separation on the exact same track:
        val smoothScript = brain.buildScript(parts, com.klipzu.app.dj.DjStyle.PARTY, 4_000f, 64_000f, com.klipzu.app.dj.DjEnergy.SMOOTH, jokes = false)
        val skilledScript = brain.buildScript(parts, com.klipzu.app.dj.DjStyle.PARTY, 4_000f, 64_000f, com.klipzu.app.dj.DjEnergy.SKILLED, jokes = false)
        assertTrue("Smooth fires 0 abrasive mid-song tricks", smoothScript.moves.isEmpty())
        assertEquals("Skilled fires 1 standout musical move in 1 min", 1, skilledScript.moves.size)
        assertTrue("Aggressive fires more moves than Skilled (${script.moves.size} > ${skilledScript.moves.size})", script.moves.size > skilledScript.moves.size)
    }

    @Test fun sixConsecutiveOpenFormatJumpsRotateWithoutBackToBackRepeats() {
        val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(77)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        // Mix of big BPM/key jumps (e.g. 77 BPM 12B -> 103 BPM 2A) and moderate 10% Key-Lock bridge jumps.
        val pairs = listOf(
            com.klipzu.app.dj.DjBrain.TransitionContext(com.klipzu.app.dj.DjStyle.PARTY, com.klipzu.app.dj.DjStyle.HIP_HOP, bpmDelta = 0.34f, keyCompat = 3, together = false, keyLock = true),
            com.klipzu.app.dj.DjBrain.TransitionContext(com.klipzu.app.dj.DjStyle.HIP_HOP, com.klipzu.app.dj.DjStyle.EDM, bpmDelta = 0.10f, keyCompat = 1, together = false, keyLock = true),
            com.klipzu.app.dj.DjBrain.TransitionContext(com.klipzu.app.dj.DjStyle.EDM, com.klipzu.app.dj.DjStyle.RNB, bpmDelta = 0.25f, keyCompat = 3, together = false, keyLock = true),
            com.klipzu.app.dj.DjBrain.TransitionContext(com.klipzu.app.dj.DjStyle.RNB, com.klipzu.app.dj.DjStyle.POP, bpmDelta = 0.09f, keyCompat = 1, together = false, keyLock = true),
            com.klipzu.app.dj.DjBrain.TransitionContext(com.klipzu.app.dj.DjStyle.POP, com.klipzu.app.dj.DjStyle.BUDOTS, bpmDelta = 0.28f, keyCompat = 3, together = false, keyLock = true),
            com.klipzu.app.dj.DjBrain.TransitionContext(com.klipzu.app.dj.DjStyle.BUDOTS, com.klipzu.app.dj.DjStyle.HOUSE, bpmDelta = 0.12f, keyCompat = 1, together = false, keyLock = true),
        )
        val chosen = pairs.map { brain.mix(it) }
        for (i in 1 until chosen.size) {
            assertFalse("No back-to-back repeat in Bank B rotation at $i: $chosen", chosen[i] == chosen[i - 1])
        }
        assertTrue("6 open-format jumps must rotate >= 4 distinct Bank B playbooks (got ${chosen.toSet()})", chosen.toSet().size >= 4)
        assertTrue("Trace logs OPEN_FORMAT bank", brain.lastTransitionTrace.contains("bank=OPEN_FORMAT"))

        // TEMPO_RAMP_BRIDGE must NEVER be chosen when keyLock == false.
        val noKeyLockCtx = com.klipzu.app.dj.DjBrain.TransitionContext(
            com.klipzu.app.dj.DjStyle.EDM, com.klipzu.app.dj.DjStyle.HOUSE, bpmDelta = 0.10f, keyCompat = 1, together = false, keyLock = false,
        )
        val noKeyLockPicks = (0 until 30).map { brain.mix(noKeyLockCtx) }
        assertFalse("TEMPO_RAMP_BRIDGE must be blocked when keyLock=false", com.klipzu.app.dj.Mix.TEMPO_RAMP_BRIDGE in noKeyLockPicks)
    }

    @Test fun setlistOptimizerBuildsHarmonicBpmStaircaseWith3TrackArtistCooldown() {
        val k8A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "8A" }
        val k9A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "9A" }
        val k10A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "10A" }
        val k3A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "3A" }

        val anchor = com.klipzu.app.dj.SetlistOptimizer.Item("Current", 120f, k8A, com.klipzu.app.dj.DjStyle.HOUSE, "ArtistA", 0.60f)
        val scrambled = listOf(
            com.klipzu.app.dj.SetlistOptimizer.Item("FarClash", 142f, k3A, com.klipzu.app.dj.DjStyle.EDM, "ArtistZ", 0.90f),
            com.klipzu.app.dj.SetlistOptimizer.Item("SameArtistRepeat", 121f, k8A, com.klipzu.app.dj.DjStyle.HOUSE, "ArtistA", 0.62f),
            com.klipzu.app.dj.SetlistOptimizer.Item("Step1", 122f, k9A, com.klipzu.app.dj.DjStyle.HOUSE, "ArtistB", 0.66f),
            com.klipzu.app.dj.SetlistOptimizer.Item("Step2", 126f, k10A, com.klipzu.app.dj.DjStyle.HOUSE, "ArtistC", 0.72f),
            com.klipzu.app.dj.SetlistOptimizer.Item("Step3", 132f, k10A, com.klipzu.app.dj.DjStyle.EDM, "ArtistD", 0.78f),
        )
        val ordered = com.klipzu.app.dj.SetlistOptimizer.order(anchor, scrambled, recentArtists = listOf("ArtistA"), playedCount = 0)
        assertEquals("First pick must be harmonic Step1 (avoiding SameArtistRepeat & FarClash)", "Step1", ordered[0])
        assertEquals("Second pick must continue BPM/Camelot staircase to Step2", "Step2", ordered[1])
        assertTrue("SameArtistRepeat must be pushed back by artist cooldown ($ordered)", ordered.indexOf("SameArtistRepeat") >= 2)
    }

    @Test fun funnyEffectsOffProducesZeroMemePadsAcross500AggressiveIterations() {
        val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(500)).apply { energy = com.klipzu.app.dj.DjEnergy.AGGRESSIVE }
        val phrases = List(8) { SongParts.Phrase(energy = 0.85f, bass = 0.78f, steady = true, midRatio = 0.30f) }
        val parts = SongParts(0f, 500f, 0, phrases, beatSure = 0.90f, phraseSure = 0.90f)
        var now = 0L
        for (i in 0 until 500) {
            now += 35_000L
            val s = brain.shout(com.klipzu.app.dj.DjStyle.BUDOTS, now, jokes = false, drop = true, beatMs = 500f)
            if (s != null) assertFalse("Iteration $i leaked meme pad $s", s in com.klipzu.app.dj.DjBrain.funny)
            val tr = brain.transitionPads(com.klipzu.app.dj.DjStyle.HIP_HOP, com.klipzu.app.dj.Mix.LOOP_ROLL_DROP, now, jokes = false, beatMs = 500f)
            if (tr.dropImpact != null) assertFalse("Iteration $i transition leaked meme pad ${tr.dropImpact}", tr.dropImpact in com.klipzu.app.dj.DjBrain.funny)
            val sc = brain.buildScript(parts, com.klipzu.app.dj.DjStyle.EDM, 0f, 60_000f, com.klipzu.app.dj.DjEnergy.AGGRESSIVE, jokes = false)
            for (m in sc.moves) {
                if (m.shout != null) assertFalse("Iteration $i script leaked meme pad ${m.shout}", m.shout in com.klipzu.app.dj.DjBrain.funny)
            }
        }
    }

    @Test fun crossSessionRnbFreshnessRotatesSubSeedsOpenersAndSkips6hPlayed() {
        val dir = kotlin.io.path.createTempDirectory("klipzu-dj-history").toFile()
        try {
            val file = java.io.File(dir, "play_history.json")
            var now = 1_700_000_000_000L
            val seeds = com.klipzu.app.dj.DjVibes.subSeeds("R&B")
            assertTrue("R&B must have >= 5 distinct era/mood sub-seeds (got ${seeds.size})", seeds.size >= 5)
            assertEquals("All R&B sub-seeds must be distinct", seeds.size, seeds.map { it.lowercase() }.distinct().size)

            val pool = (1..18).map { i -> "R&B Track $i" to "Artist $i" }
            val sessionOpeners = ArrayList<String>()
            val sessionQueues = ArrayList<List<String>>()
            val seenSeeds = ArrayList<String>()

            // Simulate 3 separate app launches of "R&B" spaced 30 minutes apart.
            repeat(3) { session ->
                now += 30L * 60_000L
                val history = com.klipzu.app.dj.DjPlayHistory(file) { now }
                val idx = history.nextSeedIndex("R&B", seeds.size)
                seenSeeds += seeds[idx]

                val fresh = pool.filter { (t, a) -> !history.isHardSkipped(t, a, nowMs = now) && !history.isLastOpener("R&B", t, a) }
                assertTrue("Session $session must have fresh unplayed candidates", fresh.size >= 5)
                val chosen = fresh.take(5)
                val opener = chosen.first()
                history.recordOpener("R&B", opener.first, opener.second)
                chosen.forEachIndexed { i, (t, a) ->
                    history.recordPlayed(t, a, "id-$t", vibeKey = "R&B", isOpener = i == 0, nowMs = now)
                }
                sessionOpeners += opener.first
                sessionQueues += chosen.map { it.first }
            }

            assertEquals("3 consecutive R&B sessions must rotate 3 distinct sub-seeds", 3, seenSeeds.distinct().size)
            assertEquals("3 consecutive R&B sessions must start with 3 distinct openers", 3, sessionOpeners.distinct().size)
            val allPicked = sessionQueues.flatten()
            assertEquals("Zero tracks repeated across 3 sessions within 6h cooldown", allPicked.size, allPicked.distinct().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun canonicalTitleNormalizationDeduplicatesYoutubeAndSoundcloudUploads() {
        val k1 = com.klipzu.app.dj.DjPlayHistory.canonicalKey("Weak (Official Music Video) [HD]", "SWV - Topic")
        val k2 = com.klipzu.app.dj.DjPlayHistory.canonicalKey("SWV - Weak (Lyrics) [4K Remastered]", null)
        val k3 = com.klipzu.app.dj.DjPlayHistory.canonicalKey("Weak (Official Audio)", "SWV")
        assertEquals("Topic upload must match Lyrics upload", k1, k2)
        assertEquals("Official Video must match Official Audio", k1, k3)

        var now = 1_700_000_000_000L
        val history = com.klipzu.app.dj.DjPlayHistory(null) { now }
        history.recordPlayed("Weak (Official Video) [HD]", "SWV - Topic", "yt-1", vibeKey = "R&B", nowMs = now)
        assertTrue("Alternate upload within 6h must be hard-skipped", history.isHardSkipped("SWV - Weak (Lyrics)", null, "yt-2", nowMs = now + 2 * 3_600_000L))
        assertEquals("Between 6h and 48h must apply +0.55f penalty", 0.55f, history.recencyPenalty("Weak (Official Audio)", "SWV", "sc-9", nowMs = now + 12 * 3_600_000L), 0.001f)
        assertEquals("Between 48h and 7d must apply +0.25f penalty", 0.25f, history.recencyPenalty("Weak", "SWV", "sc-9", nowMs = now + 72 * 3_600_000L), 0.001f)
        assertEquals("After 7d penalty must return to 0f", 0f, history.recencyPenalty("Weak", "SWV", "sc-9", nowMs = now + 8 * 24 * 3_600_000L), 0.001f)
    }

    @Test fun setlistOptimizerRecencyPenaltyPreservesHarmonicFlowAnd3TrackArtistCooldown() {
        val k8A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "8A" }
        val k9A = (0..23).first { com.klipzu.app.dj.DjKey.name(it) == "9A" }
        val anchor = com.klipzu.app.dj.SetlistOptimizer.Item("Now", 120f, k8A, com.klipzu.app.dj.DjStyle.HOUSE, "ArtistA", 0.65f)
        val candidates = listOf(
            com.klipzu.app.dj.SetlistOptimizer.Item("Recent48h", 120f, k8A, com.klipzu.app.dj.DjStyle.HOUSE, "ArtistB", 0.68f, recencyPenalty = 0.55f),
            com.klipzu.app.dj.SetlistOptimizer.Item("FreshHarmonic", 122f, k9A, com.klipzu.app.dj.DjStyle.HOUSE, "ArtistC", 0.70f, recencyPenalty = 0f),
            com.klipzu.app.dj.SetlistOptimizer.Item("SameArtistFresh", 121f, k8A, com.klipzu.app.dj.DjStyle.HOUSE, "ArtistA", 0.66f, recencyPenalty = 0f),
            com.klipzu.app.dj.SetlistOptimizer.Item("Older7d", 123f, k9A, com.klipzu.app.dj.DjStyle.HOUSE, "ArtistD", 0.72f, recencyPenalty = 0.25f),
        )
        val ordered = com.klipzu.app.dj.SetlistOptimizer.order(anchor, candidates, recentArtists = listOf("ArtistA"), playedCount = 0)
        assertEquals("Fresh harmonic track must beat 48h-penalized and same-artist tracks", "FreshHarmonic", ordered[0])
        assertTrue("7d-old track must beat 48h-recent track ($ordered)", ordered.indexOf("Older7d") < ordered.indexOf("Recent48h"))
        assertTrue("Same-artist track must stay pushed back by cooldown ($ordered)", ordered.indexOf("SameArtistFresh") >= 2)
    }

    @Test fun songPartsMixInForCuesHookOnShortSetAndRhythmicStartOnWholeSong() {
        // 120 BPM (500ms beat, 2000ms bar): 4 bars dead silent intro, 12 bars light groove, drop at bar 20.
        val bars = FloatArray(48) { b ->
            when {
                b < 4 -> 0.04f
                b < 20 -> 0.55f
                else -> 0.92f
            }
        }
        val barBass = FloatArray(48) { b ->
            when {
                b < 4 -> 0.02f
                b < 20 -> 0.50f
                else -> 0.90f
            }
        }
        val phrases = List(6) { p -> SongParts.Phrase(if (p >= 2) 0.9f else 0.55f, if (p >= 2) 0.88f else 0.5f, true) }
        val parts = SongParts(40_000f, 500f, 20, phrases, bars = bars, barBass = barBass, beatSure = 0.85f)
        val wholeCue = parts.mixInFor(com.klipzu.app.dj.SongLength.WHOLE)
        val shortCue = parts.mixInFor(com.klipzu.app.dj.SongLength.SHORT)
        assertTrue("Whole-song cue must skip dead silence (got $wholeCue ms)", wholeCue >= 7_500f)
        assertTrue("1-min cue must cue closer to the drop than Whole-song cue ($shortCue vs $wholeCue)", shortCue > wholeCue)
        assertTrue("Early Deck B pre-fetch window must be >= 25s", com.klipzu.app.dj.DjMixer.PREFETCH_MS >= 25_000f)
    }

    @Test fun swung79Bpm7BTo84Bpm8BStaysInBankAWithKeyLockAndLogsDiagnostics() {
        val brain = com.klipzu.app.dj.DjBrain(kotlin.random.Random(7984)).apply { energy = com.klipzu.app.dj.DjEnergy.SKILLED }
        val bpmDelta = kotlin.math.abs(84f / 79f - 1f) // ~6.33%
        val ctx = com.klipzu.app.dj.DjBrain.TransitionContext(
            from = com.klipzu.app.dj.DjStyle.RNB,
            to = com.klipzu.app.dj.DjStyle.RNB,
            beatSureA = 0.68f,
            beatSureB = 0.72f,
            bpmDelta = bpmDelta,
            keyCompat = 1, // 7B -> 8B adjacent
            together = true,
            keyLock = true,
            phaseErrMs = 8.5f,
        )
        repeat(10) {
            val chosen = brain.mix(ctx)
            assertTrue("79 BPM 7B -> 84 BPM 8B with Key Lock ON must stay in Bank A (got $chosen)", chosen != com.klipzu.app.dj.Mix.WASH_OUT)
            assertTrue("Trace must log BEATMATCHED bank", brain.lastTransitionTrace.contains("bank=BEATMATCHED"))
            assertTrue("Trace must include beatSureA/beatSureB/phaseErr/bpmDelta/keyCompat",
                brain.lastTransitionTrace.contains("beatSureA=0.68") &&
                    brain.lastTransitionTrace.contains("beatSureB=0.72") &&
                    brain.lastTransitionTrace.contains("phaseErr=8.5ms") &&
                    brain.lastTransitionTrace.contains("keyCompat=1"))
        }
        // Without Key Lock, 6.33% exceeds the 6% pitch-bend cap and cleanly routes to OPEN_FORMAT.
        val noKeyLock = brain.mix(ctx.copy(keyLock = false))
        assertTrue("Without Key Lock, 6.33% must route to OPEN_FORMAT ($noKeyLock)", brain.lastTransitionTrace.contains("bank=OPEN_FORMAT"))
    }

    @Test fun threeBandEqCarvingIntroLoopRunningDropAcapellaEchoAndRhythmicCutsWorkExactly() {
        // 1. True 3-Band EQ Carving on BLEND: incoming Low cut + Mid -4 dB + High -2 dB in first half; Beat-1 midpoint swap + outgoing Mid -4 dB / High -5 dB.
        val inFirst = com.klipzu.app.dj.Mix.BLEND.new(4f, 16f)
        assertEquals(1f, inFirst.bassOut, 0.001f)
        assertEquals(-4f, inFirst.midCutDb, 0.001f)
        assertEquals(-2f, inFirst.highCutDb, 0.001f)
        val inSecond = com.klipzu.app.dj.Mix.BLEND.new(8f, 16f)
        assertEquals(0f, inSecond.bassOut, 0.001f)
        assertEquals(0f, inSecond.midCutDb, 0.001f)
        assertEquals(0f, inSecond.highCutDb, 0.001f)
        val outSecond = com.klipzu.app.dj.Mix.BLEND.old(8f, 16f)
        assertEquals(1f, outSecond.bassOut, 0.001f)
        assertEquals(-4f, outSecond.midCutDb, 0.001f)
        assertEquals(-5f, outSecond.highCutDb, 0.001f)

        // 2. INTRO_LOOP_BLEND locks a quantized 8-beat loop on Deck B in the first half and releases cleanly at midpoint Beat 1.
        val introLoops = com.klipzu.app.dj.Mix.INTRO_LOOP_BLEND.newLoops(16f)
        assertEquals(1, introLoops.size)
        assertEquals(Triple(0f, 8f, 8f), introLoops[0])

        // 3. RUNNING_DROP_SWAP teases Deck B (bassOut=1, stemVocal=0.20) then snaps full bass + vocals on Beat 1 of the drop (b >= len).
        val tease = com.klipzu.app.dj.Mix.RUNNING_DROP_SWAP.new(8f, 16f)
        assertEquals(1f, tease.bassOut, 0.001f)
        assertEquals(0.20f, tease.stemVocal, 0.001f)
        val dropLand = com.klipzu.app.dj.Mix.RUNNING_DROP_SWAP.new(16f, 16f)
        assertEquals(0f, dropLand.bassOut, 0.001f)
        assertEquals(1f, dropLand.stemVocal, 0.001f)

        // 4. ACAPELLA_ECHO_OUT isolates Deck A vocal stem (1.0 / 0.12 / 0.22) into a single clean 3/4-beat dotted echo (no double-echo unit).
        val acaMid = com.klipzu.app.dj.Mix.ACAPELLA_ECHO_OUT.old(12f, 16f)
        assertEquals(1f, acaMid.stemVocal, 0.001f)
        assertEquals(0.12f, acaMid.stemDrum, 0.001f)
        assertEquals(0.22f, acaMid.stemMusic, 0.001f)
        assertTrue("Acapella echo must have wet echo", acaMid.echo >= 0.70f)
        assertTrue("Acapella echo must use single clean echo path (no double-echo unit)", acaMid.unit == null)

        // 5. Rhythmic loop cutting: 1 -> 1/2 -> 1 -> 1/4 beats across a 4-beat turnaround.
        val seq = listOf(0.25f, 1.25f, 2.25f, 3.25f).map { com.klipzu.app.dj.Trick.rhythmicCutFraction(it) }
        assertEquals(listOf(1f, 0.5f, 1f, 0.25f), seq)
    }
}


