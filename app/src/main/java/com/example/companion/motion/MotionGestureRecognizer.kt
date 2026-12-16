/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.motion

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin, zero-allocation sliding-window gesture recognizer operating on [MotionSignalProcessor.ProcessedSample].
 *
 * Classifies Shake (9 patterns), Tilt (8 patterns), Rotation & Upside-Down (8 patterns),
 * Honest Short Linear-Acceleration Impulses (8 patterns), Stillness / Surface-vs-Handheld / Pickup (3 patterns),
 * and Compound Multi-Motion Sequences (8 patterns).
 */
class MotionGestureRecognizer {

    data class Output(
        var shakeIntensity: Float = 0f,
        var stillnessScore: Float = 0f,
        var count: Int = 0
    ) {
        val events: Array<PetMotionEvent?> = Array(8) { null }

        fun clearEvents() {
            count = 0
        }

        fun add(e: PetMotionEvent) {
            if (count < events.size) {
                events[count++] = e
            }
        }
    }

    val output = Output()

    // Shake detection state
    private var shakePeakCount = 0
    private var shakeStartMs = 0L
    private var lastShakePeakMs = 0L
    private var lastShakeDirX = 0
    private var lastShakeDirY = 0
    private var lastShakeDirZ = 0
    private var shakeMaxMag = 0f
    private var shakeSumAbsX = 0f
    private var shakeSumAbsY = 0f
    private var shakeSumAbsZ = 0f
    private var inShakePeak = false
    private var lastShakeEmitMs = 0L
    private var continuousShakeLastEmitMs = 0L

    // Tilt detection state
    private var lastTiltDir = MotionDirection.NONE
    private var tiltHoldStartMs = 0L
    private var lastTiltEmitMs = 0L
    private var prevRelRoll = 0f
    private var prevRelPitch = 0f
    private var prevTiltTimeMs = 0L
    private var tiltFlipCount = 0
    private var tiltFlipWindowStartMs = 0L
    private var lastTiltPolarityX = 0
    private var lastAltTiltEmitMs = 0L
    private var lastTiltPolarityY = 0
    private var tiltPitchFlips = 0
    private var tiltPitchWindowStartMs = 0L

    // Rotation & upside-down state
    private var cumRotZRad = 0f
    private var cumRotWindowStartMs = 0L
    private var lastRotSampleMs = 0L
    private var lastRotEmitMs = 0L
    private var lastHalfTurnEmitMs = 0L
    private var lastFullCircleEmitMs = 0L
    private var wasUpsideDown = false

    // Linear impulse state
    private var impulseStartMs = 0L
    private var impulsePeakMag = 0f
    private var impulseDir = MotionDirection.NONE
    private var lastImpulseEmitMs = 0L
    private var repeatedImpulseCount = 0
    private var repeatedImpulseStartMs = 0L
    private var hadRecentStrongImpulse = false
    private var strongImpulseAtMs = 0L

    // Stillness & pickup state
    private var stillWindowStartMs = 0L
    private var surfaceStillEmitted = false
    private var handheldStillEmitted = false
    private var wasStillRecently = false
    private var stillEnergyAccum = 0f
    private var stillSamples = 0
    private var lastPickupAtMs = 0L

    // Compound gesture memory
    private var lastShakeEventAtMs = 0L
    private var lastDoubleShakeAtMs = 0L
    private var doubleShakePauseChecked = false
    private var lastRotateEventAtMs = 0L
    private var lastFullCircleAtMs = 0L
    private var lastCompoundEmitMs = 0L

    fun reset() {
        shakePeakCount = 0
        shakeStartMs = 0L
        lastShakePeakMs = 0L
        shakeMaxMag = 0f
        shakeSumAbsX = 0f
        shakeSumAbsY = 0f
        shakeSumAbsZ = 0f
        inShakePeak = false
        lastShakeEmitMs = 0L
        continuousShakeLastEmitMs = 0L
        lastTiltDir = MotionDirection.NONE
        tiltHoldStartMs = 0L
        lastTiltEmitMs = 0L
        prevTiltTimeMs = 0L
        tiltFlipCount = 0
        tiltFlipWindowStartMs = 0L
        lastTiltPolarityX = 0
        lastAltTiltEmitMs = 0L
        lastTiltPolarityY = 0
        tiltPitchFlips = 0
        tiltPitchWindowStartMs = 0L
        cumRotZRad = 0f
        cumRotWindowStartMs = 0L
        lastRotSampleMs = 0L
        lastRotEmitMs = 0L
        lastHalfTurnEmitMs = 0L
        lastFullCircleEmitMs = 0L
        wasUpsideDown = false
        impulseStartMs = 0L
        impulsePeakMag = 0f
        impulseDir = MotionDirection.NONE
        lastImpulseEmitMs = 0L
        repeatedImpulseCount = 0
        hadRecentStrongImpulse = false
        stillWindowStartMs = 0L
        surfaceStillEmitted = false
        handheldStillEmitted = false
        wasStillRecently = false
        stillEnergyAccum = 0f
        stillSamples = 0
        lastPickupAtMs = 0L
        lastShakeEventAtMs = 0L
        lastDoubleShakeAtMs = 0L
        doubleShakePauseChecked = false
        lastRotateEventAtMs = 0L
        lastFullCircleAtMs = 0L
        lastCompoundEmitMs = 0L
        output.shakeIntensity = 0f
        output.stillnessScore = 0f
        output.clearEvents()
    }

    fun process(sample: MotionSignalProcessor.ProcessedSample, settings: MotionSenseSettings): Output {
        output.clearEvents()
        val now = sample.timestampMs
        if (now <= 0L) return output

        val freqScale = settings.reactionFrequency.cooldownScale
        processShake(sample, settings, freqScale, now)
        processTilt(sample, settings, freqScale, now)
        processRotation(sample, settings, freqScale, now)
        processTranslation(sample, settings, freqScale, now)
        processStillnessAndPickup(sample, settings, now)
        processCompounds(sample, settings, now)
        return output
    }

    private fun processShake(
        s: MotionSignalProcessor.ProcessedSample,
        cfg: MotionSenseSettings,
        freqScale: Float,
        now: Long
    ) {
        val sens = cfg.shakeSensitivity.coerceIn(0.4f, 1.8f)
        // Higher sensitivity lowers threshold
        val gentleThresh = 4.2f / sens
        val strongThresh = 14.5f / sens
        val mag = s.linMag

        output.shakeIntensity = ((mag - 1.5f) / (16f / sens)).coerceIn(0f, 1f)

        if (mag > gentleThresh) {
            if (!inShakePeak) {
                inShakePeak = true
                if (now - lastShakePeakMs > 540L) {
                    shakePeakCount = 0
                    shakeStartMs = now
                    shakeMaxMag = 0f
                    shakeSumAbsX = 0f
                    shakeSumAbsY = 0f
                    shakeSumAbsZ = 0f
                    lastShakeDirX = 0
                    lastShakeDirY = 0
                    lastShakeDirZ = 0
                }
                val sx = if (abs(s.linX) > 2f) if (s.linX > 0) 1 else -1 else 0
                val sy = if (abs(s.linY) > 2f) if (s.linY > 0) 1 else -1 else 0
                val sz = if (abs(s.linZ) > 2f) if (s.linZ > 0) 1 else -1 else 0
                val reversed = (sx != 0 && sx != lastShakeDirX) ||
                    (sy != 0 && sy != lastShakeDirY) ||
                    (sz != 0 && sz != lastShakeDirZ) ||
                    shakePeakCount == 0
                if (reversed) {
                    shakePeakCount++
                    lastShakePeakMs = now
                    lastShakeDirX = sx
                    lastShakeDirY = sy
                    lastShakeDirZ = sz
                }
            }
            shakeMaxMag = max(shakeMaxMag, mag)
            shakeSumAbsX += abs(s.linX)
            shakeSumAbsY += abs(s.linY)
            shakeSumAbsZ += abs(s.linZ)

            // Continuous shake detection while sustaining high agitation >= 1.25s
            if (cfg.shakeEnabled && shakePeakCount >= 4 && now - shakeStartMs >= 1250L &&
                now - continuousShakeLastEmitMs >= (1200L * freqScale).toLong()
            ) {
                continuousShakeLastEmitMs = now
                lastShakeEventAtMs = now
                val dir = dominantShakeAxis()
                emit(
                    MotionEventType.SHAKE_CONTINUOUS, dir,
                    intensity = (shakeMaxMag / (20f / sens)).coerceIn(0.4f, 1f),
                    durationMs = now - shakeStartMs,
                    confidence = 0.90f,
                    s = s
                )
            }
        } else if (mag < gentleThresh * 0.55f) {
            inShakePeak = false
        }

        // Finalize finite shake burst once motion settles briefly (280ms quiet after last peak)
        if (cfg.shakeEnabled && shakePeakCount > 0 && now - lastShakePeakMs in 260L..700L &&
            now - lastShakeEmitMs >= (650L * freqScale).toLong()
        ) {
            val peaks = shakePeakCount
            val dur = (lastShakePeakMs - shakeStartMs).coerceAtLeast(100L)
            val maxM = shakeMaxMag
            val axisDir = dominantShakeAxis()
            shakePeakCount = 0
            lastShakeEmitMs = now
            lastShakeEventAtMs = now

            val intensity = (maxM / (18f / sens)).coerceIn(0.25f, 1f)
            val primaryType = when {
                maxM >= strongThresh && peaks >= 2 -> MotionEventType.SHAKE_STRONG
                peaks >= 3 && dur < 1100L -> MotionEventType.SHAKE_TRIPLE
                peaks == 2 -> {
                    lastDoubleShakeAtMs = now
                    doubleShakePauseChecked = false
                    MotionEventType.SHAKE_DOUBLE
                }
                maxM < gentleThresh * 1.7f -> MotionEventType.SHAKE_GENTLE
                else -> MotionEventType.SHAKE_SINGLE
            }
            emit(primaryType, axisDir, intensity, dur, confidence = 0.88f, s = s)

            // Also report axis classification if clearly directional or irregular
            val axisType = when (axisDir) {
                MotionDirection.HORIZONTAL -> MotionEventType.SHAKE_HORIZONTAL
                MotionDirection.VERTICAL -> MotionEventType.SHAKE_VERTICAL
                MotionDirection.IRREGULAR -> MotionEventType.SHAKE_IRREGULAR
                else -> null
            }
            if (axisType != null && peaks >= 2) {
                emit(axisType, axisDir, intensity, dur, confidence = 0.80f, s = s)
            }
        }
    }

    private fun dominantShakeAxis(): MotionDirection {
        val tot = (shakeSumAbsX + shakeSumAbsY + shakeSumAbsZ).coerceAtLeast(0.01f)
        val fx = shakeSumAbsX / tot
        val fy = shakeSumAbsY / tot
        return when {
            fx > 0.54f -> MotionDirection.HORIZONTAL
            fy > 0.54f -> MotionDirection.VERTICAL
            else -> MotionDirection.IRREGULAR
        }
    }

    private fun processTilt(
        s: MotionSignalProcessor.ProcessedSample,
        cfg: MotionSenseSettings,
        freqScale: Float,
        now: Long
    ) {
        if (!cfg.tiltEnabled || s.rotationSuppressed) return

        val sens = cfg.tiltSensitivity.coerceIn(0.4f, 1.8f)
        val enterDeg = 16f / sens
        val swingEnterDeg = (12.5f / sens).coerceAtLeast(8f)
        val maxTilt = max(abs(s.relRollDeg), abs(s.relPitchDeg))
        val dir = if (maxTilt >= enterDeg) s.tiltDirection else MotionDirection.NONE

        val rollRateDegS = if (prevTiltTimeMs > 0L && now > prevTiltTimeMs) {
            abs(s.relRollDeg - prevRelRoll) / ((now - prevTiltTimeMs) / 1000f)
        } else 0f
        val pitchRateDegS = if (prevTiltTimeMs > 0L && now > prevTiltTimeMs) {
            abs(s.relPitchDeg - prevRelPitch) / ((now - prevTiltTimeMs) / 1000f)
        } else 0f
        prevRelRoll = s.relRollDeg
        prevRelPitch = s.relPitchDeg
        prevTiltTimeMs = now

        val lowLinearMotion = s.linMag <= 11.5f
        if (dir != lastTiltDir) {
            lastTiltDir = dir
            if (lowLinearMotion && dir != MotionDirection.NONE && dir != MotionDirection.UPSIDE_DOWN) {
                tiltHoldStartMs = now
                if (now - lastTiltEmitMs >= (550L * freqScale).toLong()) {
                    lastTiltEmitMs = now
                    val directional = when (dir) {
                        MotionDirection.LEFT -> MotionEventType.TILT_LEFT
                        MotionDirection.RIGHT -> MotionEventType.TILT_RIGHT
                        MotionDirection.FORWARD -> MotionEventType.TILT_FORWARD
                        MotionDirection.BACKWARD -> MotionEventType.TILT_BACKWARD
                        else -> null
                    }
                    val intensity = (maxTilt / 45f).coerceIn(0.25f, 1f)
                    if (directional != null) {
                        emit(directional, dir, intensity, 0L, confidence = 0.9f, s = s)
                    }
                    val rate = max(rollRateDegS, pitchRateDegS)
                    if (rate > 110f / sens) {
                        emit(MotionEventType.TILT_SUDDEN, dir, intensity, 0L, confidence = 0.85f, s = s)
                    } else if (rate in 12f..65f) {
                        emit(MotionEventType.TILT_GRADUAL, dir, intensity, 0L, confidence = 0.8f, s = s)
                    }
                }
            }
        } else if (lowLinearMotion && dir != MotionDirection.NONE && dir != MotionDirection.UPSIDE_DOWN) {
            val heldMs = now - tiltHoldStartMs
            if (heldMs >= 1600L && now - lastTiltEmitMs >= (1800L * freqScale).toLong()) {
                lastTiltEmitMs = now
                emit(
                    MotionEventType.TILT_SUSTAINED, dir,
                    intensity = (maxTilt / 45f).coerceIn(0.3f, 1f),
                    durationMs = heldMs,
                    confidence = 0.88f,
                    s = s
                )
            }
        }

        // Always track alternating left-right tilts & forward-back swings even during energetic surfing motion
        val polX = when {
            s.relRollDeg > swingEnterDeg -> 1
            s.relRollDeg < -swingEnterDeg -> -1
            else -> 0
        }
        if (polX != 0 && polX != lastTiltPolarityX) {
            if (tiltFlipWindowStartMs == 0L || now - tiltFlipWindowStartMs > 2800L) {
                tiltFlipCount = 0
                tiltFlipWindowStartMs = now
            }
            lastTiltPolarityX = polX
            tiltFlipCount++
            if (tiltFlipCount == 2 && now - lastAltTiltEmitMs >= 700L) {
                lastAltTiltEmitMs = now
                emit(MotionEventType.TILT_ALTERNATING, MotionDirection.HORIZONTAL, 0.7f, now - tiltFlipWindowStartMs, 0.84f, s)
            }
        }
        val polY = when {
            s.relPitchDeg > swingEnterDeg -> 1
            s.relPitchDeg < -swingEnterDeg -> -1
            else -> 0
        }
        if (polY != 0 && polY != lastTiltPolarityY) {
            if (tiltPitchWindowStartMs == 0L || now - tiltPitchWindowStartMs > 2800L) {
                tiltPitchFlips = 0
                tiltPitchWindowStartMs = now
            }
            lastTiltPolarityY = polY
            tiltPitchFlips++
        }
    }

    private fun processRotation(
        s: MotionSignalProcessor.ProcessedSample,
        cfg: MotionSenseSettings,
        freqScale: Float,
        now: Long
    ) {
        if (!cfg.rotationEnabled) return
        if (s.rotationSuppressed) {
            lastRotSampleMs = now
            return
        }

        // Upside-down orientation
        if (s.isUpsideDown != wasUpsideDown) {
            wasUpsideDown = s.isUpsideDown
            emit(
                if (s.isUpsideDown) MotionEventType.UPSIDE_DOWN_ENTER else MotionEventType.UPSIDE_DOWN_EXIT,
                if (s.isUpsideDown) MotionDirection.UPSIDE_DOWN else MotionDirection.NONE,
                intensity = 0.9f,
                durationMs = 0L,
                confidence = 0.92f,
                s = s
            )
        }

        val sens = cfg.rotationSensitivity.coerceIn(0.4f, 1.8f)
        val gz = s.gyroZ
        if (lastRotSampleMs > 0L && now > lastRotSampleMs) {
            val dt = ((now - lastRotSampleMs) / 1000f).coerceIn(0.004f, 0.25f)
            if (abs(gz) > 0.45f / sens) {
                if (now - cumRotWindowStartMs > 2800L || (cumRotZRad * gz < 0f && abs(gz) > 1.0f)) {
                    cumRotZRad = 0f
                    cumRotWindowStartMs = now
                }
                cumRotZRad += gz * dt
                val absAngleDeg = abs(cumRotZRad) * 57.29578f
                val dir = if (cumRotZRad < 0f) MotionDirection.CLOCKWISE else MotionDirection.COUNTERCLOCKWISE

                if (absAngleDeg >= 310f && now - lastFullCircleEmitMs >= (900L * freqScale).toLong()) {
                    lastFullCircleEmitMs = now
                    lastHalfTurnEmitMs = now
                    lastRotEmitMs = now
                    lastRotateEventAtMs = now
                    lastFullCircleAtMs = now
                    cumRotZRad = 0f
                    emit(MotionEventType.ROTATE_FULL_CIRCLE, dir, 1.0f, now - cumRotWindowStartMs, 0.9f, s)
                } else if (absAngleDeg >= 160f && now - lastHalfTurnEmitMs >= (750L * freqScale).toLong()) {
                    lastHalfTurnEmitMs = now
                    lastRotEmitMs = now
                    lastRotateEventAtMs = now
                    emit(MotionEventType.ROTATE_HALF_TURN, dir, 0.78f, now - cumRotWindowStartMs, 0.85f, s)
                } else if (absAngleDeg >= 55f && now - lastRotEmitMs >= (650L * freqScale).toLong()) {
                    lastRotEmitMs = now
                    lastRotateEventAtMs = now
                    val cwType = if (dir == MotionDirection.CLOCKWISE) MotionEventType.ROTATE_CW else MotionEventType.ROTATE_CCW
                    val speedType = if (abs(gz) > 3.2f / sens) MotionEventType.ROTATE_FAST else MotionEventType.ROTATE_SLOW
                    val inten = (abs(gz) / (5.5f / sens)).coerceIn(0.3f, 1f)
                    emit(cwType, dir, inten, now - cumRotWindowStartMs, 0.86f, s)
                    emit(speedType, dir, inten, now - cumRotWindowStartMs, 0.82f, s)
                }
            } else if (now - cumRotWindowStartMs > 600L) {
                cumRotZRad *= 0.85f
            }
        }
        lastRotSampleMs = now
    }

    private fun processTranslation(
        s: MotionSignalProcessor.ProcessedSample,
        cfg: MotionSenseSettings,
        freqScale: Float,
        now: Long
    ) {
        if (!cfg.translationEnabled || s.rotationSuppressed) return
        val sens = cfg.translationSensitivity.coerceIn(0.4f, 1.8f)
        val thresh = 4.6f / sens
        val mag = s.linMag

        if (mag > thresh) {
            if (impulseStartMs == 0L) {
                impulseStartMs = now
                impulsePeakMag = mag
                impulseDir = classifyImpulseDirection(s)
            } else if (mag > impulsePeakMag) {
                impulsePeakMag = mag
                impulseDir = classifyImpulseDirection(s)
            }
            if (mag > 8.5f / sens) {
                hadRecentStrongImpulse = true
                strongImpulseAtMs = now
            }
        } else if (impulseStartMs > 0L) {
            val dur = now - impulseStartMs
            // Strictly short impulse (40ms .. 480ms), avoiding sustained tilt/shake confusion
            if (dur in 35L..480L && shakePeakCount <= 1 && now - lastImpulseEmitMs >= (550L * freqScale).toLong()) {
                lastImpulseEmitMs = now
                val type = when (impulseDir) {
                    MotionDirection.LEFT -> MotionEventType.IMPULSE_LEFT
                    MotionDirection.RIGHT -> MotionEventType.IMPULSE_RIGHT
                    MotionDirection.UP -> MotionEventType.IMPULSE_UP
                    MotionDirection.DOWN -> MotionEventType.IMPULSE_DOWN
                    MotionDirection.FORWARD -> MotionEventType.IMPULSE_FORWARD
                    MotionDirection.BACKWARD -> MotionEventType.IMPULSE_BACKWARD
                    else -> null
                }
                val inten = (impulsePeakMag / (14f / sens)).coerceIn(0.3f, 1f)
                if (type != null) {
                    emit(type, impulseDir, inten, dur, 0.80f, s)
                }
                if (now - repeatedImpulseStartMs > 1800L) {
                    repeatedImpulseCount = 0
                    repeatedImpulseStartMs = now
                }
                repeatedImpulseCount++
                if (repeatedImpulseCount >= 3) {
                    repeatedImpulseCount = 0
                    emit(MotionEventType.IMPULSE_REPEATED, impulseDir, inten, now - repeatedImpulseStartMs, 0.83f, s)
                }
            }
            impulseStartMs = 0L
            impulsePeakMag = 0f
            impulseDir = MotionDirection.NONE
        }

        // Sudden stop: strong linear impulse drops abruptly to near zero within 260ms
        if (hadRecentStrongImpulse && mag < 1.2f && now - strongImpulseAtMs in 60L..320L) {
            hadRecentStrongImpulse = false
            emit(MotionEventType.IMPULSE_SUDDEN_STOP, MotionDirection.NONE, 0.85f, now - strongImpulseAtMs, 0.82f, s)
        } else if (hadRecentStrongImpulse && now - strongImpulseAtMs > 500L) {
            hadRecentStrongImpulse = false
        }
    }

    private fun classifyImpulseDirection(s: MotionSignalProcessor.ProcessedSample): MotionDirection {
        val ax = abs(s.linX)
        val ay = abs(s.linY)
        val az = abs(s.linZ)
        return when {
            ax >= ay && ax >= az -> if (s.linX > 0f) MotionDirection.RIGHT else MotionDirection.LEFT
            ay >= ax && ay >= az -> if (s.linY > 0f) MotionDirection.UP else MotionDirection.DOWN
            else -> if (s.linZ > 0f) MotionDirection.FORWARD else MotionDirection.BACKWARD
        }
    }

    private fun processStillnessAndPickup(
        s: MotionSignalProcessor.ProcessedSample,
        cfg: MotionSenseSettings,
        now: Long
    ) {
        val sens = cfg.stillnessSensitivity.coerceIn(0.4f, 1.8f)
        val energy = s.linMag + s.gyroMag * 2.2f
        val stillThreshold = 0.65f / sens
        val pickupThreshold = 2.6f / sens

        val isQuiet = energy < stillThreshold
        if (isQuiet) {
            if (stillWindowStartMs == 0L) {
                stillWindowStartMs = now
                stillEnergyAccum = 0f
                stillSamples = 0
            }
            stillEnergyAccum += energy
            stillSamples++
            val stillDur = now - stillWindowStartMs
            output.stillnessScore = (stillDur / 2500f).coerceIn(0f, 1f)

            if (cfg.stillnessPickupEnabled && stillDur >= 1600L && stillSamples >= 4) {
                val avgEnergy = stillEnergyAccum / stillSamples
                wasStillRecently = true
                // Flat table stillness: tiny avg energy + relatively flat pitch/roll
                if (!surfaceStillEmitted && avgEnergy < 0.22f && abs(s.relRollDeg) < 15f && abs(s.relPitchDeg) < 18f) {
                    surfaceStillEmitted = true
                    emit(MotionEventType.STILL_SURFACE, MotionDirection.NONE, 0.2f, stillDur, 0.91f, s)
                } else if (!handheldStillEmitted && avgEnergy >= 0.22f) {
                    handheldStillEmitted = true
                    emit(MotionEventType.STILL_HANDHELD, MotionDirection.NONE, 0.35f, stillDur, 0.84f, s)
                }
            }
        } else {
            if (cfg.stillnessPickupEnabled && wasStillRecently && energy >= pickupThreshold && now - lastPickupAtMs > 1800L) {
                lastPickupAtMs = now
                wasStillRecently = false
                emit(MotionEventType.PHONE_PICKED_UP, MotionDirection.UP, min(1f, energy / 8f), 0L, 0.89f, s)
            }
            stillWindowStartMs = 0L
            stillEnergyAccum = 0f
            stillSamples = 0
            surfaceStillEmitted = false
            handheldStillEmitted = false
            output.stillnessScore = max(0f, output.stillnessScore - 0.18f)
        }
    }

    private fun processCompounds(
        s: MotionSignalProcessor.ProcessedSample,
        cfg: MotionSenseSettings,
        now: Long
    ) {
        if (!cfg.compoundEnabled || now - lastCompoundEmitMs < 900L) return

        // 1. Shake + Rotate
        if (lastShakeEventAtMs > 0L && lastRotateEventAtMs > 0L &&
            abs(lastShakeEventAtMs - lastRotateEventAtMs) < 950L &&
            now - max(lastShakeEventAtMs, lastRotateEventAtMs) < 300L
        ) {
            lastCompoundEmitMs = now
            lastShakeEventAtMs = 0L
            lastRotateEventAtMs = 0L
            emit(MotionEventType.COMPOUND_SHAKE_ROTATE, MotionDirection.NONE, 0.9f, 950L, 0.87f, s)
            return
        }

        // 2. Tilt left-right-left surf (check before generic tilt+shake so brisk swings always trigger surfing)
        if (tiltFlipCount >= 3 && tiltFlipWindowStartMs > 0L && now - tiltFlipWindowStartMs <= 2800L) {
            val swingDur = now - tiltFlipWindowStartMs
            tiltFlipCount = 0
            tiltFlipWindowStartMs = 0L
            lastCompoundEmitMs = now
            emit(MotionEventType.COMPOUND_TILT_SWING_LRL, MotionDirection.HORIZONTAL, 0.82f, swingDur, 0.86f, s)
            return
        }

        // 3. Tilt forward-backward surf
        if (tiltPitchFlips >= 2 && tiltPitchWindowStartMs > 0L && now - tiltPitchWindowStartMs <= 2800L) {
            val swingDur = now - tiltPitchWindowStartMs
            tiltPitchFlips = 0
            tiltPitchWindowStartMs = 0L
            lastCompoundEmitMs = now
            emit(MotionEventType.COMPOUND_TILT_PITCH_FB, MotionDirection.FORWARD, 0.78f, swingDur, 0.82f, s)
            return
        }

        // 4. Tilt + Shake
        val tiltForCombo = if (lastTiltDir != MotionDirection.NONE) lastTiltDir else s.tiltDirection
        if (lastShakeEventAtMs > 0L && now - lastShakeEventAtMs < 480L &&
            tiltForCombo != MotionDirection.NONE && tiltForCombo != MotionDirection.UPSIDE_DOWN
        ) {
            lastCompoundEmitMs = now
            lastShakeEventAtMs = 0L
            emit(MotionEventType.COMPOUND_TILT_SHAKE, tiltForCombo, 0.85f, 450L, 0.85f, s)
            return
        }

        // 5. Double shake + short pause
        if (!doubleShakePauseChecked && lastDoubleShakeAtMs > 0L && now - lastDoubleShakeAtMs in 550L..1200L && s.linMag < 1.3f) {
            doubleShakePauseChecked = true
            lastCompoundEmitMs = now
            emit(MotionEventType.COMPOUND_DOUBLE_SHAKE_PAUSE, MotionDirection.NONE, 0.8f, now - lastDoubleShakeAtMs, 0.84f, s)
            return
        }

        // 6. Circular motion + sudden stop
        if (lastFullCircleAtMs > 0L && now - lastFullCircleAtMs < 700L && s.gyroMag < 0.35f && s.linMag < 1.2f) {
            lastFullCircleAtMs = 0L
            lastCompoundEmitMs = now
            emit(MotionEventType.COMPOUND_CIRCLE_STOP, MotionDirection.NONE, 0.92f, 700L, 0.86f, s)
            return
        }

        // 7. Shake then sudden stillness
        if (lastShakeEventAtMs > 0L && now - lastShakeEventAtMs in 450L..1400L && output.stillnessScore > 0.35f && s.linMag < 0.7f) {
            lastShakeEventAtMs = 0L
            lastCompoundEmitMs = now
            emit(MotionEventType.COMPOUND_SHAKE_STILL, MotionDirection.NONE, 0.75f, 900L, 0.84f, s)
            return
        }

        // 8. Phone pickup + gentle rotate
        if (lastPickupAtMs > 0L && lastRotateEventAtMs > lastPickupAtMs && now - lastPickupAtMs < 1800L) {
            lastPickupAtMs = 0L
            lastCompoundEmitMs = now
            emit(MotionEventType.COMPOUND_PICKUP_ROTATE, MotionDirection.NONE, 0.76f, 1200L, 0.85f, s)
        }
    }

    private fun emit(
        type: MotionEventType,
        dir: MotionDirection,
        intensity: Float,
        durationMs: Long,
        confidence: Float,
        s: MotionSignalProcessor.ProcessedSample
    ) {
        output.add(
            PetMotionEvent(
                type = type,
                direction = dir,
                intensity = intensity.coerceIn(0f, 1f),
                durationMs = durationMs.coerceAtLeast(0L),
                confidence = confidence.coerceIn(0f, 1f),
                timestampMs = s.timestampMs,
                pitchDeg = s.relPitchDeg,
                rollDeg = s.relRollDeg,
                angularSpeedRadS = s.gyroMag
            )
        )
    }
}
