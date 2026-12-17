/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.companion.CompanionSettings
import com.example.companion.EventPriority
import com.example.companion.PetPackAnimationMapper
import com.example.companion.PetPriorityResolver
import com.example.pet.Mood
import com.example.pet.P_HEART
import com.example.pet.P_SPARKLE
import com.example.pet.PetKind
import com.example.pet.PetPower
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.Trick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Coordinates real-time DSP audio analysis (Kick/Sub-Bass, Snare/Percussive Punch, Vocal Formant &
 * Harmonicity lip-sync, Beat-Grid Phase PLL, 24ms Local-File Look-Ahead Anticipation), live device
 * media volume intensity, and procedural combinatorial choreography (42 movements × 16 stage
 * trajectories × 10 arm modes × 8 footwork modes × 8 flair modes × 10 face/mouth modes × 8 styles
 * × 8 pet personalities = millions of expressive variations) directly inside [PetSim].
 *
 * Strictly privacy-safe: requires ZERO microphone permission (`RECORD_AUDIO`).
 * Strictly honest: [MusicFrameMetrics.estimatedBpm] is non-null ONLY when real PCM audio frames
 * actively flow through [MusicAudioDspAnalyzer]; 3rd-party fallback modes report `null`.
 */
class DanceChoreographyEngine(
    private val priorityResolver: PetPriorityResolver,
    private val dspAnalyzer: MusicAudioDspAnalyzer = MusicAudioDspAnalyzer(),
    private val localAnalyzer: LocalAudioTrackAnalyzer = LocalAudioTrackAnalyzer(),
    @Volatile var volumeProvider: () -> Float = { 0.75f }
) {
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _metrics = MutableStateFlow(MusicFrameMetrics())
    val metrics: StateFlow<MusicFrameMetrics> = _metrics.asStateFlow()

    @Volatile
    private var appContextRef: Context? = null
    @Volatile
    private var simRef: PetSim? = null
    @Volatile
    private var buddySimRef: PetSim? = null
    @Volatile
    private var currentKind: PetKind = PetKind.GEMMY
    @Volatile
    private var currentSettings: PetSettings = PetSettings()

    @Volatile
    private var playbackActive = false
    @Volatile
    private var playbackSpeed = 1f
    @Volatile
    private var trackTitle: String? = null
    @Volatile
    private var sourcePackage: String? = null
    @Volatile
    private var hasMediaSession = false
    @Volatile
    private var lastTrackKey: String? = null
    @Volatile
    private var lastPositionMs = 0L
    @Volatile
    private var positionUpdatedElapsedMs = 0L
    @Volatile
    private var lastTrackQuery: LocalTrackQuery? = null
    @Volatile
    private var activeLocalTimeline: AnalyzedAudioTimeline? = null
    @Volatile
    private var activeLocalFileName: String? = null
    @Volatile
    private var localScanNote: String? = null

    private var demoJob: Job? = null
    private var fallbackCadenceJob: Job? = null
    private var localMatchJob: Job? = null
    private var localSyncJob: Job? = null
    private var beatCount = 0
    private var barIndex = 0
    private var lastParticleMs = 0L
    private var lastDropSpecialMs = 0L
    private var lastPackBeatMs = 0L
    private var lastExternalPcmMs = 0L
    private var lastLocalBeatTimeMs = -1L
    private var lastAnticipationMs = 0L
    @Volatile
    private var transitionMoodApplied = false
    @Volatile
    private var motionTiltBiasX = 0f
    @Volatile
    private var motionEnergyBoost = 0f
    @Volatile
    private var motionImpulseBoostUntilMs = 0L

    @Volatile
    var onOverDanceHeatTriggered: ((Float) -> Unit)? = null
    @Volatile
    var onOverDancePeeTriggered: (() -> Unit)? = null

    @Volatile
    internal var danceHeatLevel = 0f
        private set
    @Volatile
    private var accumulatedHeavyDanceMs = 0L
    @Volatile
    private var lastHeatUpdateMs = 0L
    @Volatile
    private var lastHeatTriggerMs = 0L
    @Volatile
    private var lastPeeTriggerMs = 0L

    private var activePhrase: DancePhrase = phraseForBar(0, DanceStyle.AUTOMATIC, 0.75f, null)

    fun updateMotionModifiers(tiltBiasX: Float, motionEnergy: Float) {
        motionTiltBiasX = tiltBiasX.coerceIn(-1f, 1f)
        motionEnergyBoost = motionEnergy.coerceIn(0f, 0.5f)
    }

    fun onMotionEnergyImpulse(boost: Float) {
        motionEnergyBoost = maxOf(motionEnergyBoost, boost.coerceIn(0f, 0.8f))
        motionImpulseBoostUntilMs = SystemClock.uptimeMillis() + 1400L
    }

    fun clearMotionModifiers() {
        motionTiltBiasX = 0f
        motionEnergyBoost = 0f
        motionImpulseBoostUntilMs = 0L
    }

    fun attachContext(context: Context) {
        appContextRef = context.applicationContext
    }

    internal fun attachSim(sim: PetSim?, settings: PetSettings) {
        simRef = sim
        currentSettings = settings
        currentKind = settings.kind
        if (sim == null) {
            stopAllLoops()
        }
    }

    internal fun attachBuddySim(buddySim: PetSim?) {
        val prev = buddySimRef
        if (prev != null && prev !== buddySim) {
            mainHandler.post { prev.stopMusicChoreography() }
        }
        buddySimRef = buddySim
    }

    fun updateSettings(settings: PetSettings) {
        currentSettings = settings
        currentKind = settings.kind
        val c = settings.companion
        if (!c.mediaDanceEnabled && !isTestDanceRunning()) {
            stopDancingNow()
        } else {
            refreshLocalAnalysisForCurrentTrack(forceRetry = true)
            refreshFallbackCadenceState()
        }
    }

    fun isTestDanceRunning(): Boolean = demoJob?.isActive == true

    /**
     * Starts or stops an interactive Test Dance synthesized audio stream on a background thread
     * so users can experience real FFT + spectral-flux beat/drop detection + volume-reactive
     * stage choreography without granting microphone permission.
     */
    fun toggleTestDance(settings: PetSettings): Boolean {
        currentSettings = settings
        currentKind = settings.kind
        return if (isTestDanceRunning()) {
            stopTestDance()
            false
        } else {
            startTestDance()
            true
        }
    }

    fun startTestDance() {
        stopTestDance()
        fallbackCadenceJob?.cancel()
        fallbackCadenceJob = null
        dspAnalyzer.reset()
        beatCount = 0
        barIndex = 0
        priorityResolver.setMediaDancing(true)

        demoJob = engineScope.launch {
            var timeSec = 0f
            val stepMs = 23L
            while (isActive) {
                val frame = MusicTestTrackSynthesizer.generateWindow(
                    profile = MusicTestTrackSynthesizer.Profile.DEMO_SHOWCASE,
                    timeSec = timeSec,
                    fftSize = dspAnalyzer.fftSize,
                    sampleRateHz = dspAnalyzer.sampleRateHz
                )
                val nowMs = SystemClock.uptimeMillis()
                val analysis = dspAnalyzer.analyzeFloatSamples(
                    samples = frame,
                    timestampMs = nowMs,
                    sensitivity = currentSettings.companion.beatSensitivity
                )
                applyDspFrameOnCaller(
                    analysis = analysis,
                    availability = AudioAnalysisAvailability.DEMO_PCM_ACTIVE,
                    track = "Built-in Rhythm Showcase",
                    pkg = "antigem.demo",
                    isDemo = true
                )
                timeSec += stepMs / 1000f
                delay(stepMs)
            }
        }
    }

    fun stopTestDance() {
        val wasRunning = demoJob != null
        demoJob?.cancel()
        demoJob = null
        if (wasRunning) {
            dspAnalyzer.reset()
            if (!playbackActive) {
                stopDancingNow()
            } else {
                refreshFallbackCadenceState()
            }
        }
    }

    fun analyzeExternalPcm16(
        pcm: ShortArray,
        length: Int = pcm.size,
        timestampMs: Long = SystemClock.uptimeMillis(),
        track: String? = trackTitle,
        pkg: String? = sourcePackage
    ): MusicAudioDspAnalyzer.FrameAnalysis {
        lastExternalPcmMs = timestampMs
        val c = currentSettings.companion
        val analysis = dspAnalyzer.analyzePcm16(
            pcm = pcm,
            length = length,
            timestampMs = timestampMs,
            sensitivity = c.beatSensitivity
        )
        applyDspFrameOnCaller(
            analysis = analysis,
            availability = AudioAnalysisAvailability.INTERNAL_PCM_ACTIVE,
            track = track,
            pkg = pkg,
            isDemo = false
        )
        return analysis
    }

    fun onPlaybackStateUpdated(
        isPlaying: Boolean,
        speed: Float,
        positionMs: Long,
        track: String?,
        sourcePkg: String?,
        usingMediaSession: Boolean,
        trackQuery: LocalTrackQuery? = null,
        positionElapsedRealtimeMs: Long = SystemClock.elapsedRealtime()
    ) {
        playbackActive = isPlaying
        playbackSpeed = speed.takeIf { it > 0.25f }?.coerceIn(0.5f, 2.5f) ?: 1f
        trackTitle = track
        sourcePackage = sourcePkg
        hasMediaSession = usingMediaSession
        lastPositionMs = positionMs.coerceAtLeast(0L)
        positionUpdatedElapsedMs = if (positionElapsedRealtimeMs > 0L) positionElapsedRealtimeMs else SystemClock.elapsedRealtime()

        if (!isPlaying && !isTestDanceRunning()) {
            stopDancingNow()
            return
        }

        val trackKey = trackQuery?.cacheKey ?: "${track.orEmpty()}|${sourcePkg.orEmpty()}"
        val isTransition = trackKey != lastTrackKey
        lastTrackKey = trackKey
        lastTrackQuery = trackQuery

        if (isTestDanceRunning()) return

        priorityResolver.setMediaDancing(true)
        if (isTransition) {
            beatCount = 0
            barIndex++
            lastLocalBeatTimeMs = -1L
            activeLocalTimeline = null
            activeLocalFileName = null
            localScanNote = null
            if (isTransition) triggerTransitionAccent()
            refreshLocalAnalysisForCurrentTrack(forceRetry = true)
        }
        refreshFallbackCadenceState()
    }

    internal fun attachAnalyzedTimelineForSync(timeline: AnalyzedAudioTimeline) {
        activeLocalTimeline = timeline
        activeLocalFileName = timeline.matchedFileName
        val bpmText = timeline.globalBpm?.let { "${it.roundToInt()} BPM" } ?: "BPM active"
        localScanNote = "Synced local file: ${timeline.matchedFileName} ($bpmText)"
        startLocalTimelineSyncLoop()
    }

    private fun refreshLocalAnalysisForCurrentTrack(forceRetry: Boolean = false) {
        if (!playbackActive || !currentSettings.companion.mediaDanceEnabled || isTestDanceRunning()) {
            cancelLocalJobs()
            return
        }
        if (currentSettings.companion.audioAnalysisMode == AudioAnalysisMode.MEDIA_STATE_FALLBACK) {
            cancelLocalJobs()
            localScanNote = "Media-state fallback selected in settings"
            return
        }
        val query = lastTrackQuery
        val ctx = appContextRef
        if (query == null || ctx == null) {
            cancelLocalJobs()
            localScanNote = if (!hasMediaSession) "Enable Notification Access to detect playing tracks" else null
            return
        }
        if (!LocalAudioLocator.hasLocalAudioAccess(ctx)) {
            cancelLocalJobs()
            localScanNote = "Streaming / Sync mode (Grant All Files Access in Permissions to decode local MP3/FLAC files)"
            return
        }
        if (!forceRetry && localMatchJob?.isActive == true) return
        if (activeLocalTimeline?.trackKey == query.cacheKey && activeLocalTimeline?.isComplete == true) {
            startLocalTimelineSyncLoop()
            return
        }

        localMatchJob?.cancel()
        localScanNote = "Scanning local audio library..."
        localMatchJob = engineScope.launch {
            val match = LocalAudioLocator.findMatchingLocalAudio(ctx, query)
            if (match == null) {
                activeLocalTimeline = null
                activeLocalFileName = null
                localScanNote = "Online / Non-local track — 16-beat Phrase, Riser, Bassline & Drop Sync"
                return@launch
            }
            activeLocalFileName = match.displayName
            localScanNote = "Decoding local audio: ${match.displayName}..."
            startLocalTimelineSyncLoop()
            val analyzed = localAnalyzer.analyzeMatch(
                context = ctx,
                trackKey = query.cacheKey,
                match = match,
                sensitivity = currentSettings.companion.beatSensitivity
            ) { partial ->
                if (lastTrackKey == query.cacheKey && playbackActive) {
                    activeLocalTimeline = partial
                    activeLocalFileName = partial.matchedFileName
                    val bpmStr = partial.globalBpm?.let { "${it.roundToInt()} BPM" } ?: "detecting BPM"
                    localScanNote = if (partial.isComplete) {
                        "Local file locked: ${partial.matchedFileName} ($bpmStr)"
                    } else {
                        "Decoding ${partial.matchedFileName} ($bpmStr)..."
                    }
                }
            }
            if (analyzed == null && lastTrackKey == query.cacheKey) {
                activeLocalTimeline = null
                localScanNote = "Codec unsupported for ${match.displayName} — Phrase Sync active"
            }
        }
    }

    private fun startLocalTimelineSyncLoop() {
        if (localSyncJob?.isActive == true) return
        localSyncJob = engineScope.launch {
            while (isActive && playbackActive && currentSettings.companion.mediaDanceEnabled && !isTestDanceRunning()) {
                val timeline = activeLocalTimeline
                if (timeline != null) {
                    val now = SystemClock.elapsedRealtime()
                    val deltaMs = ((now - positionUpdatedElapsedMs).coerceAtLeast(0L) * playbackSpeed).toLong()
                    val songPosMs = (lastPositionMs + deltaMs).coerceIn(0L, maxOf(timeline.durationMs, lastPositionMs + deltaMs))
                    val frame = timeline.lookup(songPosMs)
                    if (frame != null) {
                        val uptimeNow = SystemClock.uptimeMillis()
                        lastExternalPcmMs = uptimeNow
                        val effectiveFrame = if (frame.beatDetected && frame.timestampMs == lastLocalBeatTimeMs) {
                            frame.copy(beatDetected = false, isDrop = false)
                        } else {
                            if (frame.beatDetected) lastLocalBeatTimeMs = frame.timestampMs
                            frame
                        }
                        val upcomingEvent = if (!effectiveFrame.beatDetected && uptimeNow - lastAnticipationMs >= 320L) {
                            timeline.upcomingEventWithin(songPosMs, minAheadMs = 70L, windowMs = 220L)
                        } else null
                        val anticipateHit = upcomingEvent == MusicalEventType.MUSIC_DROP ||
                            upcomingEvent == MusicalEventType.STRONG_KICK
                        if (anticipateHit) lastAnticipationMs = uptimeNow

                        val resolvedBpm = effectiveFrame.estimatedBpm ?: timeline.globalBpm
                        applyDspFrameOnCaller(
                            analysis = effectiveFrame.copy(estimatedBpm = resolvedBpm),
                            availability = AudioAnalysisAvailability.LOCAL_FILE_PCM_ACTIVE,
                            track = trackTitle,
                            pkg = sourcePackage,
                            isDemo = false,
                            upcomingAnticipation = anticipateHit
                        )
                    }
                }
                delay(24L)
            }
        }
    }

    private fun cancelLocalJobs() {
        localMatchJob?.cancel()
        localMatchJob = null
        localSyncJob?.cancel()
        localSyncJob = null
        activeLocalTimeline = null
        activeLocalFileName = null
        lastLocalBeatTimeMs = -1L
    }

    fun stopAllLoops() {
        demoJob?.cancel()
        demoJob = null
        fallbackCadenceJob?.cancel()
        fallbackCadenceJob = null
        cancelLocalJobs()
        dspAnalyzer.reset()
        playbackActive = false
        lastTrackKey = null
        lastTrackQuery = null
        lastPositionMs = 0L
        danceHeatLevel = 0f
        accumulatedHeavyDanceMs = 0L
        lastHeatUpdateMs = 0L
        stopDancingNow()
    }

    private fun stopDancingNow() {
        priorityResolver.setMediaDancing(false)
        accumulatedHeavyDanceMs = 0L
        lastHeatUpdateMs = 0L
        danceHeatLevel = 0f
        cancelLocalJobs()
        postToSim { sim ->
            sim.stopMusicChoreography()
            if (transitionMoodApplied) {
                transitionMoodApplied = false
                sim.setMood(Mood.NORMAL, 0f)
            }
            sim.packStateOverride = null
            sim.poke()
            buddySimRef?.let { bs ->
                bs.stopMusicChoreography()
                bs.packStateOverride = null
                bs.poke()
            }
        }
        val volPct = (currentMediaVolume() * 100f).roundToInt().coerceIn(0, 100)
        _metrics.value = MusicFrameMetrics(
            isPlaying = false,
            estimatedBpm = null,
            mediaVolumePct = volPct,
            effectiveIntensity = 0f,
            phraseName = "Idle",
            availability = AudioAnalysisAvailability.IDLE,
            beatStatusLabel = "Waiting for music",
            activeStyle = currentSettings.companion.danceStyle,
            currentMoveLabel = "Idle",
            testStreamRunning = false
        )
    }

    private fun refreshFallbackCadenceState() {
        if (isTestDanceRunning()) return
        val c = currentSettings.companion
        if (!playbackActive || !c.mediaDanceEnabled) {
            fallbackCadenceJob?.cancel()
            fallbackCadenceJob = null
            return
        }
        if (fallbackCadenceJob?.isActive == true) return

        fallbackCadenceJob = engineScope.launch {
            while (isActive && playbackActive && currentSettings.companion.mediaDanceEnabled && !isTestDanceRunning()) {
                val now = SystemClock.uptimeMillis()
                val localBusy = activeLocalTimeline != null && localSyncJob?.isActive == true
                if (!localBusy && now - lastExternalPcmMs > 500L) {
                    val mode = currentSettings.companion.audioAnalysisMode
                    val avail = when {
                        mode == AudioAnalysisMode.MEDIA_STATE_FALLBACK -> AudioAnalysisAvailability.MEDIA_SESSION_FALLBACK
                        hasMediaSession -> AudioAnalysisAvailability.MEDIA_SESSION_FALLBACK
                        else -> AudioAnalysisAvailability.AUDIO_CALLBACK_FALLBACK
                    }
                    emitFallbackCadenceStep(avail, now)
                }
                val vol = currentMediaVolume()
                val arcPos = beatCount % 16
                val isRiserStep = arcPos in 12..14 && c.mediaAutoBeatSync && vol > 0.08f
                val baseStep = when {
                    isRiserStep -> 240f - ((arcPos - 12) * 30f) // speeding drums during Build-up (Riser)!
                    vol >= 0.7f -> 380f
                    vol >= 0.35f -> 450f
                    else -> 540f
                }
                val intervalMs = (baseStep / playbackSpeed).toLong().coerceIn(190L, 900L)
                delay(intervalMs)
            }
        }
    }

    internal fun emitFallbackCadenceStep(availability: AudioAnalysisAvailability, nowMs: Long = SystemClock.uptimeMillis()) {
        val c = currentSettings.companion
        val simSettings = currentSettings
        val vol = currentMediaVolume()
        val volPct = (vol * 100f).roundToInt().coerceIn(0, 100)
        if (priorityResolver.resolveAmbientState().priority < EventPriority.MEDIA_DANCE) {
            _metrics.value = _metrics.value.copy(
                isPlaying = true,
                estimatedBpm = null,
                mediaVolumePct = volPct,
                availability = availability,
                beatStatusLabel = "Paused by higher-priority pet alert",
                trackTitle = trackTitle,
                sourcePackage = sourcePackage,
                localFileMatchedName = activeLocalFileName,
                localFileScanNote = localScanNote,
                activeStyle = c.danceStyle
            )
            return
        }

        beatCount++
        val style = resolveEffectiveStyle(c.danceStyle, null, vol)
        if (beatCount % 4 == 1 || activePhrase.style != style) {
            barIndex++
            activePhrase = phraseForBar(barIndex, style, vol, trackTitle)
        }
        val stepInBar = (beatCount - 1) % 4
        val arcBeat = (beatCount - 1) % 16 // 0..7 Bassline -> 8..11 Chorus -> 12..14 Build-up Riser -> 15 Drop!
        val isQuiet = vol <= 0.10f
        val isBasslineArc = !isQuiet && c.mediaAutoBeatSync && arcBeat in 0..7 && c.bassReactiveMovement
        val isRiserArc = !isQuiet && c.mediaAutoBeatSync && arcBeat in 12..14
        val isDropArc = !isQuiet && c.mediaAutoBeatSync && arcBeat == 15 && c.specialOnDrops
        val isChorusArc = !isQuiet && arcBeat in 8..11

        val movement = when {
            isQuiet -> DanceMovement.QUIET_SWAY
            !c.mediaAutoBeatSync -> if (beatCount % 2 == 0) DanceMovement.SIDE_SHUFFLE else DanceMovement.FIGURE_8_GROOVE
            isDropArc -> DanceMovement.DROP_SPECIAL
            isRiserArc -> DanceMovement.BUILDUP_RISER_CHARGE
            isBasslineArc && stepInBar % 2 == 0 -> DanceMovement.BASSLINE_SHAKE
            else -> activePhrase.moves[stepInBar]
        }

        val bassSim = if (isBasslineArc || isDropArc) (0.72f * vol) else (0.38f * vol)
        val effIntensity = computeEffectiveIntensity(c, vol, rms = 0.28f * vol, bass = bassSim)
        val speedFactor = (if (c.mediaAutoBeatSync) playbackSpeed else 1f) * (0.85f + vol * 0.35f) * (if (isRiserArc) 1.22f else 1f)
        val vocalSim = if (isQuiet) {
            0.12f * vol
        } else {
            val syllableWave = (sin((beatCount * 1.15f + stepInBar * 0.4f).toDouble()).toFloat() * 0.5f + 0.5f)
            val sectionBoost = when {
                isDropArc -> 0.92f
                isChorusArc -> 0.85f
                isRiserArc -> 0.72f
                else -> 0.58f
            }
            (syllableWave * sectionBoost * (0.4f + 0.6f * vol)).coerceIn(0f, 1f)
        }
        val mouthShape = resolveMouthShape(
            isQuiet = isQuiet,
            isDrop = isDropArc,
            isChorus = isChorusArc,
            vocalPulse = vocalSim,
            harmonicity = if (isChorusArc) 0.7f else 0.45f,
            faceMode = activePhrase.faceMode,
            beatIndex = beatCount
        )
        val eyeMode = resolveEyeMode(
            isQuiet = isQuiet,
            isDrop = isDropArc,
            isChorus = isChorusArc,
            isBuildup = isRiserArc,
            isBassline = isBasslineArc,
            style = style,
            faceMode = activePhrase.faceMode,
            beatIndex = beatCount
        )

        applyChoreographedBeat(
            kind = currentKind,
            style = style,
            phrase = activePhrase,
            movement = movement,
            bassEnergy = bassSim,
            rmsEnergy = 0.42f * vol,
            mediaVolume = vol,
            effectiveIntensity = effIntensity,
            bpm = null,
            speedFactor = speedFactor,
            beatIndex = beatCount,
            beatPhase = (stepInBar / 4f),
            isDrop = isDropArc,
            isBuildup = isRiserArc,
            buildupLevel = if (isRiserArc) ((arcBeat - 11) / 3f).coerceIn(0.35f, 1f) else 0f,
            isBassline = isBasslineArc,
            basslineGroove = if (isBasslineArc) (0.75f * vol).coerceIn(0f, 1f) else 0f,
            vocalPulse = vocalSim,
            mouthShape = mouthShape,
            eyeMode = eyeMode,
            isQuiet = isQuiet,
            isPause = movement == DanceMovement.FREEZE_POSE || movement == DanceMovement.BREAKDANCE_FREEZE,
            nowMs = nowMs,
            companion = c,
            settings = simSettings
        )

        val statusText = when {
            isQuiet -> "Quiet sway ($volPct% vol)"
            isDropArc -> "Drop Climax! · ${activePhrase.name}"
            isRiserArc -> "Build-up (Riser) · ${activePhrase.name}"
            isBasslineArc -> "Bassline Groove · ${activePhrase.name}"
            c.mediaAutoBeatSync -> "Vol $volPct% · ${activePhrase.name}"
            else -> "Steady phrase groove ($volPct% vol)"
        }
        val evType = when {
            isDropArc -> MusicalEventType.MUSIC_DROP
            isRiserArc -> MusicalEventType.BUILDUP_RISER
            isBasslineArc -> MusicalEventType.BASSLINE_GROOVE
            beatCount % 4 == 0 -> MusicalEventType.REGULAR_BEAT
            else -> null
        }

        _metrics.value = MusicFrameMetrics(
            isPlaying = true,
            estimatedBpm = null, // STRICTLY HONEST: Non-local tracks never invent fake BPM telemetry
            bpmConfidence = 0f,
            rmsEnergy = if (isQuiet) 0.05f else 0.35f * vol,
            bassEnergy = bassSim,
            midEnergy = if (isRiserArc) 0.65f * vol else 0.30f * vol,
            trebleEnergy = if (isRiserArc) 0.72f * vol else 0.24f * vol,
            vocalEnergy = vocalSim,
            beatDetected = c.mediaAutoBeatSync,
            strongBeat = isDropArc || (isBasslineArc && stepInBar == 0 && vol >= 0.55f),
            lastEvent = evType,
            isQuietSection = isQuiet,
            isDropSection = isDropArc,
            isBuildupSection = isRiserArc,
            buildupIntensity = if (isRiserArc) ((arcBeat - 11) / 3f).coerceIn(0.35f, 1f) else 0f,
            isBasslineSection = isBasslineArc,
            basslineIntensity = if (isBasslineArc) (0.8f * vol).coerceIn(0f, 1f) else 0f,
            isChorusSection = isChorusArc,
            mediaVolumePct = volPct,
            effectiveIntensity = effIntensity,
            phraseName = activePhrase.name,
            availability = availability,
            beatStatusLabel = statusText,
            trackTitle = trackTitle,
            sourcePackage = sourcePackage,
            localFileMatchedName = activeLocalFileName,
            localFileScanNote = localScanNote,
            activeStyle = style,
            currentMoveLabel = movement.label,
            testStreamRunning = false
        )
    }

    /**
     * Public synchronous entry point for deterministic unit/Robolectric choreography verification.
     */
    internal fun applyDspAnalysisSync(
        analysis: MusicAudioDspAnalyzer.FrameAnalysis,
        availability: AudioAnalysisAvailability = AudioAnalysisAvailability.INTERNAL_PCM_ACTIVE,
        track: String? = trackTitle,
        pkg: String? = sourcePackage,
        isDemo: Boolean = false,
        upcomingAnticipation: Boolean = false
    ): DanceMovement {
        val c = currentSettings.companion
        val simSettings = currentSettings
        val vol = currentMediaVolume()
        val volPct = (vol * 100f).roundToInt().coerceIn(0, 100)

        if (analysis.beatDetected) {
            beatCount++
            if (beatCount % 4 == 1 || analysis.isDrop) {
                barIndex++
            }
        }
        val style = resolveEffectiveStyle(c.danceStyle, analysis, vol)
        if (analysis.beatDetected && (beatCount % 4 == 1 || activePhrase.style != style || analysis.isDrop)) {
            activePhrase = phraseForBar(barIndex, style, maxOf(vol, analysis.rms * 1.4f), track)
        }
        val movement = selectMovementForAnalysis(style, activePhrase, analysis, c, vol, beatCount)
        val effIntensity = computeEffectiveIntensity(c, vol, analysis.rms, analysis.kickBassEnergy)

        val liveVocalPulse = if (analysis.isQuietPassage || vol <= 0.03f) {
            (analysis.vocalPulse * 0.25f).coerceIn(0f, 0.25f)
        } else {
            maxOf(
                analysis.vocalPulse,
                (analysis.vocalEnergy * 0.85f * (0.5f + 0.5f * analysis.harmonicity)).coerceIn(0f, 1f)
            ).coerceIn(0f, 1f)
        }
        val mouthShape = resolveMouthShape(
            isQuiet = analysis.isQuietPassage,
            isDrop = analysis.isDrop,
            isChorus = analysis.isChorus,
            vocalPulse = liveVocalPulse,
            harmonicity = analysis.harmonicity,
            faceMode = activePhrase.faceMode,
            beatIndex = beatCount
        )
        val eyeMode = resolveEyeMode(
            isQuiet = analysis.isQuietPassage,
            isDrop = analysis.isDrop,
            isChorus = analysis.isChorus,
            isBuildup = analysis.isBuildup,
            isBassline = analysis.isBassline,
            style = style,
            faceMode = activePhrase.faceMode,
            beatIndex = beatCount
        )

        val preempted = priorityResolver.resolveAmbientState().priority < EventPriority.MEDIA_DANCE
        if (!preempted) {
            val bpmRatio = ((analysis.estimatedBpm ?: 116f) / 116f).coerceIn(0.62f, 1.85f)
            val speedFactor = if (c.mediaAutoBeatSync) bpmRatio else 1f
            applyChoreographedBeat(
                kind = currentKind,
                style = style,
                phrase = activePhrase,
                movement = movement,
                bassEnergy = analysis.kickBassEnergy,
                rmsEnergy = analysis.rms,
                mediaVolume = vol,
                effectiveIntensity = effIntensity,
                bpm = analysis.estimatedBpm,
                speedFactor = speedFactor,
                beatIndex = beatCount,
                beatPhase = analysis.beatPhase,
                isDrop = analysis.isDrop,
                isBuildup = analysis.isBuildup,
                buildupLevel = analysis.buildupLevel,
                isBassline = analysis.isBassline,
                basslineGroove = analysis.basslineGroove,
                vocalPulse = liveVocalPulse,
                mouthShape = mouthShape,
                eyeMode = eyeMode,
                upcomingAnticipation = upcomingAnticipation && !analysis.beatDetected && c.mediaAutoBeatSync,
                isQuiet = analysis.isQuietPassage,
                isPause = analysis.eventType == MusicalEventType.BEAT_PAUSE ||
                    movement == DanceMovement.FREEZE_POSE ||
                    movement == DanceMovement.BREAKDANCE_FREEZE,
                nowMs = analysis.timestampMs,
                companion = c,
                settings = simSettings
            )
        }

        val statusLabel = when {
            preempted -> "Paused by priority alert"
            analysis.isDrop -> "Drop! · ${activePhrase.name}"
            analysis.isBuildup -> "Build-up (Riser) · ${(analysis.buildupLevel * 100).roundToInt()}%"
            analysis.eventType == MusicalEventType.BEAT_PAUSE -> "Beat pause hold"
            analysis.isQuietPassage -> "Quiet passage sway"
            analysis.isBassline -> "Bassline Groove · ${activePhrase.name}"
            liveVocalPulse >= 0.55f && analysis.harmonicity >= 0.4f -> "Vocal Lip-Sync · ${activePhrase.name}"
            vol >= 0.72f && analysis.beatDetected -> "High-vol blast · ${activePhrase.name}"
            analysis.beatDetected && analysis.strongBeat -> "Strong beat · ${activePhrase.name}"
            analysis.beatDetected -> "Beat locked · ${activePhrase.name}"
            else -> "Grooving (${volPct}% vol)"
        }

        _metrics.value = MusicFrameMetrics(
            isPlaying = true,
            estimatedBpm = analysis.estimatedBpm,
            bpmConfidence = analysis.bpmConfidence,
            rmsEnergy = analysis.rms,
            bassEnergy = analysis.kickBassEnergy,
            midEnergy = analysis.midSnareEnergy,
            trebleEnergy = analysis.trebleHiHatEnergy,
            vocalEnergy = analysis.vocalEnergy,
            beatDetected = analysis.beatDetected,
            strongBeat = analysis.strongBeat,
            lastEvent = analysis.eventType,
            isQuietSection = analysis.isQuietPassage,
            isDropSection = analysis.isDrop,
            isBuildupSection = analysis.isBuildup,
            buildupIntensity = analysis.buildupLevel,
            isBasslineSection = analysis.isBassline,
            basslineIntensity = analysis.basslineGroove,
            isChorusSection = analysis.isChorus,
            bpmTrend = analysis.bpmTrend,
            beatPhase = analysis.beatPhase,
            mediaVolumePct = volPct,
            effectiveIntensity = effIntensity,
            phraseName = activePhrase.name,
            availability = availability,
            beatStatusLabel = statusLabel,
            trackTitle = track,
            sourcePackage = pkg,
            localFileMatchedName = activeLocalFileName,
            localFileScanNote = localScanNote,
            activeStyle = style,
            currentMoveLabel = movement.label,
            testStreamRunning = isDemo
        )
        return movement
    }

    private fun applyDspFrameOnCaller(
        analysis: MusicAudioDspAnalyzer.FrameAnalysis,
        availability: AudioAnalysisAvailability,
        track: String?,
        pkg: String?,
        isDemo: Boolean,
        upcomingAnticipation: Boolean = false
    ) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyDspAnalysisSync(analysis, availability, track, pkg, isDemo, upcomingAnticipation)
        } else {
            mainHandler.post {
                if (!isDemo || demoJob?.isActive == true) {
                    applyDspAnalysisSync(analysis, availability, track, pkg, isDemo, upcomingAnticipation)
                }
            }
        }
    }

    internal fun currentMediaVolume(): Float = runCatching { volumeProvider().coerceIn(0f, 1f) }.getOrDefault(0.75f)

    internal fun computeEffectiveIntensity(
        c: CompanionSettings,
        mediaVolume: Float,
        rms: Float,
        bass: Float
    ): Float {
        // Explicit volume intensity mapping: muted/very quiet stays gentle, loud volume goes explosive
        val volScale = when {
            mediaVolume <= 0.02f -> 0.24f
            mediaVolume <= 0.35f -> 0.38f + ((mediaVolume - 0.02f) / 0.33f) * 0.26f
            mediaVolume <= 0.70f -> 0.64f + ((mediaVolume - 0.35f) / 0.35f) * 0.42f
            else -> 1.06f + ((mediaVolume - 0.70f) / 0.30f) * 0.52f
        }
        val energyBoost = 0.86f + rms.coerceIn(0f, 1f) * 0.34f + bass.coerceIn(0f, 1f) * 0.24f
        return (c.danceIntensity.amplitudeScale * volScale * energyBoost).coerceIn(0.20f, 2.0f)
    }

    internal fun resolveEffectiveStyle(
        selected: DanceStyle,
        analysis: MusicAudioDspAnalyzer.FrameAnalysis?,
        mediaVolume: Float
    ): DanceStyle {
        if (selected != DanceStyle.AUTOMATIC) return selected
        if (analysis == null) {
            return when {
                mediaVolume >= 0.72f -> DanceStyle.ENERGETIC
                mediaVolume <= 0.28f -> DanceStyle.KAWAII
                (barIndex % 3 == 1) -> DanceStyle.DISCO
                (barIndex % 3 == 2) -> DanceStyle.GROOVE
                else -> DanceStyle.CUTE_BOUNCE
            }
        }
        val bpm = analysis.estimatedBpm ?: 112f
        return when {
            analysis.isDrop || (mediaVolume >= 0.85f && analysis.strongBeat) -> DanceStyle.CRAZY
            analysis.isQuietPassage || mediaVolume <= 0.22f -> DanceStyle.KAWAII
            analysis.kickBassEnergy >= 0.45f && bpm < 124f -> DanceStyle.GROOVE
            bpm >= 124f || analysis.isChorus || mediaVolume >= 0.72f -> DanceStyle.ENERGETIC
            analysis.kickBassEnergy >= 0.45f -> DanceStyle.GROOVE
            barIndex % 4 == 2 -> DanceStyle.DISCO
            else -> DanceStyle.CUTE_BOUNCE
        }
    }

    internal fun selectMovementForAnalysis(
        style: DanceStyle,
        phrase: DancePhrase,
        analysis: MusicAudioDspAnalyzer.FrameAnalysis,
        c: CompanionSettings,
        mediaVolume: Float,
        beatNum: Int
    ): DanceMovement {
        if (analysis.isDrop && c.specialOnDrops) return DanceMovement.DROP_SPECIAL
        if (analysis.eventType == MusicalEventType.BEAT_PAUSE) return DanceMovement.FREEZE_POSE
        if (analysis.isQuietPassage || mediaVolume <= 0.03f) return DanceMovement.QUIET_SWAY
        if (!c.mediaAutoBeatSync) return phrase.moves[beatNum % 4]

        if (analysis.isBuildup || analysis.eventType == MusicalEventType.BUILDUP_RISER) {
            return DanceMovement.BUILDUP_RISER_CHARGE
        }
        if (analysis.isBassline && c.bassReactiveMovement && (analysis.beatDetected || beatNum % 2 == 1) &&
            style != DanceStyle.ROBOT
        ) {
            return if (analysis.strongBeat && style == DanceStyle.GROOVE) DanceMovement.HEAVY_BASS_DROP
            else if (beatNum % 3 == 0) DanceMovement.BASSLINE_SHAKE
            else phrase.moves[beatNum % 4]
        }

        if (analysis.eventType == MusicalEventType.HI_HAT) {
            return when (beatNum % 3) {
                0 -> DanceMovement.SHOULDER_SHIMMY
                1 -> DanceMovement.SHIMMY_SHAKE_FAST
                else -> DanceMovement.HI_HAT_TICK
            }
        }
        if (analysis.eventType == MusicalEventType.SNARE) {
            return when {
                style == DanceStyle.ROBOT -> DanceMovement.ROBOT_LOCK_POP
                beatNum % 3 == 0 -> DanceMovement.FLAMENCO_STOMP_CLAP
                else -> DanceMovement.SNARE_SNAP
            }
        }

        if (analysis.beatDetected) {
            if (analysis.isChorus && beatNum % 4 == 0) {
                return when {
                    mediaVolume >= 0.78f -> DanceMovement.STAR_JUMP_BURST
                    mediaVolume >= 0.65f -> DanceMovement.VICTORY_LEAP
                    else -> DanceMovement.CHORUS_COMBO
                }
            }
            if (analysis.strongBeat && c.bassReactiveMovement) {
                return when {
                    mediaVolume >= 0.78f && beatNum % 2 == 0 -> DanceMovement.VICTORY_LEAP
                    style == DanceStyle.ENERGETIC || style == DanceStyle.CRAZY ->
                        when (beatNum % 4) {
                            0 -> DanceMovement.SPIN_FLOURISH
                            2 -> DanceMovement.TORNADO_TWIRL
                            else -> DanceMovement.CRISS_CROSS_HOP
                        }
                    style == DanceStyle.ROBOT -> DanceMovement.ROBOT_LOCK_POP
                    style == DanceStyle.GROOVE -> DanceMovement.HEAVY_BASS_DROP
                    style == DanceStyle.DISCO -> DanceMovement.DISCO_POINT_SWEEP
                    analysis.subBassEnergy >= 0.52f -> DanceMovement.DEEP_SQUASH_JUMP
                    else -> DanceMovement.DOUBLE_BOUNCE_POP
                }
            }
            return phrase.moves[beatNum % 4]
        }

        // Between beats: vocal melody lip-sync groove when singing carries the phrase
        if (analysis.vocalPulse >= 0.58f && analysis.harmonicity >= 0.42f) {
            return DanceMovement.VOCAL_SING_GROOVE
        }
        return when (style) {
            DanceStyle.GROOVE, DanceStyle.DISCO -> phrase.betweenBeatMove
            DanceStyle.ROBOT -> if (beatNum % 2 == 0) DanceMovement.ROBOT_LOCK_POP else DanceMovement.BREAKDANCE_FREEZE
            else -> phrase.betweenBeatMove
        }
    }

    private fun applyChoreographedBeat(
        kind: PetKind,
        style: DanceStyle,
        phrase: DancePhrase,
        movement: DanceMovement,
        bassEnergy: Float,
        rmsEnergy: Float,
        mediaVolume: Float,
        effectiveIntensity: Float,
        bpm: Float?,
        speedFactor: Float,
        beatIndex: Int,
        beatPhase: Float,
        isDrop: Boolean,
        isBuildup: Boolean = false,
        buildupLevel: Float = 0f,
        isBassline: Boolean = false,
        basslineGroove: Float = 0f,
        vocalPulse: Float = 0f,
        mouthShape: Int = 0,
        eyeMode: Int = 0,
        upcomingAnticipation: Boolean = false,
        isQuiet: Boolean,
        isPause: Boolean,
        nowMs: Long,
        companion: CompanionSettings,
        settings: PetSettings
    ) {
        val sim = simRef ?: return
        val p = personalityFor(kind)
        val side = if (beatIndex % 2 == 0) 1f else -1f
        val barBeat = beatIndex % 4
        val phraseStep = (barIndex * 4 + beatIndex) % 8
        val bassBoost = if (companion.bassReactiveMovement) (0.78f + bassEnergy * 0.85f) else 0.7f
        val bpmHz = ((bpm ?: 114f) / 60f).coerceIn(0.8f, 3.4f)

        // Stage coordinate calculation (smooth 16-trajectory patterns scaled by volume intensity)
        val travelReach = (0.35f + mediaVolume * 1.1f) * effectiveIntensity.coerceIn(0.25f, 1.65f)
        val (rawDx, rawDy) = stageTargetForTrajectory(
            trajectory = phrase.trajectory,
            beatIndex = beatIndex,
            barBeat = barBeat,
            phraseStep = phraseStep,
            beatPhase = beatPhase,
            reach = travelReach
        )

        var hop = 0f
        var squashKick = 0f
        var tiltDeg = 0f
        var antDeg = 0f
        var legDeg = 0f
        var poseVal = p.basePose
        var armL = 0f
        var armR = 0f
        var armWaveAmp = 18f * effectiveIntensity.coerceIn(0.35f, 1.9f)
        var footFreq = 9f + bpmHz * 4.2f
        var footAmp = (0.09f + effectiveIntensity * 0.085f).coerceIn(0.04f, 0.26f)
        var stageDx = rawDx
        var stageDy = rawDy
        var freezeSec = 0f
        var spin = false

        when (movement) {
            DanceMovement.SMALL_BOUNCE -> {
                hop = 120f * p.hopScale * effectiveIntensity
                squashKick = 3.0f * p.squashScale * effectiveIntensity
                tiltDeg = side * 9f * p.tiltScale * effectiveIntensity
                antDeg = -side * 16f * p.antennaScale
            }
            DanceMovement.DEEP_SQUASH_JUMP -> {
                hop = 215f * p.hopScale * effectiveIntensity * bassBoost.coerceAtMost(1.25f)
                squashKick = 5.4f * p.squashScale * effectiveIntensity
                tiltDeg = side * 14f * p.tiltScale * effectiveIntensity
                antDeg = -side * 24f * p.antennaScale
                poseVal = p.excitedPose
            }
            DanceMovement.HEAVY_BASS_DROP -> {
                hop = 185f * p.hopScale * effectiveIntensity * bassBoost.coerceAtMost(1.3f)
                squashKick = 6.8f * p.squashScale * effectiveIntensity
                tiltDeg = side * 13f * p.tiltScale
                legDeg = side * 20f
                poseVal = p.excitedPose
            }
            DanceMovement.SNARE_SNAP -> {
                hop = if (style == DanceStyle.ROBOT) 0f else 85f * p.hopScale * effectiveIntensity
                squashKick = -4.0f * effectiveIntensity
                tiltDeg = side * (if (style == DanceStyle.ROBOT) 19f else 15f) * p.tiltScale * effectiveIntensity
                antDeg = side * 24f * p.antennaScale
            }
            DanceMovement.HI_HAT_TICK -> {
                tiltDeg = side * 7f * p.tiltScale
                antDeg = side * 28f * p.antennaScale * effectiveIntensity
                footFreq *= 1.3f
            }
            DanceMovement.ALTERNATING_SWAY -> {
                hop = 90f * p.hopScale * effectiveIntensity
                tiltDeg = side * 17f * p.tiltScale * effectiveIntensity
                legDeg = -side * 18f
                antDeg = -side * 18f * p.antennaScale
                poseVal = 0.7f * p.excitedPose
            }
            DanceMovement.DROP_SPECIAL -> {
                hop = 285f * p.hopScale * effectiveIntensity
                squashKick = 7.8f * p.squashScale * effectiveIntensity
                tiltDeg = side * 24f * p.tiltScale
                antDeg = -side * 36f * p.antennaScale
                poseVal = 1f
                spin = true
            }
            DanceMovement.BUILDUP_RISER_CHARGE -> {
                val charge = buildupLevel.coerceIn(0.35f, 1f)
                stageDx = side * (22f * charge) * travelReach
                stageDy = (-30f * charge) * travelReach
                hop = (75f + 95f * charge) * p.hopScale * effectiveIntensity
                squashKick = (3.5f + 3.2f * charge) * effectiveIntensity
                tiltDeg = side * (11f + 11f * charge) * p.tiltScale
                antDeg = -side * (26f + 12f * charge) * p.antennaScale
                footFreq *= (1.45f + charge * 0.65f)
                footAmp = (0.14f + 0.12f * charge).coerceIn(0.08f, 0.26f)
                poseVal = 0.6f + 0.4f * charge
            }
            DanceMovement.BASSLINE_SHAKE -> {
                val groove = maxOf(0.45f, basslineGroove)
                stageDx = side * 78f * travelReach
                stageDy = 12f * travelReach
                hop = (155f + 65f * groove) * p.hopScale * effectiveIntensity
                squashKick = (6.2f + 2.2f * groove) * p.squashScale * effectiveIntensity
                tiltDeg = side * 16f * p.tiltScale
                legDeg = side * 26f
                poseVal = p.excitedPose
            }
            DanceMovement.RHYTHMIC_BOUNCE -> {
                tiltDeg = sin((beatIndex + beatPhase) * 1.35f) * 9f * p.tiltScale * effectiveIntensity
                antDeg = side * 12f * p.antennaScale
            }
            DanceMovement.QUIET_SWAY -> {
                stageDx *= 0.2f
                stageDy *= 0.2f
                footAmp = 0.04f
                armWaveAmp = 6f
                tiltDeg = side * 6f * p.tiltScale
                antDeg = -side * 7f * p.antennaScale
                poseVal = p.quietPose
            }
            DanceMovement.FREEZE_POSE -> {
                freezeSec = 0.26f
                tiltDeg = side * 18f
                footAmp = 0f
                armWaveAmp = 0f
            }
            DanceMovement.CHORUS_COMBO -> {
                hop = 205f * p.hopScale * effectiveIntensity
                squashKick = 5.0f * p.squashScale * effectiveIntensity
                tiltDeg = side * 17f * p.tiltScale * effectiveIntensity
                antDeg = -side * 26f * p.antennaScale
                poseVal = 1f
            }
            DanceMovement.SPIN_FLOURISH -> {
                hop = 220f * p.hopScale * effectiveIntensity
                squashKick = 5.2f * effectiveIntensity
                poseVal = 1f
                spin = true
            }
            DanceMovement.SIDE_SHUFFLE -> {
                stageDx = side * 68f * travelReach
                hop = 115f * p.hopScale * effectiveIntensity
                tiltDeg = -side * 12f * p.tiltScale
                legDeg = side * 24f
                footAmp = (0.19f * effectiveIntensity).coerceIn(0.08f, 0.26f)
            }
            DanceMovement.MOONWALK_GLIDE -> {
                stageDx = -side * 78f * travelReach
                stageDy = 6f * sin(beatIndex * 0.9f) * travelReach
                tiltDeg = side * 16f * p.tiltScale
                legDeg = -side * 28f
                squashKick = -2.0f
                footFreq *= 1.15f
                footAmp = (0.21f * effectiveIntensity).coerceIn(0.09f, 0.26f)
            }
            DanceMovement.FIGURE_8_GROOVE -> {
                val theta = (beatIndex + beatPhase) * (PI.toFloat() / 3f)
                stageDx = sin(theta) * 72f * travelReach
                stageDy = sin(theta * 2f) * 26f * travelReach
                tiltDeg = cos(theta) * 16f * p.tiltScale
                poseVal = 0.55f + 0.45f * sin(theta)
            }
            DanceMovement.BOX_STEP -> {
                stageDx = (if (barBeat in 1..2) 1f else -1f) * 52f * travelReach
                stageDy = (if (barBeat >= 2) 1f else -1f) * 24f * travelReach
                hop = 110f * p.hopScale * effectiveIntensity
                legDeg = side * 16f
            }
            DanceMovement.ZIGZAG_HOP -> {
                stageDx = side * 82f * travelReach
                stageDy = (if (barBeat % 2 == 0) -1f else 1f) * 28f * travelReach
                hop = 195f * p.hopScale * effectiveIntensity
                squashKick = 4.6f * p.squashScale * effectiveIntensity
                tiltDeg = side * 18f
            }
            DanceMovement.CHARLESTON_KICK -> {
                stageDx = side * 44f * travelReach
                hop = 145f * p.hopScale * effectiveIntensity
                legDeg = side * 32f
                tiltDeg = -side * 14f
                poseVal = 0.8f
            }
            DanceMovement.DISCO_POINT_SWEEP -> {
                stageDx = side * 56f * travelReach
                tiltDeg = side * 18f * p.tiltScale
                hop = 130f * p.hopScale * effectiveIntensity
                poseVal = 0.9f
            }
            DanceMovement.SHOULDER_SHIMMY -> {
                squashKick = side * 3.8f * effectiveIntensity
                tiltDeg = side * 11f * p.tiltScale
                antDeg = -side * 28f * p.antennaScale
                footFreq *= 1.4f
            }
            DanceMovement.ROBOT_LOCK_POP -> {
                tiltDeg = side * 20f
                legDeg = side * 22f
                squashKick = -4.2f * effectiveIntensity
                armWaveAmp = 4f
                if (barBeat == 3) freezeSec = 0.22f
            }
            DanceMovement.KAWAII_WIGGLE -> {
                stageDx = sin(beatIndex * 1.4f) * 38f * travelReach
                hop = 105f * p.hopScale * effectiveIntensity
                tiltDeg = side * 15f * p.tiltScale
                antDeg = side * 30f * p.antennaScale
                poseVal = 0.85f
            }
            DanceMovement.CRISS_CROSS_HOP -> {
                stageDx = side * 64f * travelReach
                stageDy = -16f * travelReach
                hop = 210f * p.hopScale * effectiveIntensity
                squashKick = 5.2f * p.squashScale * effectiveIntensity
                legDeg = -side * 26f
            }
            DanceMovement.VICTORY_LEAP -> {
                stageDx = side * 88f * travelReach
                stageDy = -26f * travelReach
                hop = 275f * p.hopScale * effectiveIntensity
                squashKick = 7.6f * p.squashScale * effectiveIntensity
                poseVal = 1f
                spin = beatIndex % 2 == 0
            }
            DanceMovement.MOONWALK_SPIN -> {
                stageDx = -side * 76f * travelReach
                tiltDeg = side * 15f * p.tiltScale
                legDeg = -side * 26f
                hop = 125f * p.hopScale * effectiveIntensity
                spin = barBeat == 3
                footAmp = (0.22f * effectiveIntensity).coerceIn(0.08f, 0.26f)
            }
            DanceMovement.BODY_ROLL_WAVE -> {
                val wave = sin((beatIndex + beatPhase) * 1.7f)
                squashKick = wave * 4.4f * p.squashScale * effectiveIntensity
                tiltDeg = wave * 16f * p.tiltScale
                poseVal = (0.5f + 0.5f * wave).coerceIn(-1f, 1f)
                antDeg = -wave * 24f * p.antennaScale
            }
            DanceMovement.SALSA_TWIST -> {
                stageDx = side * 52f * travelReach
                stageDy = (if (barBeat % 2 == 0) 14f else -14f) * travelReach
                legDeg = side * 30f
                tiltDeg = -side * 14f * p.tiltScale
                hop = 110f * p.hopScale * effectiveIntensity
                footFreq *= 1.25f
            }
            DanceMovement.SHUFFLE_RUNNING_MAN -> {
                stageDx = side * 72f * travelReach
                hop = 135f * p.hopScale * effectiveIntensity
                squashKick = 3.6f * p.squashScale * effectiveIntensity
                legDeg = side * 28f
                footFreq *= 1.55f
                footAmp = (0.24f * effectiveIntensity).coerceIn(0.1f, 0.27f)
            }
            DanceMovement.BREAKDANCE_FREEZE -> {
                tiltDeg = side * 26f
                stageDy = 14f * travelReach
                squashKick = -3.8f * effectiveIntensity
                freezeSec = 0.24f
                footAmp = 0.02f
                poseVal = 1f
            }
            DanceMovement.HEADBANG_PUMP -> {
                hop = 95f * p.hopScale * effectiveIntensity
                squashKick = 5.6f * p.squashScale * effectiveIntensity
                tiltDeg = side * 21f * p.tiltScale
                antDeg = -side * 32f * p.antennaScale
            }
            DanceMovement.WALTZ_SWAY_TURN -> {
                val theta = (beatIndex + beatPhase) * (PI.toFloat() / 3f)
                stageDx = sin(theta) * 66f * travelReach
                stageDy = -cos(theta) * 18f * travelReach
                hop = 105f * p.hopScale * effectiveIntensity
                tiltDeg = cos(theta) * 15f * p.tiltScale
                poseVal = 0.7f
            }
            DanceMovement.HIP_HOP_BOUNCE_LOW -> {
                stageDy = 18f * travelReach
                hop = 75f * p.hopScale * effectiveIntensity
                squashKick = 6.2f * p.squashScale * effectiveIntensity
                tiltDeg = side * 14f * p.tiltScale
                legDeg = side * 22f
            }
            DanceMovement.STAR_JUMP_BURST -> {
                stageDy = -28f * travelReach
                hop = 265f * p.hopScale * effectiveIntensity
                squashKick = -4.5f * effectiveIntensity
                legDeg = side * 32f
                antDeg = -side * 30f * p.antennaScale
                poseVal = 1f
            }
            DanceMovement.SHIMMY_SHAKE_FAST -> {
                squashKick = side * 4.2f * effectiveIntensity
                tiltDeg = side * 13f * p.tiltScale
                antDeg = side * 32f * p.antennaScale
                footFreq *= 1.65f
                armWaveAmp *= 1.35f
            }
            DanceMovement.VOCAL_SING_GROOVE -> {
                stageDx = sin((beatIndex + beatPhase) * 1.1f) * 34f * travelReach
                hop = 82f * p.hopScale * effectiveIntensity
                tiltDeg = side * 12f * p.tiltScale
                antDeg = -side * 16f * p.antennaScale
                poseVal = 0.45f + 0.4f * vocalPulse
            }
            DanceMovement.GLIDE_STEP_CROSS -> {
                stageDx = side * 86f * travelReach
                stageDy = -8f * travelReach
                legDeg = -side * 24f
                tiltDeg = -side * 13f * p.tiltScale
                footAmp = (0.18f * effectiveIntensity).coerceIn(0.08f, 0.25f)
            }
            DanceMovement.FLAMENCO_STOMP_CLAP -> {
                hop = 140f * p.hopScale * effectiveIntensity
                squashKick = 6.5f * p.squashScale * effectiveIntensity
                tiltDeg = -side * 15f * p.tiltScale
                poseVal = 0.9f
            }
            DanceMovement.SKANK_STEP_SKATE -> {
                stageDx = side * 74f * travelReach
                stageDy = (if (barBeat % 2 == 0) -12f else 10f) * travelReach
                hop = 130f * p.hopScale * effectiveIntensity
                legDeg = side * 26f
                tiltDeg = -side * 16f * p.tiltScale
            }
            DanceMovement.TORNADO_TWIRL -> {
                hop = 225f * p.hopScale * effectiveIntensity
                squashKick = 5.4f * p.squashScale * effectiveIntensity
                tiltDeg = side * 20f * p.tiltScale
                spin = true
                poseVal = 1f
            }
            DanceMovement.DOUBLE_BOUNCE_POP -> {
                hop = 155f * p.hopScale * effectiveIntensity
                squashKick = 5.8f * p.squashScale * effectiveIntensity
                tiltDeg = side * 16f * p.tiltScale
                legDeg = side * 20f
            }
        }

        // Layer 3: Procedural Arm Choreography Pattern (10 patterns)
        val (pArmL, pArmR) = armAnglesForPattern(phrase.armPattern, movement, side, barBeat, effectiveIntensity, p)
        armL = pArmL
        armR = pArmR

        // Layer 4: Procedural Footwork Pattern Modulation (8 modes)
        when (phrase.footworkPattern) {
            FootworkPattern.TWO_STEP_SHUFFLE -> { /* baseline bounce */ }
            FootworkPattern.HEEL_TOE_TAP -> {
                footFreq *= 1.18f
                legDeg += side * 6f
            }
            FootworkPattern.RUNNING_MAN_PUMP -> {
                footFreq *= 1.38f
                footAmp = (footAmp * 1.2f).coerceIn(0.05f, 0.27f)
            }
            FootworkPattern.SKATE_GLIDE_STEPS -> {
                stageDx *= 1.12f
                legDeg -= side * 10f
            }
            FootworkPattern.TIPTOE_FLUTTER -> {
                footFreq *= 1.5f
                footAmp = (footAmp * 0.72f).coerceIn(0.03f, 0.2f)
            }
            FootworkPattern.STOMP_MARCH -> {
                squashKick += 1.4f * effectiveIntensity
                footFreq *= 0.88f
                footAmp = (footAmp * 1.25f).coerceIn(0.06f, 0.27f)
            }
            FootworkPattern.CRISS_CROSS_PIVOT -> {
                legDeg = -side * (absOf(legDeg).coerceAtLeast(18f))
            }
            FootworkPattern.MOONWALK_SLIP -> {
                legDeg -= side * 14f
                squashKick *= 0.85f
            }
        }

        // Layer 5: Procedural Flair Pattern (Ear/Tail/Antenna counterpoint - 8 modes)
        when (phrase.flairPattern) {
            FlairPattern.WHIP_ANTENNA -> antDeg += -side * 12f * p.antennaScale
            FlairPattern.TAIL_FAN_WAVE -> poseVal = (poseVal + 0.35f * sin(beatIndex * 1.2f)).coerceIn(-1f, 1f)
            FlairPattern.DOUBLE_NOD -> tiltDeg = (tiltDeg * 1.15f).coerceIn(-29f, 29f)
            FlairPattern.PAUSE_HOLD_POSE -> if (barBeat == 3 && mediaVolume < 0.8f) freezeSec = maxOf(freezeSec, 0.16f)
            FlairPattern.CHEEK_BOUNCE_POP -> squashKick += 1.1f * p.squashScale
            FlairPattern.EAR_TWITCH_SYNC -> antDeg = (antDeg * 1.22f + side * 10f).coerceIn(-44f, 44f)
            FlairPattern.HIP_SWIVEL_ACCENT -> stageDx = (stageDx + side * 14f).coerceIn(-118f, 118f)
            FlairPattern.GLIDE_FLOAT_HOLD -> stageDy = (stageDy - 8f).coerceIn(-46f, 46f)
        }

        // Layer 6: Look-Ahead Pre-Beat Anticipation Dip (on decoded local tracks before drop/strong kick)
        if (upcomingAnticipation && !isQuiet && freezeSec <= 0f) {
            squashKick -= 1.6f * p.squashScale
            stageDy = (stageDy + 6f).coerceIn(-46f, 46f)
        }

        if (kind == PetKind.BEEP && style == DanceStyle.ROBOT) {
            tiltDeg = side * 18f
        }

        // Motion Sense 2.0 cooperative dance modulation
        val motionMult = if (nowMs < motionImpulseBoostUntilMs) 1f + motionEnergyBoost * 0.4f else 1f + motionEnergyBoost * 0.2f
        stageDx = (stageDx + motionTiltBiasX * 26f).coerceIn(-118f, 118f)
        hop *= motionMult
        armWaveAmp = (armWaveAmp * motionMult).coerceIn(0f, 44f)

        val runner: () -> Unit = {
            if (!sim.held && !sim.sleeping && sim.trick != Trick.BATHROOM_PEE && sim.trick != Trick.BATHROOM_POOP) {
                sim.wakeForCompanion()
                sim.applyMusicBeat(
                    hopPower = hop,
                    squashKick = squashKick,
                    tiltDeg = tiltDeg,
                    antennaDeg = antDeg,
                    legsDeg = legDeg,
                    poseVal = poseVal,
                    armL = armL,
                    armR = armR,
                    bpmHz = bpmHz,
                    speedFactor = speedFactor,
                    styleHint = style.ordinal,
                    freezeDurSec = freezeSec,
                    triggerSpin = spin,
                    stageDxDp = stageDx,
                    stageDyDp = stageDy,
                    armWaveAmp = armWaveAmp,
                    footLiftFreq = footFreq,
                    footLiftAmp = footAmp,
                    vocalPulse = vocalPulse,
                    mouthShape = mouthShape,
                    eyeMode = eyeMode,
                    beatPhaseHint = beatPhase
                )

                // Real-time 2-pet song-sync: buddy dances to the exact same local/media song beat!
                val buddy = buddySimRef
                val buddyCfg = settings.companion.buddy
                if (buddy != null && buddyCfg.enabled && buddyCfg.dancingTogetherEnabled &&
                    !buddy.held && !buddy.sleeping &&
                    buddy.trick != Trick.BATHROOM_PEE && buddy.trick != Trick.BATHROOM_POOP
                ) {
                    buddy.wakeForCompanion()
                    buddy.applyMusicBeat(
                        hopPower = hop,
                        squashKick = squashKick,
                        tiltDeg = -tiltDeg,
                        antennaDeg = -antDeg,
                        legsDeg = -legDeg,
                        poseVal = poseVal,
                        armL = armR,
                        armR = armL,
                        bpmHz = bpmHz,
                        speedFactor = speedFactor,
                        styleHint = style.ordinal,
                        freezeDurSec = freezeSec,
                        triggerSpin = spin,
                        stageDxDp = -stageDx,
                        stageDyDp = stageDy,
                        armWaveAmp = armWaveAmp,
                        footLiftFreq = footFreq,
                        footLiftAmp = footAmp,
                        vocalPulse = vocalPulse,
                        mouthShape = mouthShape,
                        eyeMode = eyeMode,
                        beatPhaseHint = beatPhase
                    )
                    if (isDrop && settings.power != PetPower.SAVER && buddy.petKind != PetKind.PACK && buddy.trick == Trick.NONE) {
                        buddy.special()
                    }
                } else if (buddy != null && buddy.musicDancing) {
                    buddy.stopMusicChoreography()
                }

                // Drop special trick & particle accents (throttled and respectful of Battery Saver)
                if (isDrop && companion.specialOnDrops && nowMs - lastDropSpecialMs >= 4200L) {
                    lastDropSpecialMs = nowMs
                    if (settings.power != PetPower.SAVER) {
                        if (kind != PetKind.PACK && sim.trick == Trick.NONE) {
                            sim.special()
                        } else if (settings.effects && companion.beatParticleEffects) {
                            sim.fxBurst(p.fxVariant, 6, sim.x, sim.y - sim.r * 0.4f, 150f, 1.1f, 6.5f, upBias = 50f)
                        }
                    }
                    if (kind == PetKind.PACK && nowMs - lastPackBeatMs >= 350L) {
                        lastPackBeatMs = nowMs
                        PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.DANCE_DROP, 2400L)
                    }
                } else if (kind == PetKind.PACK && nowMs - lastPackBeatMs >= 450L) {
                    if (movement == DanceMovement.DROP_SPECIAL || movement == DanceMovement.CHORUS_COMBO ||
                        movement == DanceMovement.DEEP_SQUASH_JUMP || movement == DanceMovement.ALTERNATING_SWAY ||
                        movement == DanceMovement.VICTORY_LEAP || movement == DanceMovement.SIDE_SHUFFLE ||
                        movement == DanceMovement.ZIGZAG_HOP || movement == DanceMovement.FIGURE_8_GROOVE
                    ) {
                        lastPackBeatMs = nowMs
                        val key = when (movement) {
                            DanceMovement.DEEP_SQUASH_JUMP,
                            DanceMovement.SPIN_FLOURISH,
                            DanceMovement.VICTORY_LEAP,
                            DanceMovement.ZIGZAG_HOP -> PetPackAnimationMapper.UtilityAnimKey.DANCE_JUMP
                            DanceMovement.ALTERNATING_SWAY,
                            DanceMovement.FIGURE_8_GROOVE,
                            DanceMovement.MOONWALK_GLIDE -> PetPackAnimationMapper.UtilityAnimKey.DANCE_GROOVE
                            DanceMovement.CHORUS_COMBO -> PetPackAnimationMapper.UtilityAnimKey.DANCE_DROP
                            else -> PetPackAnimationMapper.UtilityAnimKey.DANCE_BOUNCE
                        }
                        if (sim.trick == Trick.NONE) {
                            PetPackAnimationMapper.applyToSim(sim, key, durationMs = 2200L)
                        }
                    }
                }

                // Volume-aware throttled particle & drop-confetti effects (disabled in Battery Saver or muted volume)
                if (settings.effects &&
                    companion.beatParticleEffects &&
                    companion.mediaReactiveFx &&
                    settings.power != PetPower.SAVER &&
                    mediaVolume > 0.12f &&
                    nowMs - lastParticleMs >= if (settings.power == PetPower.BALANCED) 520L else if (mediaVolume >= 0.72f) 240L else 320L
                ) {
                    when {
                        isDrop || movement == DanceMovement.VICTORY_LEAP -> {
                            lastParticleMs = nowMs
                            sim.confettiBurst(if (mediaVolume >= 0.72f) 24 else 14)
                            sim.fxBurst(p.fxVariant, if (mediaVolume >= 0.72f) 8 else 5, sim.x, sim.y - sim.r * 0.5f, 155f, 1.1f, 6.5f, upBias = 50f)
                        }
                        isBuildup || movement == DanceMovement.BUILDUP_RISER_CHARGE -> {
                            lastParticleMs = nowMs
                            sim.burst(P_SPARKLE, if (buildupLevel >= 0.7f || mediaVolume >= 0.65f) 5 else 3)
                        }
                        isBassline || movement == DanceMovement.BASSLINE_SHAKE -> {
                            lastParticleMs = nowMs
                            sim.burst(P_SPARKLE, if (mediaVolume >= 0.65f) 4 else 2)
                        }
                        isQuiet && rmsEnergy > 0.005f && beatIndex % 2 == 0 -> {
                            lastParticleMs = nowMs
                            sim.burst(P_HEART, 2)
                        }
                        movement == DanceMovement.CHORUS_COMBO || movement == DanceMovement.HEAVY_BASS_DROP -> {
                            lastParticleMs = nowMs
                            sim.burst(P_SPARKLE, if (settings.power == PetPower.BALANCED) 2 else if (mediaVolume >= 0.72f) 4 else 2)
                        }
                        beatIndex % 2 == 0 && mediaVolume >= 0.45f -> {
                            lastParticleMs = nowMs
                            sim.burst(P_SPARKLE, if (mediaVolume >= 0.75f) 3 else 2)
                        }
                    }
                }

                val energeticBeat = !isQuiet && !isPause && (isDrop || isBassline || isBuildup || movement != DanceMovement.QUIET_SWAY)
                accumulateOverDanceExertion(
                    isEnergetic = energeticBeat,
                    effectiveIntensity = effectiveIntensity,
                    mediaVolume = mediaVolume,
                    nowMs = nowMs,
                    sim = sim
                )
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) runner() else mainHandler.post(runner)
    }

    internal fun accumulateOverDanceExertion(
        isEnergetic: Boolean,
        effectiveIntensity: Float,
        mediaVolume: Float,
        nowMs: Long,
        sim: PetSim,
        forcePeeChanceForTest: Boolean = false
    ) {
        val stepMs = if (lastHeatUpdateMs > 0L && nowMs > lastHeatUpdateMs) {
            (nowMs - lastHeatUpdateMs).coerceIn(50L, 1200L)
        } else 400L
        lastHeatUpdateMs = nowMs

        val companion = currentSettings.companion
        if (companion.danceHeatEnabled) {
            if (isEnergetic && mediaVolume > 0.15f) {
                val delta = (stepMs / 1000f) * 0.022f * effectiveIntensity.coerceIn(0.6f, 1.5f)
                danceHeatLevel = (danceHeatLevel + delta).coerceIn(0f, 1f)
            } else {
                danceHeatLevel = (danceHeatLevel - (stepMs / 1000f) * 0.015f).coerceIn(0f, 1f)
            }
            sim.danceHeatLevel = danceHeatLevel

            if (danceHeatLevel >= 0.72f && (lastHeatTriggerMs == 0L || nowMs - lastHeatTriggerMs >= 45_000L)) {
                lastHeatTriggerMs = nowMs
                onOverDanceHeatTriggered?.invoke(danceHeatLevel)
            }
        } else {
            danceHeatLevel = 0f
            sim.danceHeatLevel = 0f
        }

        if (companion.dancePeeEnabled) {
            if (isEnergetic && mediaVolume > 0.15f) {
                accumulatedHeavyDanceMs += stepMs
            }
            if (accumulatedHeavyDanceMs >= 42_000L && (lastPeeTriggerMs == 0L || nowMs - lastPeeTriggerMs >= 120_000L)) {
                if (forcePeeChanceForTest || Random.nextFloat() < 0.22f) {
                    lastPeeTriggerMs = nowMs
                    accumulatedHeavyDanceMs = 0L
                    onOverDancePeeTriggered?.invoke()
                }
            }
        } else {
            accumulatedHeavyDanceMs = 0L
        }
    }

    private fun stageTargetForTrajectory(
        trajectory: StageTrajectory,
        beatIndex: Int,
        barBeat: Int,
        phraseStep: Int,
        beatPhase: Float,
        reach: Float
    ): Pair<Float, Float> {
        val side = if (beatIndex % 2 == 0) 1f else -1f
        val r = reach.coerceIn(0.15f, 1.45f)
        return when (trajectory) {
            StageTrajectory.TWO_STEP_SLIDE -> (if (barBeat < 2) 55f else -55f) * r to 0f
            StageTrajectory.BOX_SQUARE -> {
                val dx = if (barBeat == 0 || barBeat == 1) 48f else -48f
                val dy = if (barBeat == 1 || barBeat == 2) 22f else -22f
                dx * r to dy * r
            }
            StageTrajectory.FIGURE_INFINITY -> {
                val ang = (phraseStep + beatPhase) * (PI.toFloat() / 4f)
                sin(ang) * 74f * r to sin(ang * 2f) * 26f * r
            }
            StageTrajectory.DIAGONAL_V -> {
                val dx = when (barBeat) {
                    0 -> -58f
                    1 -> 0f
                    2 -> 58f
                    else -> 0f
                }
                val dy = if (barBeat == 1 || barBeat == 3) 22f else -18f
                dx * r to dy * r
            }
            StageTrajectory.MOONWALK_DRIFT -> (-75f + (phraseStep * 21f)) * r to 6f * side * r
            StageTrajectory.ZIGZAG_TRAVEL -> (side * 68f) * r to (if (barBeat < 2) -20f else 20f) * r
            StageTrajectory.STAGE_PENDULUM -> sin((beatIndex + beatPhase) * 0.9f) * 72f * r to -8f * r
            StageTrajectory.CIRCULAR_ORBIT -> {
                val a = (phraseStep + beatPhase) * (PI.toFloat() / 4f)
                cos(a) * 58f * r to sin(a) * 24f * r
            }
            StageTrajectory.CRISS_CROSS -> (if (barBeat % 2 == 0) -60f else 60f) * r to (if (barBeat < 2) -18f else 18f) * r
            StageTrajectory.CENTER_POCKET -> side * 18f * r to -4f * r
            StageTrajectory.DOUBLE_STEP_HOLD -> (if (barBeat in 0..1) 62f else if (barBeat == 2) 0f else -62f) * r to 0f
            StageTrajectory.ENERGETIC_BOUND -> (side * 82f) * r to (sin(beatIndex * 1.3f) * 24f) * r
            StageTrajectory.STAR_PENTAGRAM -> {
                val pts = arrayOf(0f to -28f, 64f to 22f, -72f to -6f, 72f to -6f, -64f to 22f)
                val pt = pts[phraseStep % pts.size]
                pt.first * r to pt.second * r
            }
            StageTrajectory.WAVE_SLALOM -> {
                val ang = (phraseStep + beatPhase) * (PI.toFloat() / 2.5f)
                sin(ang) * 80f * r to cos(ang * 1.5f) * 22f * r
            }
            StageTrajectory.DIAMOND_FOUR_CORNER -> {
                val dx = when (barBeat) { 0 -> 0f; 1 -> 66f; 2 -> 0f; else -> -66f }
                val dy = when (barBeat) { 0 -> -26f; 1 -> 0f; 2 -> 26f; else -> 0f }
                dx * r to dy * r
            }
            StageTrajectory.SIDE_TO_SIDE_SPRINT -> (side * 90f) * r to (cos(phraseStep * 0.8f) * 14f) * r
        }
    }

    private fun armAnglesForPattern(
        pattern: ArmPattern,
        movement: DanceMovement,
        side: Float,
        barBeat: Int,
        intensity: Float,
        p: PetDancePersonality
    ): Pair<Float, Float> {
        if (movement == DanceMovement.FREEZE_POSE ||
            movement == DanceMovement.ROBOT_LOCK_POP ||
            movement == DanceMovement.BREAKDANCE_FREEZE
        ) {
            return (if (side > 0f) -96f else 18f) to (if (side < 0f) -96f else 18f)
        }
        val amp = intensity.coerceIn(0.4f, 1.4f)
        return when (pattern) {
            ArmPattern.DISCO_ALTERNATING -> {
                if (side > 0f) (-96f * amp to 20f) else (20f to -96f * amp)
            }
            ArmPattern.WINDMILL_WAVE -> {
                (-55f - 35f * sin(barBeat * 1.5f)) * amp to (-55f + 35f * sin(barBeat * 1.5f)) * amp
            }
            ArmPattern.SYMMETRIC_PUMP -> {
                (-48f * amp * p.armSymmetry + side * 20f) to (-48f * amp * p.armSymmetry - side * 20f)
            }
            ArmPattern.ROBOT_RIGHT_ANGLE -> {
                if (barBeat % 2 == 0) (-88f to -12f) else (-12f to -88f)
            }
            ArmPattern.KAWAII_FLUTTER -> {
                (-36f + side * 26f) to (-36f - side * 26f)
            }
            ArmPattern.CLAP_ON_BEAT -> {
                if (barBeat % 2 == 0) (-62f * amp to -62f * amp) else (-22f to -22f)
            }
            ArmPattern.CONDUCTOR_SWEEP -> {
                val sweep = sin(barBeat * 1.4f) * 40f * amp
                (-52f + sweep) to (-52f - sweep)
            }
            ArmPattern.HEADPHONE_DJ_HOLD -> {
                if (side > 0f) (-105f to -28f * amp) else (-28f * amp to -105f)
            }
            ArmPattern.FIST_PUMP_ALTERNATE -> {
                if (barBeat % 2 == 0) (-94f * amp to 10f) else (10f to -94f * amp)
            }
            ArmPattern.WAVE_RIPPLE -> {
                val s = sin(barBeat * 1.8f) * 32f * amp
                (-44f + s) to (-44f - s * 0.7f)
            }
        }
    }

    private fun resolveMouthShape(
        isQuiet: Boolean,
        isDrop: Boolean,
        isChorus: Boolean,
        vocalPulse: Float,
        harmonicity: Float,
        faceMode: FaceDanceMode,
        beatIndex: Int
    ): Int = when {
        isQuiet -> 3 // soft hum / whistling o
        isDrop -> 1 // wide hype mouth
        faceMode == FaceDanceMode.WHISTLE_HUM_GROOVE -> 3
        faceMode == FaceDanceMode.ENERGETIC_O_MOUTH -> if (vocalPulse >= 0.35f) 1 else 2
        vocalPulse >= 0.45f && harmonicity >= 0.35f -> if (beatIndex % 3 == 0) 1 else 2
        isChorus -> 2
        else -> 0
    }

    private fun resolveEyeMode(
        isQuiet: Boolean,
        isDrop: Boolean,
        isChorus: Boolean,
        isBuildup: Boolean,
        isBassline: Boolean,
        style: DanceStyle,
        faceMode: FaceDanceMode,
        beatIndex: Int
    ): Int = when {
        isDrop -> 3 // starry hype eyes!
        isQuiet -> 4 // calm vibing closed arcs
        isBuildup -> 1 // rhythmic focused look left-right
        isBassline && beatIndex % 2 == 0 -> 2 // cheeky wink!
        style == DanceStyle.KAWAII || faceMode == FaceDanceMode.WINK_ON_BEAT -> 2
        isChorus || faceMode == FaceDanceMode.HAPPY_SINGING -> 0
        faceMode == FaceDanceMode.STARRY_DROPS -> 3
        faceMode == FaceDanceMode.VIBING_CLOSED_ARCS -> 4
        faceMode == FaceDanceMode.RHYTHM_EYE_TRACK || style == DanceStyle.ROBOT -> 1
        else -> if (beatIndex % 4 == 3) 2 else 0
    }

    private fun absOf(v: Float): Float = if (v < 0f) -v else v

    private fun triggerTransitionAccent() {
        val sim = simRef ?: return
        if (priorityResolver.resolveAmbientState().priority < EventPriority.MEDIA_DANCE) return
        val vol = currentMediaVolume()
        val runner = {
            if (!sim.held && !sim.sleeping) {
                transitionMoodApplied = true
                sim.setMood(Mood.HAPPY, 1.8f)
                sim.jump(120f + 100f * vol)
                if (currentSettings.effects && currentSettings.companion.beatParticleEffects &&
                    currentSettings.power != PetPower.SAVER && vol > 0.25f
                ) {
                    sim.burst(P_SPARKLE, if (vol >= 0.7f) 4 else 2)
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) runner() else mainHandler.post(runner)
    }

    private fun postToSim(block: (PetSim) -> Unit) {
        val sim = simRef ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) block(sim) else mainHandler.post { block(sim) }
    }

    internal enum class StageTrajectory {
        TWO_STEP_SLIDE,
        BOX_SQUARE,
        FIGURE_INFINITY,
        DIAGONAL_V,
        MOONWALK_DRIFT,
        ZIGZAG_TRAVEL,
        STAGE_PENDULUM,
        CIRCULAR_ORBIT,
        CRISS_CROSS,
        CENTER_POCKET,
        DOUBLE_STEP_HOLD,
        ENERGETIC_BOUND,
        STAR_PENTAGRAM,
        WAVE_SLALOM,
        DIAMOND_FOUR_CORNER,
        SIDE_TO_SIDE_SPRINT
    }

    internal enum class ArmPattern {
        DISCO_ALTERNATING,
        WINDMILL_WAVE,
        SYMMETRIC_PUMP,
        ROBOT_RIGHT_ANGLE,
        KAWAII_FLUTTER,
        CLAP_ON_BEAT,
        CONDUCTOR_SWEEP,
        HEADPHONE_DJ_HOLD,
        FIST_PUMP_ALTERNATE,
        WAVE_RIPPLE
    }

    internal enum class FootworkPattern {
        TWO_STEP_SHUFFLE,
        HEEL_TOE_TAP,
        RUNNING_MAN_PUMP,
        SKATE_GLIDE_STEPS,
        TIPTOE_FLUTTER,
        STOMP_MARCH,
        CRISS_CROSS_PIVOT,
        MOONWALK_SLIP
    }

    internal enum class FlairPattern {
        WHIP_ANTENNA,
        TAIL_FAN_WAVE,
        DOUBLE_NOD,
        PAUSE_HOLD_POSE,
        CHEEK_BOUNCE_POP,
        EAR_TWITCH_SYNC,
        HIP_SWIVEL_ACCENT,
        GLIDE_FLOAT_HOLD
    }

    internal enum class FaceDanceMode {
        HAPPY_SINGING,
        WINK_ON_BEAT,
        STARRY_DROPS,
        VIBING_CLOSED_ARCS,
        RHYTHM_EYE_TRACK,
        WHISTLE_HUM_GROOVE,
        ENERGETIC_O_MOUTH,
        CHEEKY_GRIN_BOUNCE,
        ROBOT_PIXEL_PULSE,
        SOFT_SMILE_SWAY
    }

    internal data class DancePhrase(
        val name: String,
        val style: DanceStyle,
        val moves: List<DanceMovement>,
        val betweenBeatMove: DanceMovement,
        val trajectory: StageTrajectory,
        val armPattern: ArmPattern,
        val footworkPattern: FootworkPattern,
        val flairPattern: FlairPattern,
        val faceMode: FaceDanceMode
    )

    internal fun phraseForBar(
        bar: Int,
        style: DanceStyle,
        energy: Float,
        trackHint: String?
    ): DancePhrase {
        val seed = (bar * 1103515245 + (trackHint?.hashCode() ?: 0) * 17 + style.ordinal * 31) and 0x7fffffff
        val highEnergy = energy >= 0.70f
        val quietEnergy = energy <= 0.25f

        val pool: List<DanceMovement> = when {
            quietEnergy -> listOf(
                DanceMovement.QUIET_SWAY, DanceMovement.KAWAII_WIGGLE, DanceMovement.SHOULDER_SHIMMY,
                DanceMovement.SMALL_BOUNCE, DanceMovement.FIGURE_8_GROOVE, DanceMovement.WALTZ_SWAY_TURN,
                DanceMovement.VOCAL_SING_GROOVE
            )
            style == DanceStyle.ROBOT -> listOf(
                DanceMovement.ROBOT_LOCK_POP, DanceMovement.SNARE_SNAP, DanceMovement.BOX_STEP,
                DanceMovement.FREEZE_POSE, DanceMovement.HEAVY_BASS_DROP, DanceMovement.BREAKDANCE_FREEZE,
                DanceMovement.DOUBLE_BOUNCE_POP
            )
            style == DanceStyle.DISCO -> listOf(
                DanceMovement.DISCO_POINT_SWEEP, DanceMovement.SIDE_SHUFFLE, DanceMovement.CHARLESTON_KICK,
                DanceMovement.FIGURE_8_GROOVE, DanceMovement.BOX_STEP, DanceMovement.CRISS_CROSS_HOP,
                DanceMovement.GLIDE_STEP_CROSS, DanceMovement.TORNADO_TWIRL, DanceMovement.SKANK_STEP_SKATE
            )
            style == DanceStyle.GROOVE -> listOf(
                DanceMovement.MOONWALK_GLIDE, DanceMovement.MOONWALK_SPIN, DanceMovement.FIGURE_8_GROOVE,
                DanceMovement.SIDE_SHUFFLE, DanceMovement.BODY_ROLL_WAVE, DanceMovement.HIP_HOP_BOUNCE_LOW,
                DanceMovement.VOCAL_SING_GROOVE, DanceMovement.HEAVY_BASS_DROP, DanceMovement.SALSA_TWIST
            )
            style == DanceStyle.KAWAII -> listOf(
                DanceMovement.KAWAII_WIGGLE, DanceMovement.SMALL_BOUNCE, DanceMovement.SHOULDER_SHIMMY,
                DanceMovement.SIDE_SHUFFLE, DanceMovement.HI_HAT_TICK, DanceMovement.VOCAL_SING_GROOVE,
                DanceMovement.WALTZ_SWAY_TURN, DanceMovement.SHIMMY_SHAKE_FAST
            )
            style == DanceStyle.ENERGETIC || style == DanceStyle.CRAZY || highEnergy -> listOf(
                DanceMovement.ZIGZAG_HOP, DanceMovement.CRISS_CROSS_HOP, DanceMovement.VICTORY_LEAP,
                DanceMovement.CHARLESTON_KICK, DanceMovement.DEEP_SQUASH_JUMP, DanceMovement.SPIN_FLOURISH,
                DanceMovement.CHORUS_COMBO, DanceMovement.MOONWALK_SPIN, DanceMovement.SHUFFLE_RUNNING_MAN,
                DanceMovement.STAR_JUMP_BURST, DanceMovement.HEADBANG_PUMP, DanceMovement.TORNADO_TWIRL,
                DanceMovement.FLAMENCO_STOMP_CLAP, DanceMovement.DOUBLE_BOUNCE_POP
            )
            else -> listOf(
                DanceMovement.SIDE_SHUFFLE, DanceMovement.BOX_STEP, DanceMovement.FIGURE_8_GROOVE,
                DanceMovement.SMALL_BOUNCE, DanceMovement.SHOULDER_SHIMMY, DanceMovement.CHARLESTON_KICK,
                DanceMovement.DEEP_SQUASH_JUMP, DanceMovement.SALSA_TWIST, DanceMovement.BODY_ROLL_WAVE,
                DanceMovement.GLIDE_STEP_CROSS, DanceMovement.SKANK_STEP_SKATE, DanceMovement.VOCAL_SING_GROOVE,
                DanceMovement.HIP_HOP_BOUNCE_LOW
            )
        }

        val m0 = pool[(seed) % pool.size]
        val m1 = pool[(seed / 3 + 1) % pool.size]
        val m2 = pool[(seed / 7 + 2) % pool.size]
        val m3 = pool[(seed / 11 + 3) % pool.size]
        val trajList = if (quietEnergy) {
            listOf(
                StageTrajectory.CENTER_POCKET,
                StageTrajectory.STAGE_PENDULUM,
                StageTrajectory.FIGURE_INFINITY,
                StageTrajectory.WAVE_SLALOM
            )
        } else {
            StageTrajectory.entries
        }
        val traj = trajList[(seed / 5) % trajList.size]
        val arms = when (style) {
            DanceStyle.ROBOT -> if (bar % 2 == 0) ArmPattern.ROBOT_RIGHT_ANGLE else ArmPattern.HEADPHONE_DJ_HOLD
            DanceStyle.DISCO -> if (bar % 2 == 0) ArmPattern.DISCO_ALTERNATING else ArmPattern.FIST_PUMP_ALTERNATE
            DanceStyle.KAWAII -> if (bar % 2 == 0) ArmPattern.KAWAII_FLUTTER else ArmPattern.CLAP_ON_BEAT
            else -> ArmPattern.entries[(seed / 13) % ArmPattern.entries.size]
        }
        val footwork = FootworkPattern.entries[(seed / 19) % FootworkPattern.entries.size]
        val flair = FlairPattern.entries[(seed / 17) % FlairPattern.entries.size]
        val faceMode = FaceDanceMode.entries[(seed / 23) % FaceDanceMode.entries.size]

        val phraseTitle = when (traj) {
            StageTrajectory.MOONWALK_DRIFT -> "Moonwalk Stage Slide"
            StageTrajectory.FIGURE_INFINITY -> "Figure-8 Groove"
            StageTrajectory.BOX_SQUARE -> "Box-Step Sequence"
            StageTrajectory.CIRCULAR_ORBIT -> "Stage Orbit Dance"
            StageTrajectory.ZIGZAG_TRAVEL -> "Zig-Zag Footwork"
            StageTrajectory.CRISS_CROSS -> "Criss-Cross Shuffle"
            StageTrajectory.DIAGONAL_V -> "V-Step Showcase"
            StageTrajectory.ENERGETIC_BOUND -> "High-Energy Jumps"
            StageTrajectory.DOUBLE_STEP_HOLD -> "Two-Step & Freeze"
            StageTrajectory.STAGE_PENDULUM -> "Pendulum Sway"
            StageTrajectory.TWO_STEP_SLIDE -> "Stage Two-Step"
            StageTrajectory.CENTER_POCKET -> "Vocal Pocket Groove"
            StageTrajectory.STAR_PENTAGRAM -> "Star-Step Formation"
            StageTrajectory.WAVE_SLALOM -> "Wave Slalom Glide"
            StageTrajectory.DIAMOND_FOUR_CORNER -> "Diamond Floor Work"
            StageTrajectory.SIDE_TO_SIDE_SPRINT -> "Stage Sprint Shuffle"
        }

        return DancePhrase(
            name = phraseTitle,
            style = style,
            moves = listOf(m0, m1, m2, m3),
            betweenBeatMove = m1,
            trajectory = traj,
            armPattern = arms,
            footworkPattern = footwork,
            flairPattern = flair,
            faceMode = faceMode
        )
    }

    internal data class PetDancePersonality(
        val hopScale: Float,
        val squashScale: Float,
        val tiltScale: Float,
        val antennaScale: Float,
        val basePose: Float,
        val excitedPose: Float,
        val quietPose: Float,
        val armSymmetry: Float,
        val fxVariant: Int
    )

    internal fun personalityFor(kind: PetKind): PetDancePersonality = when (kind) {
        PetKind.GEMMY -> PetDancePersonality(1.08f, 1.0f, 1.0f, 1.25f, 0f, 0.4f, 0f, 1.0f, 0)
        PetKind.KITSU -> PetDancePersonality(1.12f, 0.9f, 1.15f, 1.2f, 0.45f, 1.0f, -0.25f, 0.9f, 1)
        PetKind.FROST -> PetDancePersonality(0.84f, 1.35f, 0.88f, 1.1f, 0f, 0.2f, 0f, 0.75f, 1)
        PetKind.BEEP -> PetDancePersonality(0.92f, 0.8f, 1.3f, 1.35f, 0f, 0.5f, 0f, 1.15f, 1)
        PetKind.MOCHI -> PetDancePersonality(1.02f, 1.05f, 1.1f, 1.15f, 0.5f, 1.0f, 0.2f, 1.05f, 1)
        PetKind.CINDER -> PetDancePersonality(1.16f, 0.95f, 1.05f, 1.1f, 0f, 0.8f, 0f, 0.95f, 1)
        PetKind.MIST -> PetDancePersonality(0.75f, 0.7f, 1.35f, 1.4f, 0f, 0.5f, 0f, 0.9f, 1)
        PetKind.LOTL -> PetDancePersonality(0.95f, 1.1f, 1.05f, 1.25f, 0.35f, 1.0f, -0.2f, 0.85f, 1)
        PetKind.PACK -> PetDancePersonality(1.0f, 1.0f, 1.0f, 1.0f, 0f, 0.6f, 0f, 1.0f, com.example.pet.P_FX)
    }
}
