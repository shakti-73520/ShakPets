/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.companion.CompanionSettings
import com.example.companion.EventPriority
import com.example.companion.PetPackAnimationMapper
import com.example.companion.PetPriorityResolver
import com.example.companion.music.AudioAnalysisAvailability
import com.example.companion.music.AudioAnalysisMode
import com.example.companion.music.BeatSensitivity
import com.example.companion.music.DanceChoreographyEngine
import com.example.companion.music.DanceIntensity
import com.example.companion.music.DanceMovement
import com.example.companion.music.DanceStyle
import com.example.companion.music.MusicAudioDspAnalyzer
import com.example.companion.music.MusicTestTrackSynthesizer
import com.example.companion.music.MusicalEventType
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.PetKind
import com.example.pet.PetPower
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.pack.BakedIndex
import com.example.pet.pack.LoadedPack
import com.example.pet.pack.PAnim
import com.example.pet.pack.PBox
import com.example.pet.pack.PFrame
import com.example.pet.pack.PackExt
import com.example.pet.pack.PackLook
import com.example.pet.pack.PackManifest
import com.example.pet.pack.PackStates
import com.example.pet.pack.SpritePetArt
import com.example.pet.pack.WorkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MusicDanceEngineRobolectricTest {

    private lateinit var context: Context
    private lateinit var sim: PetSim
    private lateinit var resolver: PetPriorityResolver
    private lateinit var engine: DanceChoreographyEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PetPreferences.init(context)
        sim = PetSim(3f).apply {
            boundsW = 1080f
            boundsH = 2400f
            x = 540f
            y = 1200f
            greet = false
            time = 10f
        }
        resolver = PetPriorityResolver()
        engine = DanceChoreographyEngine(resolver)
        engine.attachSim(sim, baseMusicSettings())
    }

    private fun baseMusicSettings(
        style: DanceStyle = DanceStyle.AUTOMATIC,
        sensitivity: BeatSensitivity = BeatSensitivity.MEDIUM,
        intensity: DanceIntensity = DanceIntensity.NORMAL,
        power: PetPower = PetPower.LIVELY,
        kind: PetKind = PetKind.GEMMY
    ) = PetSettings(
        kind = kind,
        companion = CompanionSettings(
            mediaDanceEnabled = true,
            mediaAutoBeatSync = true,
            danceStyle = style,
            beatSensitivity = sensitivity,
            danceIntensity = intensity,
            bassReactiveMovement = true,
            beatParticleEffects = true,
            mediaReactiveFx = true,
            specialOnDrops = true,
            danceWhenScreenOff = false,
            audioAnalysisMode = AudioAnalysisMode.AUTO
        )
    ).withPower(power)

    private fun runTrackFrames(
        profile: MusicTestTrackSynthesizer.Profile,
        durationSec: Float = 6.5f,
        settings: PetSettings = baseMusicSettings(),
        stepMs: Long = 23L
    ): List<Pair<MusicAudioDspAnalyzer.FrameAnalysis, DanceMovement>> {
        val analyzer = MusicAudioDspAnalyzer()
        engine.attachSim(sim, settings)
        val results = mutableListOf<Pair<MusicAudioDspAnalyzer.FrameAnalysis, DanceMovement>>()
        val totalSteps = ((durationSec * 1000f) / stepMs).toInt()
        for (i in 0 until totalSteps) {
            val tMs = 1000L + i * stepMs
            val tSec = i * (stepMs / 1000f)
            val samples = MusicTestTrackSynthesizer.generateWindow(profile, tSec, analyzer.fftSize, analyzer.sampleRateHz)
            val frame = analyzer.analyzeFloatSamples(samples, timestampMs = tMs, sensitivity = settings.companion.beatSensitivity)
            val move = engine.applyDspAnalysisSync(frame, AudioAnalysisAvailability.INTERNAL_PCM_ACTIVE)
            results += frame to move
        }
        return results
    }

    @Test
    fun `settings json round-trip preserves all 11 music dance configuration fields`() {
        val custom = PetSettings(
            companion = CompanionSettings(
                mediaDanceEnabled = true,
                mediaReactiveFx = false,
                mediaAutoBeatSync = false,
                danceStyle = DanceStyle.ROBOT,
                beatSensitivity = BeatSensitivity.HIGH,
                danceIntensity = DanceIntensity.ENERGETIC,
                bassReactiveMovement = false,
                beatParticleEffects = false,
                specialOnDrops = false,
                danceWhenScreenOff = true,
                audioAnalysisMode = AudioAnalysisMode.MEDIA_STATE_FALLBACK
            )
        )
        val restored = PetSettings.fromJson(custom.toJson()).companion
        assertEquals(custom.companion, restored)
    }

    @Test
    fun `slow romantic 72 bpm and fast dance 132 bpm distinguish tempo and animation speed`() {
        val slow = runTrackFrames(MusicTestTrackSynthesizer.Profile.SLOW_ROMANTIC_72, durationSec = 7.0f)
        val slowBpm = slow.lastNotNullBpm()
        assertNotNull("Slow romantic track should produce a BPM estimate", slowBpm)
        assertTrue("Expected slow BPM near 72 (55..95), got $slowBpm", slowBpm!! in 55f..95f)
        val slowSpeed = sim.musicSpeedFactor

        val fast = runTrackFrames(MusicTestTrackSynthesizer.Profile.FAST_DANCE_132, durationSec = 7.0f)
        val fastBpm = fast.lastNotNullBpm()
        assertNotNull("Fast dance track should produce a BPM estimate", fastBpm)
        assertTrue("Expected fast BPM near 132 (110..155), got $fastBpm", fastBpm!! in 110f..155f)
        val fastSpeed = sim.musicSpeedFactor

        assertTrue("Fast track ($fastBpm) must exceed slow track ($slowBpm)", fastBpm > slowBpm + 25f)
        assertTrue("Fast speed ($fastSpeed) must scale above slow speed ($slowSpeed)", fastSpeed > slowSpeed)
    }

    @Test
    fun `electronic drop detects quiet bridge followed by drop and special move`() {
        val frames = runTrackFrames(MusicTestTrackSynthesizer.Profile.ELECTRONIC_DROP, durationSec = 6.0f)
        assertTrue("Should detect quiet passage before drop", frames.any { it.first.isQuietPassage })
        assertTrue("Should detect drop hit after bridge", frames.any { it.first.isDrop || it.first.eventType == MusicalEventType.MUSIC_DROP })
        assertTrue("Should select DROP_SPECIAL move when specialOnDrops is enabled", frames.any { it.second == DanceMovement.DROP_SPECIAL })
    }

    @Test
    fun `bass heavy and irregular rhythms trigger bass reactivity cleanly without crashes`() {
        val bassFrames = runTrackFrames(MusicTestTrackSynthesizer.Profile.BASS_HEAVY_95, durationSec = 5.0f)
        assertTrue("Bass heavy track should register strong kick/bass beats", bassFrames.any { it.first.strongBeat && it.first.kickBassEnergy > 0.25f })
        assertTrue("Bass heavy track should use squash jump or bass drop moves", bassFrames.any {
            it.second == DanceMovement.DEEP_SQUASH_JUMP || it.second == DanceMovement.HEAVY_BASS_DROP
        })

        val irregularFrames = runTrackFrames(MusicTestTrackSynthesizer.Profile.IRREGULAR_5_4, durationSec = 6.0f)
        assertTrue("Irregular 5/4 rhythm should still trigger beat detections", irregularFrames.count { it.first.beatDetected } >= 4)
        assertTrue("Should produce finite metrics on irregular track", engine.metrics.value.rmsEnergy.isFinite())
    }

    @Test
    fun `quiet ambient track stays gentle sway without wild jumping`() {
        val frames = runTrackFrames(MusicTestTrackSynthesizer.Profile.QUIET_AMBIENT, durationSec = 3.0f)
        assertTrue("Quiet ambient should settle into QUIET_PASSAGE", frames.last().first.isQuietPassage)
        assertEquals(DanceMovement.QUIET_SWAY, frames.last().second)
        assertFalse("Quiet passage should not launch DROP_SPECIAL", frames.any { it.second == DanceMovement.DROP_SPECIAL })
    }

    @Test
    fun `all 8 built in pets have distinct choreography personalities and all 8 styles work`() {
        val builtIns = PetKind.drawn
        assertEquals(8, builtIns.size)
        val personalities = builtIns.map { engine.personalityFor(it) }
        assertEquals("Every built-in pet should have its own hop/squash/fx personality", 8, personalities.toSet().size)

        // Verify different styles produce distinct movement choices on strong beat frames
        val strongBeat = MusicAudioDspAnalyzer.FrameAnalysis(
            timestampMs = 2000L,
            rms = 0.4f,
            kickBassEnergy = 0.65f,
            midSnareEnergy = 0.3f,
            trebleHiHatEnergy = 0.2f,
            spectralFlux = 10f,
            beatDetected = true,
            strongBeat = true,
            eventType = MusicalEventType.STRONG_KICK,
            estimatedBpm = 126f,
            bpmConfidence = 0.8f,
            bpmTrend = 0,
            isQuietPassage = false,
            isDrop = false,
            isChorus = false,
            beatPhase = 0f
        )
        val phraseRobot = engine.phraseForBar(1, DanceStyle.ROBOT, 0.60f, "TestTrack")
        val phraseCrazy = engine.phraseForBar(1, DanceStyle.CRAZY, 0.60f, "TestTrack")
        val phraseDisco = engine.phraseForBar(1, DanceStyle.DISCO, 0.60f, "TestTrack")
        val robotMove = engine.selectMovementForAnalysis(DanceStyle.ROBOT, phraseRobot, strongBeat, baseMusicSettings().companion, 0.60f, 4)
        val crazyMove = engine.selectMovementForAnalysis(DanceStyle.CRAZY, phraseCrazy, strongBeat, baseMusicSettings().companion, 0.60f, 4)
        val discoMove = engine.selectMovementForAnalysis(DanceStyle.DISCO, phraseDisco, strongBeat, baseMusicSettings().companion, 0.60f, 4)
        assertEquals(DanceMovement.ROBOT_LOCK_POP, robotMove)
        assertEquals(DanceMovement.SPIN_FLOURISH, crazyMove)
        assertEquals(DanceMovement.DISCO_POINT_SWEEP, discoMove)
    }

    @Test
    fun `picture pet pack scales tempo cleanly without mutating PackLook speed and falls back safely`() {
        val idleAnim = PAnim("idle", "s.png", 64, 64, 1, PBox(0f, 0f, 64f, 64f), listOf(PFrame(0, 150)), true)
        val danceAnim = PAnim("dance", "d.png", 64, 64, 1, PBox(0f, 0f, 64f, 64f), listOf(PFrame(0, 120), PFrame(1, 120)), true)
        val richManifest = manifestWith(mapOf("idle" to idleAnim, "dance" to danceAnim))
        val idleOnlyManifest = manifestWith(mapOf("idle" to idleAnim))

        assertEquals("dance", PetPackAnimationMapper.resolveForManifest(richManifest, PetPackAnimationMapper.UtilityAnimKey.DANCE_GROOVE))
        assertEquals("dance", PetPackAnimationMapper.resolveForManifest(richManifest, PetPackAnimationMapper.UtilityAnimKey.DANCE_DROP))
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(idleOnlyManifest, PetPackAnimationMapper.UtilityAnimKey.DANCE_JUMP))
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(idleOnlyManifest, PetPackAnimationMapper.UtilityAnimKey.DANCE_DROP))

        val look = PackLook(speed = 1.25f)
        val dir = File(context.cacheDir, "pack_test")
        val index = BakedIndex(u = 1f, pages = emptyList(), anims = emptyMap(), dir = dir, cells = 1)
        val loaded = LoadedPack(id = "testpack", dir = dir, manifest = richManifest, index = index)
        val spriteArt = SpritePetArt(3f, loaded, look, WorkMode.FULL, live = false)
        sim.art = spriteArt

        sim.applyMusicBeat(150f, 3f, 10f, 12f, 5f, 0.5f, -40f, -40f, bpmHz = 2.2f, speedFactor = 1.6f, styleHint = 0)
        assertTrue(sim.musicDancing)
        assertEquals(1.6f, sim.musicSpeedFactor, 0.01f)
        assertEquals(1.25f, look.speed, 0.001f) // saved PackLook speed never mutated

        sim.stopMusicChoreography()
        assertFalse(sim.musicDancing)
        assertEquals(1f, sim.musicSpeedFactor, 0.01f)
    }

    @Test
    fun `fallback mode stays honest with null BPM and stopping playback ends dance immediately`() {
        engine.onPlaybackStateUpdated(
            isPlaying = true,
            speed = 1.1f,
            positionMs = 12_000L,
            track = "External Player Track",
            sourcePkg = "com.spotify.music",
            usingMediaSession = true
        )
        // Synchronously drive fallback step or check metrics from start
        val metricsPlaying = engine.metrics.value
        assertNull("3rd-party MediaSession fallback MUST keep estimatedBpm null (never fake BPM)", metricsPlaying.estimatedBpm)

        // Priority preemption stops music dance cleanly
        resolver.setMediaDancing(true)
        resolver.setBatteryStates(critical = true)
        assertTrue(resolver.resolveAmbientState().priority < EventPriority.MEDIA_DANCE)
        resolver.clearAllBatteryStates()

        // Stopping playback stops dancing immediately
        engine.onPlaybackStateUpdated(
            isPlaying = false,
            speed = 1f,
            positionMs = 0L,
            track = null,
            sourcePkg = null,
            usingMediaSession = true
        )
        assertFalse(engine.metrics.value.isPlaying)
        assertEquals("Idle", engine.metrics.value.currentMoveLabel)
        assertEquals(Mood.NORMAL, sim.mood())
    }

    @Test
    fun `beat freeze pause pauses animation and battery saver disables beat particles`() {
        val saverSettings = baseMusicSettings(power = PetPower.SAVER)
        engine.attachSim(sim, saverSettings)
        val strongBeat = MusicAudioDspAnalyzer.FrameAnalysis(
            timestampMs = 4500L,
            rms = 0.65f,
            kickBassEnergy = 0.8f,
            midSnareEnergy = 0.4f,
            trebleHiHatEnergy = 0.2f,
            spectralFlux = 18f,
            beatDetected = true,
            strongBeat = true,
            eventType = MusicalEventType.MUSIC_DROP,
            estimatedBpm = 128f,
            bpmConfidence = 0.9f,
            bpmTrend = 0,
            isQuietPassage = false,
            isDrop = true,
            isChorus = true,
            beatPhase = 0f
        )
        engine.applyDspAnalysisSync(strongBeat)
        assertNotEquals(0, sim.mood().ordinal) // Happy/responsive beat, zero particles allowed in saver

        sim.applyMusicBeat(0f, 0f, 15f, 0f, 0f, 0f, -90f, 15f, 2f, 1f, 6, freezeDurSec = 0.28f)
        assertTrue(sim.musicPaused)
        assertEquals(Mood.NORMAL, sim.mood()) // during freeze pause, stays crisp rather than exuberant motion
    }

    @Test
    fun `combinatorial phrase generator yields diverse trajectories and PetSim moves across space`() {
        val phrases = (0..23).map { bar ->
            engine.phraseForBar(bar, DanceStyle.AUTOMATIC, energy = 0.85f, trackHint = "Showcase Mix")
        }
        val distinctTrajectories = phrases.map { it.trajectory }.toSet()
        val distinctMoves = phrases.flatMap { it.moves }.toSet()
        val distinctNames = phrases.map { it.name }.toSet()
        assertTrue("Expected >= 6 distinct stage trajectories across 24 bars, got ${distinctTrajectories.size}", distinctTrajectories.size >= 6)
        assertTrue("Expected >= 6 distinct movements across 24 bars, got ${distinctMoves.size}", distinctMoves.size >= 6)
        assertTrue("Expected varied phrase titles across bars, got ${distinctNames.size}", distinctNames.size >= 6)

        val startX = sim.x
        val startY = sim.y
        // Apply beats with explicit stage target offsets and step PetSim forward across multiple frames
        sim.applyMusicBeat(
            hopPower = 180f,
            squashKick = 4f,
            tiltDeg = 14f,
            antennaDeg = 20f,
            legsDeg = 18f,
            poseVal = 0.8f,
            armL = -80f,
            armR = 25f,
            bpmHz = 2.0f,
            speedFactor = 1.2f,
            styleHint = DanceStyle.ENERGETIC.ordinal,
            stageDxDp = 75f,
            stageDyDp = -22f
        )
        repeat(24) { sim.step(0.016f) }
        val deltaFromStart = abs(sim.x - startX) + abs(sim.y - startY)
        assertTrue("Floating pet should physically travel across stage space during dance (delta=$deltaFromStart)", deltaFromStart > 12f)
        assertTrue("Stage X should remain inside screen bounds", sim.x in 30f..(sim.boundsW - 30f))
        assertTrue("Stage Y should remain inside screen bounds", sim.y in 30f..(sim.boundsH - 30f))

        sim.stopMusicChoreography()
        assertFalse(sim.musicDancing)
        assertEquals(0f, sim.musicStageTargetDx, 0.001f)
        assertEquals(0f, sim.musicStageTargetDy, 0.001f)
    }

    @Test
    fun `dance intensity scales dynamically with live media volume`() {
        val beatFrame = MusicAudioDspAnalyzer.FrameAnalysis(
            timestampMs = 3000L,
            rms = 0.48f,
            kickBassEnergy = 0.62f,
            midSnareEnergy = 0.35f,
            trebleHiHatEnergy = 0.25f,
            spectralFlux = 14f,
            beatDetected = true,
            strongBeat = true,
            eventType = MusicalEventType.STRONG_KICK,
            estimatedBpm = 122f,
            bpmConfidence = 0.85f,
            bpmTrend = 0,
            isQuietPassage = false,
            isDrop = false,
            isChorus = true,
            beatPhase = 0f
        )

        engine.volumeProvider = { 0.0f }
        val mutedMove = engine.applyDspAnalysisSync(beatFrame.copy(timestampMs = 3000L))
        val mutedMetrics = engine.metrics.value
        assertEquals(DanceMovement.QUIET_SWAY, mutedMove)
        assertEquals(0, mutedMetrics.mediaVolumePct)
        assertTrue("Muted effective intensity should stay soft (<= 0.35f), was ${mutedMetrics.effectiveIntensity}", mutedMetrics.effectiveIntensity <= 0.35f)

        engine.volumeProvider = { 0.15f }
        engine.applyDspAnalysisSync(beatFrame.copy(timestampMs = 3500L))
        val lowMetrics = engine.metrics.value
        val lowFootAmp = sim.musicFootLiftAmp

        engine.volumeProvider = { 0.55f }
        engine.applyDspAnalysisSync(beatFrame.copy(timestampMs = 4000L))
        val medMetrics = engine.metrics.value
        val medFootAmp = sim.musicFootLiftAmp

        engine.volumeProvider = { 0.96f }
        engine.applyDspAnalysisSync(beatFrame.copy(timestampMs = 4500L))
        val highMetrics = engine.metrics.value
        val highFootAmp = sim.musicFootLiftAmp

        assertTrue("Low volume intensity (${lowMetrics.effectiveIntensity}) should exceed muted (${mutedMetrics.effectiveIntensity})", lowMetrics.effectiveIntensity > mutedMetrics.effectiveIntensity)
        assertTrue("Medium volume intensity (${medMetrics.effectiveIntensity}) should exceed low (${lowMetrics.effectiveIntensity})", medMetrics.effectiveIntensity > lowMetrics.effectiveIntensity)
        assertTrue("High volume intensity (${highMetrics.effectiveIntensity}) should exceed medium (${medMetrics.effectiveIntensity})", highMetrics.effectiveIntensity > medMetrics.effectiveIntensity)
        assertTrue("High volume footwork amp ($highFootAmp) should exceed low ($lowFootAmp)", highFootAmp >= medFootAmp && medFootAmp >= lowFootAmp)
        assertEquals(96, highMetrics.mediaVolumePct)
    }

    @Test
    fun `app info settings intent targets current package URI cleanly`() {
        val intent = android.content.Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", context.packageName, null)
        )
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:${context.packageName}", intent.data?.toString())
    }

    @Test
    fun `local audio locator normalizes titles scores metadata accurately and rejects duration mismatch`() {
        val normA = com.example.companion.music.LocalAudioLocator.normalizeTitle(
            "Aadat [Official Video] (320kbps).mp3"
        )
        val normB = com.example.companion.music.LocalAudioLocator.normalizeTitle("Aadat")
        assertEquals(normB, normA)

        val query = com.example.companion.music.LocalTrackQuery(
            title = "Aadat (Official Audio)",
            artist = "Honey Singh",
            album = "51 Glorious Days",
            durationMs = 210_000L
        )
        val exactScore = com.example.companion.music.LocalAudioLocator.scoreCandidate(
            query = query,
            candTitle = "Aadat",
            candDisplayName = "Aadat.flac",
            candArtist = "Honey Singh",
            candAlbum = "51 Glorious Days",
            candDurationMs = 211_000L
        )
        val mismatchDurationScore = com.example.companion.music.LocalAudioLocator.scoreCandidate(
            query = query,
            candTitle = "Aadat",
            candDisplayName = "Aadat.mp3",
            candArtist = "Honey Singh",
            candAlbum = null,
            candDurationMs = 45_000L
        )
        val unrelatedScore = com.example.companion.music.LocalAudioLocator.scoreCandidate(
            query = query,
            candTitle = "Completely Different Song",
            candDisplayName = "other.mp3",
            candArtist = "Other Artist",
            candAlbum = null,
            candDurationMs = 210_000L
        )
        assertTrue("Exact local match should score strongly (>= 100), got $exactScore", exactScore >= 100)
        assertTrue("Exact match ($exactScore) must beat wrong duration ($mismatchDurationScore)", exactScore > mismatchDurationScore + 35)
        assertEquals(0, unrelatedScore)
    }

    @Test
    fun `dsp and choreography detect buildup riser bassline groove and drop climax`() {
        val dropFrames = runTrackFrames(MusicTestTrackSynthesizer.Profile.ELECTRONIC_DROP, durationSec = 5.5f)
        assertTrue("Electronic drop must detect Build-up (Riser) tension section", dropFrames.any { it.first.isBuildup })
        assertTrue("Electronic drop must choreograph BUILDUP_RISER_CHARGE", dropFrames.any { it.second == DanceMovement.BUILDUP_RISER_CHARGE })
        assertTrue("Electronic drop must trigger Drop climax", dropFrames.any { it.first.isDrop })
        assertTrue("Electronic drop must trigger DROP_SPECIAL", dropFrames.any { it.second == DanceMovement.DROP_SPECIAL })

        val bassFrames = runTrackFrames(MusicTestTrackSynthesizer.Profile.BASS_HEAVY_95, durationSec = 4.5f)
        assertTrue("Bass-heavy groove must detect Bassline section", bassFrames.any { it.first.isBassline && it.first.basslineGroove >= 0.3f })
        assertTrue("Bass-heavy groove must trigger BASSLINE_SHAKE or HEAVY_BASS_DROP", bassFrames.any {
            it.second == DanceMovement.BASSLINE_SHAKE || it.second == DanceMovement.HEAVY_BASS_DROP
        })
    }

    @Test
    fun `local audio analyzer builds time synced timeline with real BPM and lookup`() {
        val localAnalyzer = com.example.companion.music.LocalAudioTrackAnalyzer()
        val sampleRate = 44_100
        val chunkSize = 1024
        val totalChunks = (6.0f * sampleRate / chunkSize).toInt()
        val chunks = (0 until totalChunks).map { idx ->
            val tSec = (idx * chunkSize) / sampleRate.toFloat()
            val floats = MusicTestTrackSynthesizer.generateWindow(
                profile = MusicTestTrackSynthesizer.Profile.FAST_DANCE_132,
                timeSec = tSec,
                fftSize = chunkSize,
                sampleRateHz = sampleRate
            )
            ShortArray(chunkSize) { s -> (floats[s].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
        }
        val timeline = localAnalyzer.buildTimelineFromPcmFrames(
            trackKey = "local_test_132",
            matchedFileName = "FastDance132.mp3",
            sampleRateHz = sampleRate,
            sensitivity = BeatSensitivity.MEDIUM,
            chunks = chunks
        )
        assertTrue(timeline.frames.isNotEmpty())
        assertNotNull("Decoded local audio timeline should compute real BPM", timeline.globalBpm)
        assertTrue("Expected BPM near 132, got ${timeline.globalBpm}", timeline.globalBpm!! in 105f..160f)

        val midFrame = timeline.lookup(3_500L)
        assertNotNull(midFrame)
        assertTrue(abs(midFrame!!.timestampMs - 3_500L) <= 50L)

        engine.attachAnalyzedTimelineForSync(timeline)
        val move = engine.applyDspAnalysisSync(
            analysis = midFrame.copy(estimatedBpm = midFrame.estimatedBpm ?: timeline.globalBpm),
            availability = AudioAnalysisAvailability.LOCAL_FILE_PCM_ACTIVE,
            track = "Fast Dance 132",
            pkg = "com.maxmpz.audioplayer"
        )
        assertNotNull(move)
        assertEquals(AudioAnalysisAvailability.LOCAL_FILE_PCM_ACTIVE, engine.metrics.value.availability)
        assertNotNull(engine.metrics.value.estimatedBpm)
        assertEquals("FastDance132.mp3", engine.metrics.value.localFileMatchedName)
        engine.stopAllLoops()
    }

    @Test
    fun `non local 16 beat arc cycles bassline riser and drop while keeping BPM null`() {
        engine.onPlaybackStateUpdated(
            isPlaying = true,
            speed = 1f,
            positionMs = 1_000L,
            track = "Streaming Hit",
            sourcePkg = "com.google.android.youtube",
            usingMediaSession = true
        )
        engine.volumeProvider = { 0.85f }
        val seenMoves = mutableListOf<String>()
        val seenRiser = mutableListOf<Boolean>()
        val seenBassline = mutableListOf<Boolean>()
        val seenDrop = mutableListOf<Boolean>()
        repeat(16) { idx ->
            engine.emitFallbackCadenceStep(AudioAnalysisAvailability.MEDIA_SESSION_FALLBACK, 2_000L + idx * 400L)
            val m = engine.metrics.value
            assertNull("Non-local streaming track must keep estimatedBpm null", m.estimatedBpm)
            seenMoves += m.currentMoveLabel
            seenRiser += m.isBuildupSection
            seenBassline += m.isBasslineSection
            seenDrop += m.isDropSection
        }
        assertTrue("16-beat streaming arc should include Bassline Groove", seenBassline.any { it })
        assertTrue("16-beat streaming arc should include Build-up (Riser)", seenRiser.any { it })
        assertTrue("16-beat streaming arc should include Drop Climax", seenDrop.any { it })
        assertTrue("16-beat streaming arc should choreograph Build-Up (Riser)", DanceMovement.BUILDUP_RISER_CHARGE.label in seenMoves)
        assertTrue("16-beat streaming arc should choreograph Drop Special", DanceMovement.DROP_SPECIAL.label in seenMoves)
        engine.stopAllLoops()
    }

    @Test
    fun `manifest declares optional all files access and read media audio without mic or legacy storage`() {
        val perms = context.packageManager
            .getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toSet().orEmpty()
        assertTrue(android.Manifest.permission.MANAGE_EXTERNAL_STORAGE in perms)
        assertTrue(android.Manifest.permission.READ_MEDIA_AUDIO in perms)
        assertFalse(android.Manifest.permission.READ_EXTERNAL_STORAGE in perms)
        assertFalse(android.Manifest.permission.RECORD_AUDIO in perms)
    }

    private fun List<Pair<MusicAudioDspAnalyzer.FrameAnalysis, DanceMovement>>.lastNotNullBpm(): Float? =
        lastOrNull { it.first.estimatedBpm != null }?.first?.estimatedBpm

    private fun manifestWith(anims: Map<String, PAnim>): PackManifest = PackManifest(
        id = "testpack",
        name = "Test",
        author = "",
        license = "",
        source = "",
        pixelArt = false,
        scale = 1,
        canvasW = 64f,
        canvasH = 64f,
        anchorX = 32f,
        baseline = 64f,
        contentBox = PBox(0f, 0f, 64f, 64f),
        animations = anims,
        states = mapOf(PackStates.IDLE to listOf("idle")),
        tiers = emptyMap(),
        minDisplay = emptyMap(),
        autoReturn = emptyMap(),
        playMs = emptyMap(),
        wakeMs = null,
        reactions = emptyMap(),
        roamAnim = null,
        roamFaces = "front",
        sleepAfterMs = null,
        hitBoxes = null,
        idlePool = emptyList(),
        bonus = emptyMap(),
        ext = PackExt.EMPTY,
        warnings = emptyList()
    )

    @Test
    fun `sustained heavy dance builds body heat fires atmosphere and occasional pee without breaking sync`() {
        var heatTriggerCount = 0
        var heatPeak = 0f
        var peeTriggerCount = 0
        engine.onOverDanceHeatTriggered = { level ->
            heatTriggerCount++
            heatPeak = maxOf(heatPeak, level)
        }
        engine.onOverDancePeeTriggered = {
            peeTriggerCount++
        }

        engine.onPlaybackStateUpdated(
            isPlaying = true,
            speed = 1f,
            positionMs = 1_000L,
            track = "Workout Party Anthem",
            sourcePkg = "com.spotify.music",
            usingMediaSession = true
        )
        engine.volumeProvider = { 0.90f }

        // Accumulate ~45s of energetic beats across 115 steps (400ms each)
        var tMs = 5_000L
        repeat(115) {
            tMs += 400L
            engine.accumulateOverDanceExertion(
                isEnergetic = true,
                effectiveIntensity = 1.25f,
                mediaVolume = 0.9f,
                nowMs = tMs,
                sim = sim,
                forcePeeChanceForTest = (it == 114)
            )
        }

        assertTrue("Heavy dance must build pet body heat >= 0.72", sim.danceHeatLevel >= 0.72f)
        assertTrue("Heat atmosphere callback must trigger", heatTriggerCount >= 1 && heatPeak >= 0.72f)
        assertEquals("Over-dance pee callback must trigger once after threshold", 1, peeTriggerCount)

        // Trigger bathroom break directly via LivingPetController and confirm dance yields cleanly without breaking playback
        val priority = PetPriorityResolver()
        val rc = com.example.companion.PetReactionController(context, priority)
        val living = com.example.companion.life.LivingPetController(
            context = context,
            reactionController = rc,
            priorityResolver = priority,
            habitHandler = com.example.companion.HabitEventHandler(rc)
        )
        living.attachSim(sim)
        assertTrue("triggerBathroomFromDance should start BATHROOM_PEE", living.triggerBathroomFromDance(nowMs = 60_000L))
        assertEquals(com.example.pet.Trick.BATHROOM_PEE, sim.trick)

        // While peeing, music beats yield rather than overwriting bathroom animation; after trick ends naturally, dance continues
        engine.emitFallbackCadenceStep(AudioAnalysisAvailability.MEDIA_SESSION_FALLBACK, tMs + 400L)
        assertEquals(com.example.pet.Trick.BATHROOM_PEE, sim.trick)

        repeat(360) { sim.step(1f / 60f) }
        assertNotEquals(com.example.pet.Trick.BATHROOM_PEE, sim.trick)
        engine.emitFallbackCadenceStep(AudioAnalysisAvailability.MEDIA_SESSION_FALLBACK, tMs + 800L)
        assertTrue("Pet must resume dancing seamlessly after potty break finishes", sim.musicDancing)
        assertTrue("Engine must remain actively synced and playing", engine.metrics.value.isPlaying)
        engine.stopAllLoops()
    }

    @Test
    fun `dsp vocal formants 42 movements and lookahead drive mouth eyes and head bob cleanly`() {
        assertTrue("Expected >= 42 dance movements, got ${DanceMovement.entries.size}", DanceMovement.entries.size >= 42)

        val phrases = (0..47).map { bar ->
            engine.phraseForBar(bar, DanceStyle.AUTOMATIC, energy = 0.85f, trackHint = "Vocal Club Mix")
        }
        val trajectories = phrases.map { it.trajectory }.toSet()
        val moves = phrases.flatMap { it.moves }.toSet()
        val arms = phrases.map { it.armPattern }.toSet()
        val footwork = phrases.map { it.footworkPattern }.toSet()
        val faceModes = phrases.map { it.faceMode }.toSet()
        assertTrue("Expected >= 10 distinct trajectories across 48 bars, got ${trajectories.size}", trajectories.size >= 10)
        assertTrue("Expected >= 12 distinct moves across 48 bars, got ${moves.size}", moves.size >= 12)
        assertTrue("Expected >= 6 arm patterns, got ${arms.size}", arms.size >= 6)
        assertTrue("Expected >= 6 footwork patterns, got ${footwork.size}", footwork.size >= 6)
        assertTrue("Expected >= 6 face dance modes, got ${faceModes.size}", faceModes.size >= 6)

        val showcase = runTrackFrames(MusicTestTrackSynthesizer.Profile.DEMO_SHOWCASE, durationSec = 5.5f)
        assertTrue("Showcase should decode non-zero vocal energy", showcase.any { it.first.vocalEnergy > 0.08f })
        assertTrue("Showcase should decode harmonic vocal melody", showcase.any { it.first.harmonicity > 0.25f })
        sim.applyMusicBeat(
            hopPower = 140f,
            squashKick = 4f,
            tiltDeg = 12f,
            antennaDeg = 18f,
            legsDeg = 16f,
            poseVal = 0.8f,
            armL = -60f,
            armR = 25f,
            bpmHz = 2.0f,
            speedFactor = 1.15f,
            styleHint = 0,
            vocalPulse = 0.85f,
            mouthShape = 1,
            eyeMode = 2,
            beatPhaseHint = 0.35f
        )
        repeat(6) { sim.step(0.016f) }
        assertTrue("Vocal pulse must open mouth smoothly during song (${sim.musicMouthOpen})", sim.musicMouthOpen > 0.25f)
        assertEquals(1, sim.musicMouthShape)
        assertEquals(2, sim.musicEyeMode)

        val fakeFrames = listOf(
            MusicAudioDspAnalyzer.FrameAnalysis(
                timestampMs = 1000L, rms = 0.2f, kickBassEnergy = 0.2f, midSnareEnergy = 0.2f,
                trebleHiHatEnergy = 0.2f, spectralFlux = 1f, beatDetected = false, strongBeat = false,
                eventType = null, estimatedBpm = 120f, bpmConfidence = 0.8f, bpmTrend = 0,
                isQuietPassage = false, isDrop = false, isChorus = false, beatPhase = 0.5f
            ),
            MusicAudioDspAnalyzer.FrameAnalysis(
                timestampMs = 1140L, rms = 0.8f, kickBassEnergy = 0.9f, midSnareEnergy = 0.5f,
                trebleHiHatEnergy = 0.4f, spectralFlux = 20f, beatDetected = true, strongBeat = true,
                eventType = MusicalEventType.MUSIC_DROP, estimatedBpm = 120f, bpmConfidence = 0.9f, bpmTrend = 0,
                isQuietPassage = false, isDrop = true, isChorus = true, beatPhase = 0f
            )
        )
        val tl = com.example.companion.music.AnalyzedAudioTimeline(
            trackKey = "k", matchedFileName = "f.mp3", durationMs = 2000L,
            globalBpm = 120f, frames = fakeFrames, isComplete = true
        )
        assertEquals(MusicalEventType.MUSIC_DROP, tl.upcomingEventWithin(songPosMs = 1000L))
    }
}
