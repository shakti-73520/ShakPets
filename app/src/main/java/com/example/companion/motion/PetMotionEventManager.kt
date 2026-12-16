/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.motion

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.companion.CompanionEventType
import com.example.companion.EventPriority
import com.example.companion.PetPackAnimationMapper
import com.example.companion.PetPriorityResolver
import com.example.companion.PetReactionController
import com.example.companion.music.DanceChoreographyEngine
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_DIGITAL
import com.example.pet.P_DROPLET
import com.example.pet.P_HEART
import com.example.pet.P_SMOKE
import com.example.pet.P_SPARKLE
import com.example.pet.P_SWEAT
import com.example.pet.PetKind
import com.example.pet.PetPower
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.Trick
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/**
 * Bridges [MotionSensorEngine] processed samples & recognized 42+ physical gestures directly into
 * the single existing [PetSim] animation loop with priority arbitration, per-pet physics personalities,
 * Picture Pet Pack fallbacks, and subtle motion-aware music dance enhancement.
 */
class PetMotionEventManager(
    context: Context,
    private val priorityResolver: PetPriorityResolver,
    private val reactionController: PetReactionController,
    private val danceEngine: DanceChoreographyEngine? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var simRef: PetSim? = null
    @Volatile
    private var previewSimRef: PetSim? = null
    private val activeSim: PetSim? get() = simRef ?: previewSimRef

    private var lastReactionAtMs = 0L
    private var lastTiltReactionAtMs = 0L
    private var lastStillReactionAtMs = 0L
    private var lastMotionDanceBoostAtMs = 0L
    private var upsideDownExpiresAtMs = 0L
    private var upsideDownCycleConsumed = false
    private var surfDirectionSign = 1f

    val sensorEngine: MotionSensorEngine = MotionSensorEngine(context) { sample, out ->
        onSensorFrameOnBackground(sample, out)
    }

    val telemetry: StateFlow<LiveSensorTelemetry> get() = sensorEngine.telemetry

    internal fun attachSim(sim: PetSim?) {
        simRef = sim
        sensorEngine.setOverlayActive(sim != null)
        if (sim == null) {
            danceEngine?.clearMotionModifiers()
        }
    }

    internal fun attachPreviewSim(sim: PetSim?) {
        previewSimRef = sim
        if (sim == null && simRef == null) {
            danceEngine?.clearMotionModifiers()
        }
    }

    internal fun detachPreviewSim(sim: PetSim?) {
        if (previewSimRef === sim) {
            previewSimRef = null
            if (simRef == null) danceEngine?.clearMotionModifiers()
        }
    }

    fun start() {
        sensorEngine.setOverlayActive(simRef != null)
        sensorEngine.syncRegistration()
    }

    fun stop() {
        simRef?.clearMotionPhysics()
        danceEngine?.clearMotionModifiers()
        sensorEngine.setOverlayActive(false)
        sensorEngine.syncRegistration()
    }

    fun destroy() {
        sensorEngine.destroy()
    }

    fun onScreenStateChanged(screenOn: Boolean) {
        sensorEngine.setScreenOn(screenOn)
    }

    fun onDisplayRotationChanged(rotation: Int) {
        sensorEngine.onDisplayRotationChanged(rotation)
    }

    fun onSettingsChanged() {
        sensorEngine.onSettingsChanged()
        val settings = PetPreferences.settings.value
        if (!settings.companion.motion.enabled) {
            simRef?.clearMotionPhysics()
            danceEngine?.clearMotionModifiers()
        }
    }

    private fun onSensorFrameOnBackground(
        sample: MotionSignalProcessor.ProcessedSample,
        out: MotionGestureRecognizer.Output
    ) {
        val settings = PetPreferences.settings.value
        val motion = settings.companion.motion
        if (!motion.enabled) return

        // Snapshot gesture references immediately before jumping to main thread
        val count = out.count
        var g0: PetMotionEvent? = null
        var g1: PetMotionEvent? = null
        if (count > 0) g0 = out.events[0]
        if (count > 1) g1 = out.events[1]

        val lx = sample.tiltNormX
        val ly = sample.tiltNormY
        val roll = sample.relRollDeg
        val upsideDown = sample.isUpsideDown
        val linMag = sample.linMag
        val stillScore = out.stillnessScore
        val flatParallel = sample.isFlatParallel

        mainHandler.post {
            applyContinuousPhysics(lx, ly, roll, upsideDown, linMag, stillScore, settings, isFlatParallel = flatParallel)
            g0?.let { handleMotionEvent(it, fromTestButton = false) }
            g1?.let { handleMotionEvent(it, fromTestButton = false) }
        }
    }

    internal fun applyContinuousPhysics(
        tiltNormX: Float,
        tiltNormY: Float,
        relRollDeg: Float,
        isUpsideDown: Boolean,
        linMag: Float,
        stillnessScore: Float,
        settings: PetSettings = PetPreferences.settings.value,
        nowMs: Long = SystemClock.uptimeMillis(),
        isFlatParallel: Boolean = false
    ) {
        val sim = activeSim ?: return
        val motion = settings.companion.motion
        if (!motion.enabled || sim.held) {
            sim.clearMotionPhysics()
            danceEngine?.clearMotionModifiers()
            return
        }

        // Never disturb sleeping unless a strong shake/pickup event occurs, or high-priority battery error is active
        val ambientPriority = priorityResolver.resolveAmbientState().priority
        if (ambientPriority <= EventPriority.BATTERY_OVERHEAT) {
            sim.clearMotionPhysics()
            danceEngine?.clearMotionModifiers()
            return
        }

        val physics = physicsForPet(settings.kind)
        val variationScale = when (motion.reactionVariation) {
            MotionVariation.CALM -> 0.55f
            MotionVariation.PLAYFUL -> 1.0f
            MotionVariation.EXPRESSIVE -> 1.3f
        }
        val tiltSens = motion.tiltSensitivity.coerceIn(0.4f, 1.8f)

        val targetLeanX = if (motion.tiltEnabled) {
            (tiltNormX * physics.leanScale * variationScale * tiltSens).coerceIn(-1f, 1f)
        } else 0f
        val targetLeanY = if (motion.tiltEnabled) {
            (tiltNormY * physics.leanScale * 0.7f * variationScale * tiltSens).coerceIn(-1f, 1f)
        } else 0f
        val targetRoll = if (motion.tiltEnabled) {
            (relRollDeg * 0.36f * physics.rollScale * variationScale).coerceIn(-24f, 24f)
        } else 0f

        val upsideFlag = if (!motion.rotationEnabled || !isUpsideDown) {
            upsideDownExpiresAtMs = 0L
            upsideDownCycleConsumed = false
            false
        } else if (upsideDownCycleConsumed) {
            false
        } else {
            if (upsideDownExpiresAtMs == 0L) {
                upsideDownExpiresAtMs = nowMs + UPSIDE_DOWN_MAX_MS
                true
            } else if (nowMs >= upsideDownExpiresAtMs) {
                upsideDownCycleConsumed = true
                false
            } else {
                true
            }
        }

        if (sim.musicDancing) {
            if (motion.musicMotionEnabled) {
                danceEngine?.updateMotionModifiers(
                    tiltBiasX = targetLeanX,
                    motionEnergy = (linMag / 12f).coerceIn(0f, 0.45f)
                )
                sim.applyMotionPhysics(
                    leanX = targetLeanX * 0.55f,
                    leanY = if (isFlatParallel) 0f else targetLeanY * 0.4f,
                    rollDeg = targetRoll * 0.5f,
                    springK = physics.springK,
                    springDamp = physics.springDamp,
                    upsideDown = upsideFlag,
                    flatOnSurface = isFlatParallel
                )
            } else {
                sim.clearMotionPhysics()
            }
            return
        }

        if (sim.sleeping && stillnessScore > 0.2f) {
            sim.applyMotionPhysics(0f, 0f, 0f, physics.springK, physics.springDamp, false, flatOnSurface = isFlatParallel)
            return
        }

        sim.applyMotionPhysics(
            leanX = targetLeanX,
            leanY = if (isFlatParallel) 0f else targetLeanY,
            rollDeg = targetRoll,
            springK = physics.springK,
            springDamp = physics.springDamp,
            upsideDown = upsideFlag,
            flatOnSurface = isFlatParallel
        )
    }

    /**
     * Evaluates a discrete physical gesture against the unified priority model and drives
     * pet-specific moods, tricks, particles, speech bubbles, and Picture Pet Pack animations.
     */
    fun handleMotionEvent(
        event: PetMotionEvent,
        fromTestButton: Boolean = false,
        nowMs: Long = SystemClock.uptimeMillis()
    ): Boolean {
        val settings = PetPreferences.settings.value
        val motion = settings.companion.motion
        if (!fromTestButton && !motion.enabled) return false

        // Check category gates unless explicitly triggered via Settings Test button
        if (!fromTestButton) {
            val allowedByCategory = when {
                event.type.isCompound -> motion.compoundEnabled
                event.type.name.startsWith("SHAKE_") -> motion.shakeEnabled
                event.type.name.startsWith("TILT_") -> motion.tiltEnabled
                event.type.name.startsWith("ROTATE_") || event.type.name.startsWith("UPSIDE_DOWN") -> motion.rotationEnabled
                event.type.name.startsWith("IMPULSE_") -> motion.translationEnabled
                event.type.name.startsWith("STILL_") || event.type == MotionEventType.PHONE_PICKED_UP -> motion.stillnessPickupEnabled
                else -> true
            }
            if (!allowedByCategory) return false
        }

        val sim = activeSim ?: return false
        if (sim.held) return false

        // Critical / Overheat / Full-Charge Escalation / Low Battery ALWAYS supersede Motion Sense
        val wallNow = System.currentTimeMillis()
        val ambientPriority = priorityResolver.resolveAmbientState().priority
        if (!fromTestButton && ambientPriority < EventPriority.MOTION_GESTURE) return false
        if (!fromTestButton && priorityResolver.currentAlertPriority(wallNow) < EventPriority.MOTION_GESTURE) return false

        val isStrong = event.type == MotionEventType.SHAKE_STRONG ||
            event.type == MotionEventType.SHAKE_CONTINUOUS ||
            event.type == MotionEventType.ROTATE_FULL_CIRCLE ||
            event.type == MotionEventType.UPSIDE_DOWN_ENTER ||
            event.type.isCompound

        val freqScale = if (fromTestButton) 0f else motion.reactionFrequency.cooldownScale
        val isTiltOrStill = event.type.name.startsWith("TILT_") || event.type.name.startsWith("STILL_")
        if (!fromTestButton) {
            if (isTiltOrStill && nowMs - lastTiltReactionAtMs < (1600L * freqScale).toLong()) return false
            if (event.type.name.startsWith("STILL_") && nowMs - lastStillReactionAtMs < 20_000L) return false
            if (!isStrong && nowMs - lastReactionAtMs < (900L * freqScale).toLong()) return false
        }

        sensorEngine.recordGestureTelemetry(event)

        // Music Dance Cooperation: boost rhythm energy instead of killing dance!
        if (sim.musicDancing && !fromTestButton) {
            if (motion.musicMotionEnabled && nowMs - lastMotionDanceBoostAtMs > 900L) {
                lastMotionDanceBoostAtMs = nowMs
                when (event.type) {
                    MotionEventType.SHAKE_GENTLE,
                    MotionEventType.SHAKE_SINGLE,
                    MotionEventType.SHAKE_DOUBLE,
                    MotionEventType.SHAKE_TRIPLE,
                    MotionEventType.SHAKE_STRONG -> {
                        danceEngine?.onMotionEnergyImpulse(0.45f + event.intensity * 0.45f)
                        if (settings.effects && motion.particlesEnabled && settings.power != PetPower.SAVER) {
                            sim.burst(P_SPARKLE, 4)
                        }
                    }
                    MotionEventType.ROTATE_CW,
                    MotionEventType.ROTATE_CCW,
                    MotionEventType.ROTATE_HALF_TURN,
                    MotionEventType.ROTATE_FULL_CIRCLE -> {
                        if (sim.trick == Trick.NONE) sim.startTrick(Trick.SPIN)
                    }
                    else -> Unit
                }
            }
            return true
        }

        if (fromTestButton) {
            sim.wakeForCompanion()
            sim.menuOpen = false
        }

        lastReactionAtMs = nowMs
        if (isTiltOrStill) lastTiltReactionAtMs = nowMs
        if (event.type.name.startsWith("STILL_")) lastStillReactionAtMs = nowMs

        val kind = settings.kind
        val allowFx = settings.effects && motion.particlesEnabled && settings.power != PetPower.SAVER
        val allowHaptic = settings.haptics && motion.hapticsEnabled

        when (event.type) {
            // ---- Shake Reactions ----
            MotionEventType.SHAKE_STRONG,
            MotionEventType.SHAKE_CONTINUOUS -> {
                sim.wakeForCompanion()
                priorityResolver.markAlertDispatched(EventPriority.MOTION_GESTURE, 2200L, wallNow)
                sim.setMood(Mood.DIZZY, 2.5f)
                sim.tilt.vel += if (event.direction == MotionDirection.HORIZONTAL) 420f else -360f
                sim.squash.vel += 5.5f
                sim.jump(210f)
                if (allowFx) sim.burst(petSpecialParticle(kind, P_SPARKLE), 5)
                if (allowHaptic) sim.strong()
                PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.MOTION_STUMBLE, 2400L)
            }

            MotionEventType.SHAKE_TRIPLE,
            MotionEventType.SHAKE_DOUBLE -> {
                sim.wakeForCompanion()
                priorityResolver.markAlertDispatched(EventPriority.MOTION_GESTURE, 1700L, wallNow)
                sim.setMood(Mood.SURPRISED, 1.8f)
                sim.jump(235f)
                sim.tilt.vel += 280f
                if (allowFx) sim.burst(petSpecialParticle(kind, P_SPARKLE), 5)
                if (allowHaptic) sim.light()
                PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.MOTION_SPIN, 2000L)
            }

            MotionEventType.SHAKE_GENTLE,
            MotionEventType.SHAKE_SINGLE,
            MotionEventType.SHAKE_HORIZONTAL,
            MotionEventType.SHAKE_VERTICAL,
            MotionEventType.SHAKE_IRREGULAR -> {
                if (sim.sleeping && event.type == MotionEventType.SHAKE_GENTLE) {
                    sim.squash.vel += 2.2f
                } else {
                    sim.wakeForCompanion()
                    sim.setMood(Mood.HAPPY, 1.4f)
                    sim.jump(140f + 80f * event.intensity)
                    if (event.type == MotionEventType.SHAKE_HORIZONTAL) sim.tilt.vel += 220f else sim.squash.vel -= 4.5f
                    if (allowFx) sim.burst(petSpecialParticle(kind, P_SPARKLE), 3)
                    if (allowHaptic) sim.light()
                }
            }

            // ---- Tilt Reactions ----
            MotionEventType.TILT_LEFT,
            MotionEventType.TILT_RIGHT -> {
                if (!sim.sleeping) {
                    val left = event.type == MotionEventType.TILT_LEFT
                    sim.tilt.vel += if (left) -150f else 150f
                    sim.pose.vel += 2.2f
                    if (event.intensity > 0.72f) sim.setMood(Mood.SURPRISED, 1.1f)
                    PetPackAnimationMapper.applyToSim(
                        sim,
                        if (left) PetPackAnimationMapper.UtilityAnimKey.MOTION_TILT_LEFT
                        else PetPackAnimationMapper.UtilityAnimKey.MOTION_TILT_RIGHT,
                        1500L
                    )
                }
            }

            MotionEventType.TILT_FORWARD,
            MotionEventType.TILT_BACKWARD -> {
                if (!sim.sleeping) {
                    sim.squash.vel += if (event.type == MotionEventType.TILT_FORWARD) 3.5f else -3.5f
                    sim.lookY = if (event.type == MotionEventType.TILT_FORWARD) 0.7f else -0.6f
                }
            }

            MotionEventType.TILT_SUDDEN -> {
                if (!sim.sleeping) {
                    sim.wakeForCompanion()
                    sim.setMood(Mood.SURPRISED, 1.3f)
                    sim.jump(165f)
                    sim.tilt.vel += if (event.direction == MotionDirection.LEFT) -240f else 240f
                    if (allowFx) sim.burst(P_SWEAT, 2)
                }
            }

            MotionEventType.TILT_SUSTAINED -> {
                if (!sim.sleeping) {
                    sim.setMood(Mood.THINKING, 1.4f)
                    if (allowFx && kind == PetKind.FROST) sim.burst(P_SPARKLE, 2)
                }
            }

            MotionEventType.TILT_GRADUAL,
            MotionEventType.TILT_ALTERNATING -> {
                if (!sim.sleeping) {
                    sim.setMood(Mood.HAPPY, 1.2f)
                    sim.pose.vel += 2.5f
                }
            }

            // ---- Rotation & Upside-Down ----
            MotionEventType.ROTATE_FULL_CIRCLE -> {
                sim.wakeForCompanion()
                priorityResolver.markAlertDispatched(EventPriority.MOTION_GESTURE, 2000L, wallNow)
                sim.startTrick(Trick.SPIN)
                sim.setMood(Mood.HAPPY, 1.8f)
                if (allowFx) sim.burst(P_SPARKLE, 6)
                if (allowHaptic) sim.light()
                PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.MOTION_SPIN, 2200L)
            }

            MotionEventType.ROTATE_HALF_TURN,
            MotionEventType.ROTATE_CW,
            MotionEventType.ROTATE_CCW,
            MotionEventType.ROTATE_FAST,
            MotionEventType.ROTATE_SLOW -> {
                if (!sim.sleeping) {
                    val mult = if (event.direction == MotionDirection.COUNTERCLOCKWISE) -1f else 1f
                    sim.tilt.vel += mult * (if (event.type == MotionEventType.ROTATE_FAST) 280f else 140f)
                    if (event.type == MotionEventType.ROTATE_HALF_TURN) {
                        sim.setMood(Mood.SURPRISED, 1.2f)
                        if (allowFx) sim.burst(P_SPARKLE, 3)
                    }
                    PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.MOTION_SPIN, 1600L)
                }
            }

            MotionEventType.UPSIDE_DOWN_ENTER -> {
                if (fromTestButton || !upsideDownCycleConsumed) {
                    upsideDownCycleConsumed = false
                    upsideDownExpiresAtMs = nowMs + UPSIDE_DOWN_MAX_MS
                    sim.wakeForCompanion()
                    priorityResolver.markAlertDispatched(EventPriority.MOTION_GESTURE, 2200L, wallNow)
                    sim.setMood(Mood.SURPRISED, 2.2f)
                    sim.motionUpsideDown = true
                    if (allowFx) sim.burst(if (kind == PetKind.LOTL) P_DROPLET else P_SWEAT, 4)
                    if (allowHaptic) sim.light()
                    PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.MOTION_UPSIDE_DOWN, 2400L)
                }
            }

            MotionEventType.UPSIDE_DOWN_EXIT -> {
                upsideDownExpiresAtMs = 0L
                upsideDownCycleConsumed = false
                sim.motionUpsideDown = false
                if (!sim.sleeping) {
                    sim.setMood(Mood.HAPPY, 1.4f)
                    sim.jump(160f)
                }
            }

            // ---- Honest Short Linear-Accel Impulses ----
            MotionEventType.IMPULSE_UP,
            MotionEventType.IMPULSE_DOWN,
            MotionEventType.IMPULSE_LEFT,
            MotionEventType.IMPULSE_RIGHT,
            MotionEventType.IMPULSE_FORWARD,
            MotionEventType.IMPULSE_BACKWARD -> {
                if (!sim.sleeping) {
                    sim.jump(if (event.type == MotionEventType.IMPULSE_UP) 220f else 135f)
                    sim.squash.vel += if (event.type == MotionEventType.IMPULSE_DOWN) 5.5f else -3.5f
                    if (event.type == MotionEventType.IMPULSE_LEFT) sim.tilt.vel -= 180f
                    if (event.type == MotionEventType.IMPULSE_RIGHT) sim.tilt.vel += 180f
                    if (allowFx) sim.burst(P_SPARKLE, 2)
                }
            }

            MotionEventType.IMPULSE_SUDDEN_STOP -> {
                if (!sim.sleeping && sim.trick == Trick.NONE) {
                    sim.startTrick(Trick.STUMBLE)
                    sim.setMood(Mood.SURPRISED, 1.4f)
                    if (allowFx) sim.burst(P_SWEAT, 3)
                    PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.MOTION_STUMBLE, 1800L)
                }
            }

            MotionEventType.IMPULSE_REPEATED -> {
                if (!sim.sleeping) {
                    sim.setMood(Mood.HAPPY, 1.5f)
                    sim.jump(190f)
                    if (allowFx) sim.burst(P_HEART, 3)
                }
            }

            // ---- Stillness & Pickup ----
            MotionEventType.STILL_SURFACE -> {
                if (!sim.sleeping && sim.trick == Trick.NONE) {
                    sim.setMood(Mood.NORMAL, 1.5f)
                }
            }

            MotionEventType.STILL_HANDHELD -> {
                if (!sim.sleeping && sim.trick == Trick.NONE) {
                    sim.setMood(Mood.HAPPY, 1.3f)
                    if (allowFx) sim.burst(P_HEART, 2)
                }
            }

            MotionEventType.PHONE_PICKED_UP -> {
                sim.wakeForCompanion()
                priorityResolver.markAlertDispatched(EventPriority.MOTION_GESTURE, 1800L, wallNow)
                sim.setMood(Mood.HAPPY, 1.8f)
                sim.jump(210f)
                if (sim.trick == Trick.NONE) sim.startTrick(Trick.HOP)
                if (allowFx) sim.burst(P_HEART, 3)
                if (allowHaptic) sim.light()
                PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.STRETCH_WAKE, 2000L)
            }

            // ---- Compound Multi-Motion Sequences ----
            MotionEventType.COMPOUND_SHAKE_ROTATE,
            MotionEventType.COMPOUND_CIRCLE_STOP -> {
                sim.wakeForCompanion()
                priorityResolver.markAlertDispatched(EventPriority.MOTION_GESTURE, 2400L, wallNow)
                sim.startTrick(Trick.SPIN)
                sim.setMood(Mood.DIZZY, 2.2f)
                if (allowFx) sim.burst(P_SPARKLE, 6)
                if (allowHaptic) sim.strong()
                PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.MOTION_SPIN, 2400L)
            }

            MotionEventType.COMPOUND_TILT_SHAKE,
            MotionEventType.COMPOUND_TILT_SWING_LRL,
            MotionEventType.COMPOUND_TILT_PITCH_FB -> {
                val dirSign = when (event.direction) {
                    MotionDirection.LEFT -> -1f
                    MotionDirection.RIGHT -> 1f
                    else -> {
                        surfDirectionSign = -surfDirectionSign
                        surfDirectionSign
                    }
                }
                sim.wakeForCompanion()
                priorityResolver.markAlertDispatched(EventPriority.MOTION_GESTURE, 2000L, wallNow)
                sim.setMood(Mood.HAPPY, 2.0f)
                sim.jump(265f)
                sim.vx = (sim.vx + dirSign * 280f * sim.d).coerceIn(-360f * sim.d, 360f * sim.d)
                sim.tilt.vel += dirSign * 360f
                sim.squash.vel -= 4.5f
                sim.pose.vel += 3.2f
                sim.antenna.vel += dirSign * 260f
                if (allowFx) sim.burst(petSpecialParticle(kind, P_SPARKLE), 7)
                if (allowHaptic) sim.light()
                PetPackAnimationMapper.applyToSim(
                    sim,
                    if (dirSign >= 0f) PetPackAnimationMapper.UtilityAnimKey.MOTION_TILT_RIGHT
                    else PetPackAnimationMapper.UtilityAnimKey.MOTION_TILT_LEFT,
                    1800L
                )
            }

            MotionEventType.COMPOUND_DOUBLE_SHAKE_PAUSE,
            MotionEventType.COMPOUND_SHAKE_STILL -> {
                sim.wakeForCompanion()
                priorityResolver.markAlertDispatched(EventPriority.MOTION_GESTURE, 1900L, wallNow)
                sim.setMood(Mood.SURPRISED, 1.8f)
                sim.squash.vel += 4.5f
                if (allowFx) sim.burst(P_SPARKLE, 4)
            }

            MotionEventType.COMPOUND_PICKUP_ROTATE -> {
                sim.wakeForCompanion()
                priorityResolver.markAlertDispatched(EventPriority.MOTION_GESTURE, 2000L, wallNow)
                sim.setMood(Mood.LOVE, 2.0f)
                sim.startTrick(Trick.SPIN)
                if (allowFx) sim.burst(P_HEART, 5)
                if (allowHaptic) sim.light()
                PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.MOTION_SPIN, 2200L)
            }
        }
        return true
    }

    /** Explicit interactive preview trigger for Settings "Test Reactions" buttons ONLY. */
    fun triggerTestMotionReaction(type: MotionEventType): Boolean {
        val dir = when (type) {
            MotionEventType.TILT_LEFT -> MotionDirection.LEFT
            MotionEventType.TILT_RIGHT -> MotionDirection.RIGHT
            MotionEventType.UPSIDE_DOWN_ENTER -> MotionDirection.UPSIDE_DOWN
            MotionEventType.ROTATE_FULL_CIRCLE -> MotionDirection.CLOCKWISE
            else -> MotionDirection.NONE
        }
        val syntheticEvent = PetMotionEvent(
            type = type,
            direction = dir,
            intensity = 0.85f,
            durationMs = 450L,
            confidence = 1.0f
        )
        return handleMotionEvent(syntheticEvent, fromTestButton = true)
    }

    private data class PetPhysicsProfile(
        val leanScale: Float,
        val rollScale: Float,
        val springK: Float,
        val springDamp: Float
    )

    private fun physicsForPet(kind: PetKind): PetPhysicsProfile = when (kind) {
        PetKind.GEMMY -> PetPhysicsProfile(1.0f, 1.0f, 145f, 9.5f)
        PetKind.KITSU -> PetPhysicsProfile(1.1f, 1.15f, 175f, 9.0f)
        PetKind.FROST -> PetPhysicsProfile(0.85f, 0.8f, 105f, 12.5f)
        PetKind.BEEP -> PetPhysicsProfile(0.95f, 1.1f, 220f, 13.5f)
        PetKind.MOCHI -> PetPhysicsProfile(1.05f, 1.05f, 155f, 8.8f)
        PetKind.CINDER -> PetPhysicsProfile(1.05f, 1.0f, 160f, 10.0f)
        PetKind.MIST -> PetPhysicsProfile(1.25f, 1.25f, 88f, 6.8f)
        PetKind.LOTL -> PetPhysicsProfile(1.1f, 0.95f, 120f, 8.2f)
        PetKind.PACK -> PetPhysicsProfile(1.0f, 0.9f, 140f, 10.0f)
    }

    private fun petSpecialParticle(kind: PetKind, fallback: Int): Int = when (kind) {
        PetKind.BEEP -> P_DIGITAL
        PetKind.CINDER -> P_SMOKE
        PetKind.LOTL -> P_DROPLET
        else -> fallback
    }

    private companion object {
        const val UPSIDE_DOWN_MAX_MS = 2800L
    }
}
