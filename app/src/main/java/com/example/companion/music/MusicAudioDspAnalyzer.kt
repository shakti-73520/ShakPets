/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Allocation-free Real-Time DSP Music Analysis Engine (Radix-2 Cooley-Tukey FFT + Hann window +
 * multi-band Spectral Flux onset detection + Inter-Onset Interval (IOI) BPM estimation).
 *
 * Original Kotlin implementation written natively for GPLv3 compatibility, drawing on standard
 * spectral-flux onset and BeatRoot/IOI tempo-induction techniques evaluated from open-source DSP
 * research (TarsosDSP, aubio, JTransforms). Zero external binary dependencies.
 */
class MusicAudioDspAnalyzer(
    val fftSize: Int = 1024,
    val sampleRateHz: Int = 44_100
) {
    init {
        require(fftSize >= 256 && (fftSize and (fftSize - 1)) == 0) {
            "fftSize must be a power of 2 >= 256"
        }
    }

    data class FrameAnalysis(
        val timestampMs: Long,
        val rms: Float,
        val kickBassEnergy: Float,
        val midSnareEnergy: Float,
        val trebleHiHatEnergy: Float,
        val spectralFlux: Float,
        val beatDetected: Boolean,
        val strongBeat: Boolean,
        val eventType: MusicalEventType?,
        val estimatedBpm: Float?,
        val bpmConfidence: Float,
        val bpmTrend: Int,
        val isQuietPassage: Boolean,
        val isDrop: Boolean,
        val isChorus: Boolean,
        val beatPhase: Float,
        val spectralCentroidHz: Float = 0f,
        val isBuildup: Boolean = false,
        val buildupLevel: Float = 0f,
        val isBassline: Boolean = false,
        val basslineGroove: Float = 0f,
        val subBassEnergy: Float = 0f,
        val vocalEnergy: Float = 0f,
        val vocalPulse: Float = 0f,
        val percussivePunch: Float = 0f,
        val harmonicity: Float = 0f
    )

    private val halfBins = fftSize / 2
    private val real = FloatArray(fftSize)
    private val imag = FloatArray(fftSize)
    private val magnitudes = FloatArray(halfBins)
    private val prevMagnitudes = FloatArray(halfBins)

    // Precomputed Hann window & bit-reversal lookup for zero-alloc FFT
    private val hannWindow = FloatArray(fftSize) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1)))).toFloat()
    }
    private val bitRev = IntArray(fftSize).apply {
        val bits = Integer.numberOfTrailingZeros(fftSize)
        for (i in 0 until fftSize) {
            var x = i
            var r = 0
            repeat(bits) {
                r = (r shl 1) or (x and 1)
                x = x ushr 1
            }
            this[i] = r
        }
    }

    // Band bin ranges (at 44100 Hz / 1024 ≈ 43.07 Hz per bin)
    private val hzPerBin = sampleRateHz.toFloat() / fftSize.toFloat()
    private val kickLoBin = max(1, (25f / hzPerBin).roundToInt())
    private val subKickHiBin = max(kickLoBin + 1, (95f / hzPerBin).roundToInt())
    private val kickHiBin = max(subKickHiBin + 1, (240f / hzPerBin).roundToInt())
    private val midLoBin = kickHiBin + 1
    private val midHiBin = max(midLoBin + 1, (2000f / hzPerBin).roundToInt())
    private val vocalLoBin = max(midLoBin, (300f / hzPerBin).roundToInt())
    private val vocalHiBin = min(halfBins - 1, max(vocalLoBin + 2, (3400f / hzPerBin).roundToInt()))
    private val trebleLoBin = midHiBin + 1
    private val trebleHiBin = min(halfBins - 1, max(trebleLoBin + 1, (8500f / hzPerBin).roundToInt()))

    // Adaptive history buffers (fixed-size circular arrays, zero GC churn)
    private val fluxHistSize = 24
    private val fluxHistory = FloatArray(fluxHistSize)
    private val bassFluxHistory = FloatArray(fluxHistSize)
    private val midFluxHistory = FloatArray(fluxHistSize)
    private val trebleFluxHistory = FloatArray(fluxHistSize)
    private val rmsHistory = FloatArray(48)
    private val centroidHistory = FloatArray(24)
    private var histIdx = 0
    private var histCount = 0
    private var rmsHistIdx = 0
    private var rmsHistCount = 0

    // Beat / BPM / Riser / Bassline tracker state
    private val onsetTimesMs = LongArray(28)
    private var onsetHead = 0
    private var onsetCount = 0
    private val fastDrumTimesMs = LongArray(16)
    private var fastDrumHead = 0
    private var fastDrumCount = 0
    private var lastBeatMs = 0L
    private var lastStrongBeatMs = 0L
    private var lastDropMs = 0L
    private var lastHiHatMs = 0L
    private var lastFastDrumMs = 0L
    private var smoothedBpm: Float = 0f
    private var prevSmoothedBpm: Float = 0f
    private var bpmConfidence: Float = 0f
    private var recentBeatsInWindow = 0
    private var quietFrames = 0
    private var chorusScore = 0f
    private var buildupScore = 0f
    private var smoothedBass = 0f
    private var smoothedVocal = 0f
    private var prevVocalEnergy = 0f
    private var vocalPulseEnv = 0f
    private var bassBeatStreak = 0
    private var hadActiveBeatPause = false
    private var wasQuietBeforeDrop = false
    private var wasRisingBeforeDrop = false
    private var baselineRms = 0f

    // Reusable IOI histogram buckets for 60..190 BPM (index = bpm - 60)
    private val bpmHistogram = FloatArray(131)

    fun reset() {
        prevMagnitudes.fill(0f)
        fluxHistory.fill(0f)
        bassFluxHistory.fill(0f)
        midFluxHistory.fill(0f)
        trebleFluxHistory.fill(0f)
        rmsHistory.fill(0f)
        centroidHistory.fill(0f)
        histIdx = 0
        histCount = 0
        rmsHistIdx = 0
        rmsHistCount = 0
        onsetTimesMs.fill(0L)
        onsetHead = 0
        onsetCount = 0
        fastDrumTimesMs.fill(0L)
        fastDrumHead = 0
        fastDrumCount = 0
        lastBeatMs = 0L
        lastStrongBeatMs = 0L
        lastDropMs = 0L
        lastHiHatMs = 0L
        lastFastDrumMs = 0L
        smoothedBpm = 0f
        prevSmoothedBpm = 0f
        bpmConfidence = 0f
        recentBeatsInWindow = 0
        quietFrames = 0
        chorusScore = 0f
        buildupScore = 0f
        smoothedBass = 0f
        smoothedVocal = 0f
        prevVocalEnergy = 0f
        vocalPulseEnv = 0f
        bassBeatStreak = 0
        hadActiveBeatPause = false
        wasQuietBeforeDrop = false
        wasRisingBeforeDrop = false
        baselineRms = 0f
    }

    /**
     * Converts a 16-bit mono PCM buffer into floats (-1..1) and runs one DSP frame.
     */
    fun analyzePcm16(
        pcm: ShortArray,
        length: Int = min(pcm.size, fftSize),
        timestampMs: Long,
        sensitivity: BeatSensitivity = BeatSensitivity.MEDIUM
    ): FrameAnalysis {
        val count = min(length, fftSize)
        var sumSq = 0.0
        for (i in 0 until fftSize) {
            val s = if (i < count) (pcm[i] / 32768.0f) else 0f
            sumSq += (s * s).toDouble()
            real[i] = s * hannWindow[i]
            imag[i] = 0f
        }
        val rms = sqrt(sumSq / fftSize.toDouble()).toFloat().coerceIn(0f, 1f)
        return analyzePreparedFrame(rms, timestampMs, sensitivity)
    }

    /**
     * Runs one DSP frame from float mono samples (-1..1).
     */
    fun analyzeFloatSamples(
        samples: FloatArray,
        offset: Int = 0,
        length: Int = min(samples.size - offset, fftSize),
        timestampMs: Long,
        sensitivity: BeatSensitivity = BeatSensitivity.MEDIUM
    ): FrameAnalysis {
        val count = min(max(0, length), fftSize)
        var sumSq = 0.0
        for (i in 0 until fftSize) {
            val s = if (i < count) samples[offset + i].coerceIn(-1f, 1f) else 0f
            sumSq += (s * s).toDouble()
            real[i] = s * hannWindow[i]
            imag[i] = 0f
        }
        val rms = sqrt(sumSq / fftSize.toDouble()).toFloat().coerceIn(0f, 1f)
        return analyzePreparedFrame(rms, timestampMs, sensitivity)
    }

    private fun analyzePreparedFrame(
        rms: Float,
        timestampMs: Long,
        sensitivity: BeatSensitivity
    ): FrameAnalysis {
        computeFftInPlace()

        // Compute spectral magnitudes + multi-band energy + half-wave rectified spectral flux
        var totalFlux = 0f
        var bassFlux = 0f
        var midFlux = 0f
        var trebleFlux = 0f

        var kickEnergySum = 0f
        var subKickEnergySum = 0f
        var midEnergySum = 0f
        var vocalEnergySum = 0f
        var vocalPeakMag = 0f
        var trebleEnergySum = 0f
        var weightedFreqSum = 0f
        var magSum = 0f

        for (k in 1 until halfBins) {
            val mag = hypot(real[k], imag[k])
            magnitudes[k] = mag
            weightedFreqSum += (k * hzPerBin) * mag
            magSum += mag
            val diff = max(0f, mag - prevMagnitudes[k])
            totalFlux += diff
            when (k) {
                in kickLoBin..kickHiBin -> {
                    kickEnergySum += mag
                    if (k <= subKickHiBin) subKickEnergySum += mag
                    bassFlux += diff
                }
                in midLoBin..midHiBin -> {
                    midEnergySum += mag
                    midFlux += diff
                }
                in trebleLoBin..trebleHiBin -> {
                    trebleEnergySum += mag
                    trebleFlux += diff
                }
            }
            if (k in vocalLoBin..vocalHiBin) {
                vocalEnergySum += mag
                if (mag > vocalPeakMag) vocalPeakMag = mag
            }
            prevMagnitudes[k] = mag
        }

        val centroidHz = if (magSum > 0.001f) (weightedFreqSum / magSum).coerceIn(40f, 16_000f) else 0f
        val kickNorm = (kickEnergySum / ((kickHiBin - kickLoBin + 1) * 18f)).coerceIn(0f, 1f)
        val subBassNorm = (subKickEnergySum / ((subKickHiBin - kickLoBin + 1) * 22f)).coerceIn(0f, 1f)
        val midNorm = (midEnergySum / ((midHiBin - midLoBin + 1) * 10f)).coerceIn(0f, 1f)
        val trebleNorm = (trebleEnergySum / ((trebleHiBin - trebleLoBin + 1) * 6f)).coerceIn(0f, 1f)
        val vocalBins = (vocalHiBin - vocalLoBin + 1).coerceAtLeast(1)
        val vocalAvgMag = vocalEnergySum / vocalBins
        // Spectral peak-to-mean tonality separates singing/melodic formants from flat drum noise
        val harmonicity = if (vocalAvgMag > 0.01f) {
            ((vocalPeakMag / vocalAvgMag - 1.4f) / 10f).coerceIn(0f, 1f)
        } else 0f
        val rawVocalNorm = ((vocalAvgMag / 9.5f) * (0.45f + 0.55f * harmonicity)).coerceIn(0f, 1f)
        smoothedVocal = smoothedVocal * 0.72f + rawVocalNorm * 0.28f
        val vocalRise = max(0f, rawVocalNorm - prevVocalEnergy)
        prevVocalEnergy = rawVocalNorm
        vocalPulseEnv = max(
            vocalPulseEnv * 0.78f,
            (smoothedVocal * 0.65f + vocalRise * 2.4f).coerceIn(0f, 1f)
        )

        // Adaptive averages & slopes
        val avgFlux = averageBuffer(fluxHistory, histCount)
        val avgBassFlux = averageBuffer(bassFluxHistory, histCount)
        val avgMidFlux = averageBuffer(midFluxHistory, histCount)
        val avgTrebleFlux = averageBuffer(trebleFluxHistory, histCount)
        val avgRms = averageBuffer(rmsHistory, rmsHistCount)
        val avgCentroid = averageBuffer(centroidHistory, histCount)
        baselineRms = if (baselineRms == 0f) rms else (baselineRms * 0.96f + rms * 0.04f)
        smoothedBass = smoothedBass * 0.84f + kickNorm * 0.16f
        val percussivePunch = if (avgFlux > 0.2f) {
            ((totalFlux / (avgFlux * 1.9f)) * (1f - harmonicity * 0.35f)).coerceIn(0f, 1f)
        } else 0f

        fluxHistory[histIdx] = totalFlux
        bassFluxHistory[histIdx] = bassFlux
        midFluxHistory[histIdx] = midFlux
        trebleFluxHistory[histIdx] = trebleFlux
        centroidHistory[histIdx] = centroidHz
        histIdx = (histIdx + 1) % fluxHistSize
        if (histCount < fluxHistSize) histCount++

        rmsHistory[rmsHistIdx] = rms
        rmsHistIdx = (rmsHistIdx + 1) % rmsHistory.size
        if (rmsHistCount < rmsHistory.size) rmsHistCount++

        val quietNow = rms < 0.022f || (baselineRms > 0.06f && rms < baselineRms * 0.36f)
        if (quietNow) {
            quietFrames++
            if (quietFrames >= 6) wasQuietBeforeDrop = true
        } else {
            quietFrames = 0
        }

        val mult = sensitivity.fluxMultiplier
        val ready = histCount >= 4 && rms > 0.015f

        val isBassSpike = ready && bassFlux > max(avgBassFlux * mult, 1.8f)
        val isMidSpike = ready && midFlux > max(avgMidFlux * (mult * 1.05f), 2.2f)
        val isTrebleSpike = ready && trebleFlux > max(avgTrebleFlux * (mult * 1.15f), 1.4f)
        val isTotalSpike = ready && totalFlux > max(avgFlux * mult, 4.0f)

        if (ready && (isMidSpike || isTrebleSpike) && !isBassSpike && (timestampMs - lastFastDrumMs) >= 65L) {
            lastFastDrumMs = timestampMs
            fastDrumTimesMs[fastDrumHead] = timestampMs
            fastDrumHead = (fastDrumHead + 1) % fastDrumTimesMs.size
            if (fastDrumCount < fastDrumTimesMs.size) fastDrumCount++
        }

        // Count tight drum rolls in the last 1.2s for Build-up (Riser) classification
        var fastRollsRecent = 0
        for (i in 0 until fastDrumCount) {
            val t = fastDrumTimesMs[i]
            if (t > 0L && timestampMs - t <= 1_200L) fastRollsRecent++
        }
        val pitchRising = ready && avgCentroid > 180f && centroidHz > avgCentroid * 1.16f
        val energyClimbing = ready && rms >= avgRms * 1.04f && (midNorm + trebleNorm > kickNorm * 1.1f)
        val bassPulledBack = kickNorm < 0.34f
        if (!quietNow && ready && bassPulledBack && ((pitchRising && energyClimbing) || (fastRollsRecent >= 4 && centroidHz > 420f))) {
            buildupScore = min(1f, buildupScore + if (fastRollsRecent >= 5) 0.14f else 0.09f)
            if (buildupScore >= 0.42f) wasRisingBeforeDrop = true
        } else {
            buildupScore = max(0f, buildupScore - if (quietNow) 0.02f else 0.08f)
        }

        val sinceBeat = if (lastBeatMs == 0L) 10_000L else (timestampMs - lastBeatMs).coerceAtLeast(0L)
        val isRefractoryBeatReady = sinceBeat >= 175L

        var beatDetected = false
        var strongBeat = false
        var isDrop = false
        var eventType: MusicalEventType? = null

        // 1. Drop climax: beat and heavy bass slam in after a quiet bridge OR a rising build-up!
        val surgeOverMean = rms > max(0.14f, avgRms * 1.65f)
        if (ready && isBassSpike && surgeOverMean && (wasQuietBeforeDrop || wasRisingBeforeDrop || kickNorm > 0.44f) &&
            (timestampMs - lastDropMs) >= 4200L
        ) {
            isDrop = true
            wasQuietBeforeDrop = false
            wasRisingBeforeDrop = false
            buildupScore = 0f
            lastDropMs = timestampMs
            beatDetected = true
            strongBeat = true
            eventType = MusicalEventType.MUSIC_DROP
            recordBeatOnset(timestampMs)
        } else if (isRefractoryBeatReady && (isBassSpike || isTotalSpike || isMidSpike)) {
            beatDetected = true
            strongBeat = isBassSpike && (kickNorm > 0.25f || rms > avgRms * 1.18f)
            if (isBassSpike || kickNorm >= 0.28f) {
                bassBeatStreak = (bassBeatStreak + 1).coerceAtMost(12)
            } else {
                bassBeatStreak = max(0, bassBeatStreak - 1)
            }
            eventType = when {
                buildupScore >= 0.50f && !isBassSpike -> MusicalEventType.BUILDUP_RISER
                isBassSpike && kickNorm >= 0.32f -> MusicalEventType.STRONG_KICK
                isBassSpike -> MusicalEventType.BASS_HIT
                isMidSpike -> MusicalEventType.SNARE
                else -> MusicalEventType.REGULAR_BEAT
            }
            recordBeatOnset(timestampMs)
        } else if (isTrebleSpike && !quietNow && (timestampMs - lastHiHatMs) >= 110L && sinceBeat >= 80L) {
            lastHiHatMs = timestampMs
            eventType = if (buildupScore >= 0.50f) MusicalEventType.BUILDUP_RISER else MusicalEventType.HI_HAT
        }

        val isBuildup = buildupScore >= 0.48f && !isDrop && !quietNow
        val isBassline = !quietNow && !isBuildup && (
            (smoothedBass >= 0.23f && bassBeatStreak >= 2) ||
                (kickNorm >= 0.34f && rms >= 0.14f)
            )
        val basslineGroove = if (isBassline) (smoothedBass * 1.55f + kickNorm * 0.45f).coerceIn(0f, 1f) else (smoothedBass * 0.7f).coerceIn(0f, 1f)

        // 2. Build-up, Bassline groove, Beat pause or Quiet classification when no onset fired
        val expectedPeriodMs = if (smoothedBpm > 1f) (60_000f / smoothedBpm).toLong() else 550L
        if (eventType == null) {
            when {
                quietFrames >= 5 -> {
                    bassBeatStreak = 0
                    eventType = MusicalEventType.QUIET_PASSAGE
                }
                isBuildup -> {
                    eventType = MusicalEventType.BUILDUP_RISER
                }
                !quietNow && lastBeatMs > 0L && smoothedBpm > 1f &&
                    sinceBeat > (expectedPeriodMs * 1.75f).toLong() &&
                    !hadActiveBeatPause && rms < avgRms * 0.7f -> {
                    hadActiveBeatPause = true
                    eventType = MusicalEventType.BEAT_PAUSE
                }
                isBassline -> {
                    eventType = MusicalEventType.BASSLINE_GROOVE
                }
            }
        }
        if (beatDetected) {
            hadActiveBeatPause = false
            if (!isBuildup) wasQuietBeforeDrop = false
            if (strongBeat) lastStrongBeatMs = timestampMs
        }

        // Chorus tracking: sustained high energy + steady beats
        if (!quietNow && rms > 0.14f && bpmConfidence >= 0.35f) {
            chorusScore = min(1f, chorusScore + 0.045f)
        } else {
            chorusScore = max(0f, chorusScore - 0.03f)
        }
        val isChorus = chorusScore >= 0.65f
        if (eventType == MusicalEventType.STRONG_KICK && isChorus && rms > 0.24f && chorusScore < 0.72f) {
            eventType = MusicalEventType.CHORUS
        }

        val bpmTrend = when {
            smoothedBpm <= 1f || prevSmoothedBpm <= 1f -> 0
            smoothedBpm - prevSmoothedBpm >= 3.5f -> 1
            prevSmoothedBpm - smoothedBpm >= 3.5f -> -1
            else -> 0
        }

        val beatPhase = if (lastBeatMs > 0L && expectedPeriodMs > 0L) {
            (((timestampMs - lastBeatMs).coerceAtLeast(0L) % expectedPeriodMs).toFloat() / expectedPeriodMs.toFloat())
                .coerceIn(0f, 1f)
        } else 0f

        return FrameAnalysis(
            timestampMs = timestampMs,
            rms = rms,
            kickBassEnergy = kickNorm,
            midSnareEnergy = midNorm,
            trebleHiHatEnergy = trebleNorm,
            spectralFlux = totalFlux,
            beatDetected = beatDetected,
            strongBeat = strongBeat,
            eventType = eventType,
            estimatedBpm = if (smoothedBpm >= 55f && bpmConfidence >= 0.22f) smoothedBpm else null,
            bpmConfidence = bpmConfidence,
            bpmTrend = bpmTrend,
            isQuietPassage = quietFrames >= 4,
            isDrop = isDrop,
            isChorus = isChorus,
            beatPhase = beatPhase,
            spectralCentroidHz = centroidHz,
            isBuildup = isBuildup,
            buildupLevel = buildupScore,
            isBassline = isBassline,
            basslineGroove = basslineGroove,
            subBassEnergy = subBassNorm,
            vocalEnergy = smoothedVocal,
            vocalPulse = vocalPulseEnv,
            percussivePunch = percussivePunch,
            harmonicity = harmonicity
        )
    }

    private fun recordBeatOnset(timestampMs: Long) {
        lastBeatMs = timestampMs
        onsetTimesMs[onsetHead] = timestampMs
        onsetHead = (onsetHead + 1) % onsetTimesMs.size
        if (onsetCount < onsetTimesMs.size) onsetCount++
        recomputeBpm(timestampMs)
    }

    private fun recomputeBpm(nowMs: Long) {
        if (onsetCount < 4) return

        // Gather chronological onsets within the last 11 seconds
        bpmHistogram.fill(0f)
        val validTimes = LongArray(onsetCount)
        var n = 0
        for (i in 0 until onsetCount) {
            val idx = (onsetHead - 1 - i + onsetTimesMs.size) % onsetTimesMs.size
            val t = onsetTimesMs[idx]
            if (t > 0L && nowMs - t <= 11_000L) {
                validTimes[n++] = t
            }
        }
        if (n < 4) return

        var totalWeight = 0f
        for (i in 0 until n) {
            for (j in i + 1 until min(n, i + 5)) {
                val delta = abs(validTimes[i] - validTimes[j])
                if (delta in 240L..2200L) {
                    var bpm = 60_000f / delta.toFloat()
                    // Octave fold softly into human dance tempo range 65..180 BPM
                    while (bpm < 65f) bpm *= 2f
                    while (bpm > 180f) bpm /= 2f
                    val bucket = bpm.roundToInt().coerceIn(60, 190)
                    // Favor adjacent IOIs (j == i + 1) slightly higher
                    val w = if (j == i + 1) 1.5f else 0.7f
                    for (offset in -2..2) {
                        val b = (bucket + offset).coerceIn(60, 190)
                        val gaussian = w * (1f - abs(offset) * 0.28f)
                        bpmHistogram[b - 60] += gaussian
                        totalWeight += gaussian
                    }
                }
            }
        }

        if (totalWeight <= 0f) return
        var bestBpm = 120
        var bestScore = 0f
        for (b in 60..190) {
            val score = bpmHistogram[b - 60]
            if (score > bestScore) {
                bestScore = score
                bestBpm = b
            }
        }

        val conf = (bestScore / max(1.5f, totalWeight * 0.22f)).coerceIn(0f, 1f)
        bpmConfidence = bpmConfidence * 0.45f + conf * 0.55f
        if (smoothedBpm <= 1f) {
            smoothedBpm = bestBpm.toFloat()
            prevSmoothedBpm = smoothedBpm
        } else {
            prevSmoothedBpm = smoothedBpm * 0.92f + prevSmoothedBpm * 0.08f
            val alpha = if (conf >= 0.45f) 0.34f else 0.18f
            smoothedBpm = smoothedBpm * (1f - alpha) + bestBpm * alpha
        }
    }

    private fun averageBuffer(buf: FloatArray, count: Int): Float {
        if (count <= 0) return 0f
        var sum = 0f
        for (i in 0 until count) sum += buf[i]
        return sum / count.toFloat()
    }

    /**
     * Iterative in-place Radix-2 Cooley-Tukey FFT on [real] and [imag].
     */
    private fun computeFftInPlace() {
        for (i in 0 until fftSize) {
            val j = bitRev[i]
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= fftSize) {
            val half = len ushr 1
            val angleStep = (-2.0 * PI / len.toDouble())
            var start = 0
            while (start < fftSize) {
                for (k in 0 until half) {
                    val angle = angleStep * k
                    val wr = cos(angle).toFloat()
                    val wi = sin(angle).toFloat()
                    val evenIdx = start + k
                    val oddIdx = evenIdx + half
                    val or = real[oddIdx]
                    val oi = imag[oddIdx]
                    val tr = wr * or - wi * oi
                    val ti = wr * oi + wi * or
                    real[oddIdx] = real[evenIdx] - tr
                    imag[oddIdx] = imag[evenIdx] - ti
                    real[evenIdx] = real[evenIdx] + tr
                    imag[evenIdx] = imag[evenIdx] + ti
                }
                start += len
            }
            len = len shl 1
        }
    }
}

/**
 * Deterministic multi-genre synthesized PCM generator for both:
 * 1. The interactive "Test Dance" demo button in Music Settings (real DSP beat extraction on background thread).
 * 2. Acceptance tests covering Slow Romantic, Fast Dance, Electronic Drop, Bass-Heavy, Quiet, and Irregular rhythms.
 */
object MusicTestTrackSynthesizer {

    enum class Profile {
        SLOW_ROMANTIC_72,
        FAST_DANCE_132,
        ELECTRONIC_DROP,
        BASS_HEAVY_95,
        IRREGULAR_5_4,
        QUIET_AMBIENT,
        DEMO_SHOWCASE
    }

    fun generateWindow(
        profile: Profile,
        timeSec: Float,
        fftSize: Int = 1024,
        sampleRateHz: Int = 44_100
    ): FloatArray {
        val out = FloatArray(fftSize)
        val dt = 1f / sampleRateHz.toFloat()
        for (i in 0 until fftSize) {
            val t = timeSec + i * dt
            out[i] = synthesizeSample(profile, t)
        }
        return out
    }

    private fun synthesizeSample(profile: Profile, t: Float): Float {
        return when (profile) {
            Profile.SLOW_ROMANTIC_72 -> {
                val period = 60f / 72f
                val phase = (t % period) / period
                val kick = kickHit(phase, dur = 0.14f, freqEnd = 52f) * 0.45f
                val pad = sin(2.0 * PI * 220.0 * t).toFloat() * 0.12f
                (kick + pad).coerceIn(-1f, 1f)
            }
            Profile.FAST_DANCE_132 -> {
                val period = 60f / 132f
                val beatNum = (t / period).toInt()
                val phase = (t % period) / period
                val kick = kickHit(phase, dur = 0.12f, freqEnd = 58f) * 0.72f
                val snare = if (beatNum % 2 == 1) noiseBurst(phase, t, 0.08f) * 0.48f else 0f
                val hat = if (phase in 0.45f..0.55f) sin(2.0 * PI * 5800.0 * t).toFloat() * 0.22f else 0f
                (kick + snare + hat).coerceIn(-1f, 1f)
            }
            Profile.ELECTRONIC_DROP -> {
                // 0..1.4s intro groove -> 1.4..2.35s quiet break -> 2.35..3.35s Build-up (Riser: rising pitch + speeding snare) -> 3.35s+ Drop!
                when {
                    t < 1.35f -> {
                        val period = 60f / 104f
                        val p = (t % period) / period
                        kickHit(p, 0.1f, 65f) * 0.42f + sin(2.0 * PI * 220.0 * t).toFloat() * 0.08f
                    }
                    t < 2.25f -> {
                        sin(2.0 * PI * 320.0 * t).toFloat() * 0.015f // quiet tension breath
                    }
                    t < 3.30f -> {
                        val u = ((t - 2.25f) / 1.05f).coerceIn(0f, 1f)
                        val pitch = 380.0 + u * 2100.0
                        val rollHz = 3.5f + u * 9.5f
                        val rollPhase = (t * rollHz) % 1f
                        val snare = noiseBurst(rollPhase, t, 0.35f) * (0.28f + u * 0.48f)
                        val riser = sin(2.0 * PI * pitch * t).toFloat() * (0.14f + u * 0.32f)
                        (snare + riser).coerceIn(-1f, 1f)
                    }
                    else -> {
                        val period = 60f / 128f
                        val p = ((t - 3.30f) % period) / period
                        val sub = kickHit(p, 0.18f, 46f) * 0.94f
                        val bass = sin(2.0 * PI * 85.0 * t).toFloat() * (if (p < 0.48f) 0.52f else 0.18f)
                        val lead = sin(2.0 * PI * 1180.0 * t).toFloat() * (if (p < 0.25f) 0.25f else 0.05f)
                        (sub + bass + lead).coerceIn(-1f, 1f)
                    }
                }
            }
            Profile.BASS_HEAVY_95 -> {
                val period = 60f / 95f
                val p = (t % period) / period
                val sub = kickHit(p, 0.22f, 44f) * 0.95f + sin(2.0 * PI * 75.0 * t).toFloat() * 0.42f
                sub.coerceIn(-1f, 1f)
            }
            Profile.IRREGULAR_5_4 -> {
                // Irregular alternating onset spacing (0.35s, 0.62s, 0.40s, 0.78s...)
                val cycle = t % 2.15f
                val hit = when {
                    cycle < 0.09f -> kickHit(cycle / 0.09f, 0.9f, 55f)
                    cycle in 0.35f..0.44f -> kickHit((cycle - 0.35f) / 0.09f, 0.9f, 60f) * 0.75f
                    cycle in 0.97f..1.06f -> noiseBurst((cycle - 0.97f) / 0.09f, t, 0.9f) * 0.6f
                    cycle in 1.37f..1.46f -> kickHit((cycle - 1.37f) / 0.09f, 0.9f, 50f) * 0.85f
                    else -> 0f
                }
                (hit + sin(2.0 * PI * 260.0 * t).toFloat() * 0.04f).coerceIn(-1f, 1f)
            }
            Profile.QUIET_AMBIENT -> {
                (sin(2.0 * PI * 261.6 * t).toFloat() * 0.014f + sin(2.0 * PI * 329.6 * t).toFloat() * 0.01f)
            }
            Profile.DEMO_SHOWCASE -> {
                // Cycles every 12s through: Bassline + Vocal Groove -> Build-up (Riser) -> Quiet breath -> Massive Drop -> Vocal Chorus!
                val c = t % 12f
                val syllable = max(0f, sin(2.0 * PI * 3.1 * t).toFloat())
                val vocalMelody = (sin(2.0 * PI * (520.0 + 180.0 * sin(1.8 * t)) * t).toFloat() * 0.16f +
                    sin(2.0 * PI * 1040.0 * t).toFloat() * 0.08f) * syllable
                when {
                    c < 4.5f -> (synthesizeSample(Profile.BASS_HEAVY_95, c) * 0.85f + vocalMelody).coerceIn(-1f, 1f)
                    c < 8.5f -> synthesizeSample(Profile.ELECTRONIC_DROP, c - 3.6f)
                    else -> (synthesizeSample(Profile.FAST_DANCE_132, c - 8.5f) * 0.82f + vocalMelody * 1.25f).coerceIn(-1f, 1f)
                }
            }
        }
    }

    private fun kickHit(phase: Float, dur: Float, freqEnd: Float): Float {
        if (phase < 0f || phase > dur) return 0f
        val u = phase / dur
        val env = (1f - u) * (1f - u)
        val freq = freqEnd + 110f * (1f - u) * (1f - u)
        return sin(2.0 * PI * freq * (u * 0.06)).toFloat() * env
    }

    private fun noiseBurst(phase: Float, t: Float, dur: Float): Float {
        if (phase < 0f || phase > dur) return 0f
        val env = 1f - phase / dur
        val carrier = sin(2.0 * PI * 980.0 * t).toFloat() + sin(2.0 * PI * 1450.0 * t).toFloat() * 0.6f
        return (carrier * 0.6f * env)
    }
}
