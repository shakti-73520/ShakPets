/*
 * Original source from AntiGem (https://github.com/antigem/antigem)
 * Copyright (C) AntiGem Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * Adapted for standalone AntiGem Pet Companion (package relocated).
 * See LICENSE in the project root for full license text.
 */
package com.example.pet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.example.companion.sound.PetSoundEngine
import com.example.companion.sound.PetSoundEvent
import com.example.pet.pack.PackStates
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/*
 * The pets' shared simulation (it was Gemmy's; every pet now runs on it): springs, fling physics, bounce, dizzy,
 * particles, moods, tricks, wander, sleep, blink, treats and each pet's signature move.
 *
 * Power: full frame rate only while something moves (capped by the user's "while moving" rate), the user's hover rate
 * while just floating. After the user's "goes still after" time without interaction it eases into a still pose and the
 * loop stops requesting frames entirely (zero CPU), waking only for a blink (every 3–7 s), an idle trick, a snore while
 * asleep, or an effect while the agent works; any touch or agent state change wakes it at once. Compose also pauses the
 * loop while the app is in the background. Nothing is allocated per frame: particles live in fixed arrays.
 */

internal const val PI_F = 3.1415927f
internal const val MAX_PARTICLES = 128
internal const val P_HEART = 0
internal const val P_SPARKLE = 1
internal const val P_Z = 2
internal const val P_FX = 3 // the pet's own effect (foxfire, snowflake, bubble...): which one is the particle's variant
internal const val P_CONFETTI = 4 // multi-color celebratory confetti & graffiti splash shapes
internal const val P_DROPLET = 5 // stylized cartoon water/stream droplets
internal const val P_SWEAT = 6 // embarrassed/straining comic sweat drop
internal const val P_FLY = 7 // orbiting tiny cartoon fly / comic stink swirl
internal const val P_NOTE = 8 // musical note for dancing & humming
internal const val P_SUDS = 9 // cleaning soap bubble / fresh suds sparkle
internal const val P_SMOKE = 10 // cartoon smoke/steam/sneeze puff
internal const val P_DIGITAL = 11 // glowing pixel bit for robot / digital effects

/** "Never" for times in seconds (still far from Float's limits when added to the clock). */
internal const val NEVER_S = 1e8f

enum class Mood { NORMAL, HAPPY, LOVE, SURPRISED, DIZZY, SLEEP, ANGRY, THINKING }

enum class Trick {
    NONE,
    WANDER,
    CLIMB_EDGE,
    WAVE,
    HOP,
    SPIN,
    DANCE,
    LOOK_AROUND,
    YAWN,
    SPECIAL,
    EAT,
    BATHROOM_PEE,
    BATHROOM_POOP,
    STRETCH,
    GROOM,
    HICCUP,
    SNEEZE,
    SHIVER,
    STUMBLE,
    CLEAN_REACT
}

/** The user's Settings → Pets choices that change how a pet behaves (not how it looks). */
internal class PetTuning(
    val restAfterS: Float = 5f, // NEVER_S: never goes still
    val sleepAfterS: Float = 50f, // NEVER_S: never falls asleep by itself
    val trickEvery: Float = 1f, // multiplies the 18–42 s gap between idle tricks; 0 = no tricks of its own
    val wander: Boolean = true,
    val alwaysActiveLocomotion: Boolean = true,
    val speech: Boolean = true,
    val bubbleTime: Float = 1f,
    val agentReact: Boolean = true,
    val haptics: Boolean = true,
    val effects: Boolean = true,
    val idleFps: Int = 30,
    val moveFps: Int = 0 // 0 = every screen frame
)

/** A damped spring on one value (semi-implicit Euler). */
internal class Spring1 {
    var v = 0f
    var vel = 0f
    private var target = 0f

    fun step(target: Float, k: Float, c: Float, dt: Float) {
        this.target = target
        vel += (k * (target - v) - c * vel) * dt
        v += vel * dt
    }

    fun settled(eps: Float) = abs(vel) < eps * 4f && abs(v - target) < eps

    fun reset() {
        v = 0f
        vel = 0f
        target = 0f
    }
}

/**
 * All pet state. Positions are in px, in the coordinates of the full-screen overlay; [x]/[y] is the body center.
 * Plain fields on purpose: [frame] is the only per-frame snapshot state, read only by draw and placement.
 * [d] is px per dp times the user's size, so a bigger pet is simply drawn and moved at a bigger scale.
 */
internal class PetSim(d0: Float) {
    var d = d0
    var frame by mutableLongStateOf(0L)
    var speechText by mutableStateOf("")
    var speechVisible by mutableStateOf(false)
    var menuOpen by mutableStateOf(false)
    var hideRequested by mutableStateOf(false)

    var hapticLight: () -> Unit = {}
    var hapticStrong: () -> Unit = {}

    /** The look being drawn: gives the signature move its timing and effects (picture pets hook in here too). */
    var art: PetArt? = null
        set(v) {
            if (field === v) return
            field?.detach(this)
            field = v
            v?.attach(this)
        }
    var tuning = PetTuning()
    var lines: PetLines = PetLines.EMPTY

    val r get() = 24f * d // body radius
    val half get() = 32f * d // half of the 64dp touch box

    var boundsW = 0f
    var boundsH = 0f

    var x = -1f
    var y = -1f
    var vx = 0f
    var vy = 0f
    var time = 0f // real seconds; drives timers (kept exact across rests, see syncClock)
    var greet = true // the first frame says hello (not in previews)

    /** Clock for cosmetic motion (bob, breathing, glow...). Advances at [liveliness] speed, so it eases to a halt
     *  before a rest and resumes from the same phase afterwards: the still pose never jumps. */
    var animT = 0f
    var liveliness = 1f
        private set

    // Deep rest: the frame loop is parked on [wakeSignal] with a timeout.
    val wakeSignal = Channel<Unit>(Channel.CONFLATED)
    private var resting = false
    private var restStartNanos = 0L
    private var restStartTime = 0f
    private var aliveParticles = 0

    var held = false
    /** Which half of the body the last touch landed on: -1 left, 1 right, 0 not known (picture pets' tap reactions). */
    var touchSide = 0
    var lastTouchZone = com.example.companion.life.TouchZone.GENERAL
    var petKind = PetKind.GEMMY
    var pokeZonesEnabled = true
    var livingEffectsEnabled = true
    private var heldTime = 0f
    private var prevX = 0f
    private var prevY = 0f
    var dragVx = 0f
        private set
    var dragVy = 0f
        private set
    private var shakeFlips = 0f
    private var lastDragSign = 0

    val squash = Spring1() // >0 flatter/wider, <0 thinner/taller
    val tilt = Spring1() // degrees
    val antenna = Spring1() // degrees: the pet's springy part (antenna, ears, tails, gills, scarf...)
    val legs = Spring1() // degrees
    val pose = Spring1() // the pet's own pose, -1..1 (fox tails gathered → fanned, cat tail curled → up...)

    // Real-time Motion Sense 2.0 spring physics layer (updated zero-alloc by PetMotionEventManager)
    val motionLeanX = Spring1() // -1..1 horizontal lean shift
    val motionLeanY = Spring1() // -1..1 vertical crouch/lift shift
    val motionRoll = Spring1() // degrees subtle responsive body tilt
    var motionTargetLeanX = 0f
    var motionTargetLeanY = 0f
    var motionTargetRoll = 0f
    var motionSpringK = 140f
    var motionSpringDamp = 10f
    var motionUpsideDown = false
    var motionFlatOnSurface = false

    // Living-pet & Bathroom sequence animation state
    var bathroomPhase = 0 // 0=none, 1=need look, 2=spot search, 3=move/turn, 4=squat+relieve, 5=finish shake
    var streamIntensity = 0f // 0..1 active stylized cartoon stream intensity
    var strainAmt = 0f // 0..1 active squat squeeze intensity
    var blushAmt = 0f // 0..1 embarrassment cheek blush boost
    var shiverAmt = 0f // 0..1 shiver intensity
    private var bathroomStartX = 0f
    private var bathroomTargetX = 0f
    private var bathroomMessDropped = false
    var onMessDropped: ((com.example.companion.life.BathroomKind, Float, Float) -> Unit)? = null
    var onSpecialStarted: ((PetKind) -> Unit)? = null

    var hop = 0f // visual vertical offset (px, negative = up)
    internal var hopV = 0f
    var spin = 0f
    var wave = 0f // 0..1 right arm raised and waving
    var yawn = 0f
    var mouthOpen = 0f // 0..1 (treats, fire, bubbles)

    var lookX = 0f
    var lookY = 0f
    private var lookTX = 0f
    private var lookTY = 0f
    private var nextGlance = 1.5f
    var blink = 0f
    private var blinkT = -1f
    private var nextBlink = 2.5f

    private var tempMood = Mood.NORMAL
    private var tempMoodUntil = 0f
    /** Optional lower-priority background mood (e.g. charging/focus/heat) restored after timed alerts expire. */
    var persistentMood: Mood? = null
    /** Optional Picture Pet Pack state override set by PetPackAnimationMapper (null = use default). */
    var packStateOverride: String? = null
    var sleeping = false
    var agentWorking = false
        private set
    private var workStartedAt = 0f
    private var celebratedAt = -10f
    /** Badge count displayed on the pet; 0 = none. */
    var waitingBadge = 0
        private set
    var trick = Trick.NONE
    var trickT = 0f
    var trickDur = 0f
        private set
    private var lastBeat = -1
    private var wanderTX = 0f
    private var wanderTY = 0f
    private var wanderNextJumpAt = 0f
    private var nextTrickAt = 8f
    private var nextActiveRoamAt = 13f

    val climbRot = Spring1() // wall/ceiling orientation (0=upright, 90=left edge, 180=top edge, -90=right edge)
    var climbPhase = 0 // 0=none, 1=approaching edge, 2=climbing edge(s), 3=airborne edge jump
    var climbEdge = 0 // 0=bottom, 1=left, 2=top, 3=right
    var climbDir = 1 // 1=clockwise around perimeter, -1=counter-clockwise
    var climbFullLoop = false
    var climbCornersLeft = 0
    var climbEdgeProgress = 0f
    var climbJumpAtProgress = 0.55f
    var climbLandY = 0f
    private var climbEntryX = 0f
    private var climbEntryY = 0f

    val isClimbing: Boolean get() = trick == Trick.CLIMB_EDGE && climbPhase == 2
    val isEdgeJumping: Boolean get() = trick == Trick.CLIMB_EDGE && climbPhase == 3

    // Chaos & Superpowers visual state
    var chaosScale = 1f
    var bubbleTrapped = false
    var superAuraIntensity = 0f
    var superAuraUntilTime = -10f
    private var lastInteraction = 0f
    private var wokeAt = -10f
    private var pokes = 0
    private var rapidPokes = 0
    private var lastPokeAt = -10f
    private var speechUntil = 0f
    private var menuUntil = 0f
    private var nextFx = 0f

    // Particle pool (container coordinates), reused round-robin: no allocations while animating.
    val pX = FloatArray(MAX_PARTICLES)
    val pY = FloatArray(MAX_PARTICLES)
    private val pVX = FloatArray(MAX_PARTICLES)
    private val pVY = FloatArray(MAX_PARTICLES)
    val pLife = FloatArray(MAX_PARTICLES)
    val pMax = FloatArray(MAX_PARTICLES)
    val pRot = FloatArray(MAX_PARTICLES)
    val pSize = FloatArray(MAX_PARTICLES)
    val pType = IntArray(MAX_PARTICLES)
    val pVar = IntArray(MAX_PARTICLES)
    private val pGrav = FloatArray(MAX_PARTICLES)
    private val pDrag = FloatArray(MAX_PARTICLES)
    private val pSpin = FloatArray(MAX_PARTICLES)
    private val pWobble = FloatArray(MAX_PARTICLES)
    private val pSlow = BooleanArray(MAX_PARTICLES)
    private var nextSlot = 0
    private var busyParticles = 0

    /** Real-time music choreography state driven off-thread by DanceChoreographyEngine. Zero allocations. */
    var musicDancing = false
    var musicPaused = false
    var musicFreezeUntil = 0f
    var musicTargetTilt = 0f
    var musicTargetAntenna = 0f
    var musicTargetLegs = 0f
    var musicTargetPose = 0f
    var musicArmOffsetL = 0f
    var musicArmOffsetR = 0f
    var musicArmWaveAmp = 18f
    var musicFootLiftFreq = 11f
    var musicFootLiftAmp = 0.14f
    var musicStageTargetDx = 0f // dp offset around musicHomeX
    var musicStageTargetDy = 0f // dp offset around musicHomeY
    private var musicHomeX = -1f
    private var musicHomeY = -1f
    var musicBpmHz = 0f
    var musicSpeedFactor = 1f
    var musicStyleHint = 0
    var musicBeatPhase = 0f
    var musicVocalPulse = 0f
    var musicMouthOpen = 0f
    var musicMouthShape = 0
    var musicEyeMode = 0
    var musicHeadBobDeg = 0f
    var danceHeatLevel = 0f
    private var nextHeatFxAt = 0f
    /** Physical 2-pet rigid/elastic collision peer (primary <-> buddy). */
    @Volatile var collisionPeer: PetSim? = null
    private var lastPeerBumpAt = -10f
    /** Edge-hold lock: keeps pet localized at one edge without autonomous locomotion until tapped. */
    var positionLocked by mutableStateOf(false)
    private var edgeHoldAccumS = 0f
    /** Manual Video/Gaming DND mode: shrinks pet to 50%, perches quietly, and pauses speech bubbles. */
    var videoMode by mutableStateOf(false)
    /** True while a mini-game (Flappy Pet, Pet Runner, Tic-Tac-Toe) owns the pet. */
    var inMiniGame by mutableStateOf(false)
    val renderScale: Float get() = chaosScale * (if (videoMode) 0.50f else 1f)

    fun mood(): Mood = when {
        time < tempMoodUntil -> tempMood
        held -> if (heldTime < 0.9f || hypot(dragVx, dragVy) > 900f * d) Mood.SURPRISED else Mood.HAPPY
        sleeping -> Mood.SLEEP
        trick == Trick.BATHROOM_PEE || trick == Trick.BATHROOM_POOP -> when (bathroomPhase) {
            1, 2 -> Mood.THINKING
            4 -> if (strainAmt > 0.35f) Mood.SURPRISED else Mood.THINKING
            5 -> Mood.HAPPY
            else -> Mood.NORMAL
        }
        trick == Trick.CLEAN_REACT -> Mood.LOVE
        trick == Trick.SHIVER -> Mood.SURPRISED
        trick == Trick.STRETCH || trick == Trick.GROOM -> Mood.HAPPY
        trick == Trick.DANCE || trick == Trick.EAT || (musicDancing && !musicPaused) -> Mood.HAPPY
        trick == Trick.SPECIAL -> art?.specialMood(this) ?: Mood.HAPPY
        persistentMood != null -> persistentMood!!
        agentWorking -> Mood.THINKING
        else -> Mood.NORMAL
    }

    /** 0..1 progress of the running trick. */
    fun trickP(): Float = if (trickDur > 0f) (trickT / trickDur).coerceIn(0f, 1f) else 0f

    /** -1 when the pet is on the right half (so it faces the middle of the screen), else 1. */
    fun facing(): Float = if (boundsW > 0f && x > boundsW * 0.5f + 1f) -1f else 1f

    private fun minX() = r * 1.3f
    private fun maxX() = max(minX(), boundsW - r * 1.3f)
    private fun minY() = r * 1.9f // room for the antenna / ears
    private fun maxY() = max(minY(), boundsH - r * 1.5f)

    // ---- frame step ----

    fun step(dt: Float) {
        time += dt
        if (boundsW <= 0f || boundsH <= 0f) return
        if (x < 0f) {
            x = maxX() - 6f * d
            y = (boundsH * 0.62f).coerceIn(minY(), maxY())
            prevX = x
            prevY = y
            lastInteraction = time
            nextTrickAt = time + 6f
            if (greet) {
                setMood(Mood.HAPPY, 1.2f)
                say(lines.hello(), 2f)
                jump(240f)
            }
        }

        if (speechVisible && time > speechUntil) speechVisible = false
        if (menuOpen && time > menuUntil) menuOpen = false

        stepBody(dt)
        stepFace(dt)
        stepBehaviour(dt)
        stepParticles(dt)

        val targetLife = if (restEligible()) 0f else 1f
        liveliness = if (liveliness < targetLife) min(targetLife, liveliness + dt * 2.5f) else max(targetLife, liveliness - dt * 2.5f)
        animT += dt * liveliness
        art?.afterStep(this)
    }

    // ---- low-power rest ----

    internal fun idleFor() = time - lastInteraction
    /** Seconds since the last touch or agent news. */
    val idleTime: Float get() = time - lastInteraction

    /** Untouched for the user's "goes still after" time and nothing moving or flying around (an open menu may stay). */
    private fun restEligible(): Boolean =
        idleFor() > tuning.restAfterS && !held && trick == Trick.NONE && !(musicDancing && !musicPaused) &&
            hop == 0f && hopV == 0f && vx == 0f && vy == 0f && wave == 0f && aliveParticles == 0 &&
            squash.settled(0.004f) && tilt.settled(0.3f) && antenna.settled(0.3f) && legs.settled(0.3f) && pose.settled(0.01f) &&
            motionLeanX.settled(0.01f) && motionLeanY.settled(0.01f) && motionRoll.settled(0.3f) && !motionUpsideDown

    /** Rest eligible, motion fully eased out, and no blink or glance in progress. */
    fun canDeepRest(): Boolean {
        val a = art
        // a picture pet with no idle motion of its own: rest as soon as the body is still; its frames wake the loop
        if (a != null && !a.proceduralIdle) return pictureSettled(a) && !a.needsFrames()
        return liveliness <= 0f && blinkT < 0f && restEligible() &&
            abs(lookTX - lookX) < 0.01f && abs(lookTY - lookY) < 0.01f
    }

    /** Nothing a picture pet shows is moving: no drag, hop, fling, spring, spin or particle (a quiet trick may run). */
    private fun pictureSettled(a: PetArt): Boolean =
        !held && (trick == Trick.NONE || a.quietTrick(trick)) &&
            hop == 0f && hopV == 0f && vx == 0f && vy == 0f && aliveParticles == 0 &&
            (a.squashScale == 0f || squash.settled(0.004f)) && (a.tiltScale == 0f || tilt.settled(0.3f)) &&
            (a.spinScale == 0f || spin == 0f)

    /** How long the loop may sleep: until the next blink, trick, snore/effect, falling asleep, bubble or mood change. */
    fun msUntilNextWake(): Long {
        var wake = time + 60f
        val a = art
        val picture = a != null && !a.proceduralIdle
        if (!sleeping && !picture) wake = min(wake, nextBlink)
        if (picture && trick != Trick.NONE) wake = min(wake, time + max(0f, trickDur - trickT))
        if (!sleeping && !agentWorking) {
            wake = min(wake, nextTrickAt)
            if (!tuning.alwaysActiveLocomotion) wake = min(wake, lastInteraction + tuning.sleepAfterS)
        }
        if (tuning.alwaysActiveLocomotion && !agentWorking) {
            wake = min(wake, nextActiveRoamAt)
        }
        if (sleeping || agentWorking) wake = min(wake, nextFx)
        if (speechVisible) wake = min(wake, speechUntil)
        if (menuOpen) wake = min(wake, menuUntil)
        if (tempMoodUntil > time) wake = min(wake, tempMoodUntil)
        var ms = ((wake - time) * 1000f).toLong()
        if (a != null) ms = min(ms, a.msUntilChange(this))
        return ms.coerceIn(if (picture) 15L else 30L, 60_000L)
    }

    fun beginRest() {
        while (wakeSignal.tryReceive().isSuccess) { } // drop stale pokes
        resting = true
        restStartNanos = System.nanoTime()
        restStartTime = time
    }

    fun endRest() {
        syncClock()
        resting = false
        // a quiet trick ran on while resting (picture pets): it has aged by the real time
        if (trick != Trick.NONE) trickT = min(trickDur, trickT + (time - restStartTime))
    }

    /** While resting no frames run, so bring [time] up to the real clock before anything reads it. */
    private fun syncClock() {
        if (resting) time = restStartTime + (System.nanoTime() - restStartNanos) / 1_000_000_000f
    }

    /** Wakes the loop from a rest (touch, agent state, bounds or settings change). */
    fun poke() {
        syncClock()
        wakeSignal.trySend(Unit)
    }

    /** Frames per second wanted now: 0 = every screen frame. */
    fun targetFps(): Int {
        if (art?.needsFrames() == true) return 0
        val busy = held || trick != Trick.NONE || (musicDancing && !musicPaused) ||
            hop != 0f || hopV != 0f || vx != 0f || vy != 0f ||
            !squash.settled(0.004f) || !tilt.settled(0.3f) || !antenna.settled(0.3f) || !legs.settled(0.3f) ||
            !pose.settled(0.01f) || !climbRot.settled(0.4f) || !motionLeanX.settled(0.01f) || !motionLeanY.settled(0.01f) ||
            !motionRoll.settled(0.3f) || busyParticles > 0
        return when {
            busy -> tuning.moveFps
            sleeping -> min(tuning.idleFps, 20)
            else -> tuning.idleFps
        }
    }

    private fun stepBody(dt: Float) {
        if (held) {
            heldTime += dt
            val k = min(1f, dt * 14f)
            dragVx += ((x - prevX) / dt - dragVx) * k
            dragVy += ((y - prevY) / dt - dragVy) * k
            prevX = x
            prevY = y
            if (musicDancing) {
                musicHomeX = x
                musicHomeY = y
            }
            // Quick left/right reversals = being shaken.
            val sign = when {
                dragVx > 350f * d -> 1
                dragVx < -350f * d -> -1
                else -> 0
            }
            if (sign != 0 && sign != lastDragSign) {
                if (lastDragSign != 0) shakeFlips += 1f
                lastDragSign = sign
            }
            shakeFlips = max(0f, shakeFlips - dt * 1.2f)
            if (shakeFlips >= 4f) setMood(Mood.DIZZY, 2.6f)
            tilt.step((dragVx / d * 0.05f).coerceIn(-32f, 32f), 160f, 9f, dt)
            legs.step((dragVx / d * 0.08f).coerceIn(-45f, 45f), 120f, 6f, dt)
            antenna.step((-dragVx / d * 0.06f).coerceIn(-40f, 40f), 90f, 4f, dt)
            if (!positionLocked && boundsW > 0f && boundsH > 0f && boundsW < 10_000f) {
                val snapMargin = 16f * d
                val dLeft = abs(x - minX())
                val dRight = abs(maxX() - x)
                val dTop = abs(y - minY())
                val dBot = abs(maxY() - y)
                val minEdge = min(min(dLeft, dRight), min(dTop, dBot))
                if (minEdge <= snapMargin && hypot(dragVx, dragVy) < 95f * d) {
                    edgeHoldAccumS += dt
                    if (edgeHoldAccumS >= 3.0f) {
                        edgeHoldAccumS = 0f
                        when (minEdge) {
                            dLeft -> x = minX()
                            dRight -> x = maxX()
                            dTop -> y = minY()
                            else -> y = maxY()
                        }
                        positionLocked = true
                        vx = 0f
                        vy = 0f
                        hop = 0f
                        hopV = 0f
                        endTrick()
                        strong()
                        burst(P_SPARKLE, 5)
                        say("Locked to edge! Tap me to unlock 🔒", 2.2f)
                    }
                } else {
                    edgeHoldAccumS = 0f
                }
            }
            resolvePeerCollision()
        } else {
            edgeHoldAccumS = 0f
            if (positionLocked || videoMode) {
                vx = 0f
                vy = 0f
                hop = 0f
                hopV = 0f
                if (trick == Trick.WANDER || trick == Trick.CLIMB_EDGE) endTrick()
                dragVx = 0f
                dragVy = 0f
                prevX = x
                prevY = y
                tilt.step(0f, 145f, 10f, dt)
                climbRot.step(0f, 170f, 13f, dt)
                legs.step(0f, 90f, 5f, dt)
                antenna.step(0f, 90f, 4f, dt)
                return
            }
            if (inMiniGame) {
                vx = 0f
                vy = 0f
                if (trick == Trick.WANDER || trick == Trick.CLIMB_EDGE) endTrick()
                dragVx = 0f
                dragVy = 0f
                prevX = x
                prevY = y
                tilt.step(tilt.v, 145f, 10f, dt)
                climbRot.step(0f, 170f, 13f, dt)
                legs.step(0f, 90f, 5f, dt)
                antenna.step(0f, 90f, 4f, dt)
                return
            }
            if (musicPaused && time >= musicFreezeUntil) musicPaused = false
            val dancingFrozen = musicDancing && (time < musicFreezeUntil || musicPaused)
            if (trick == Trick.WANDER) {
                val dx = wanderTX - x
                val dy = wanderTY - y
                val dist = hypot(dx, dy)
                if (dist < 5f * d) {
                    endTrick()
                } else {
                    val sp = min(72f * d, dist * 1.8f)
                    val k = min(1f, dt * 4f)
                    vx += (dx / dist * sp - vx) * k
                    vy += (dy / dist * sp - vy) * k
                    if (dist > 42f * d && time >= wanderNextJumpAt && hop >= -2f * d) {
                        jump(195f)
                        squash.vel -= 2.2f
                        wanderNextJumpAt = time + 1.5f + Random.nextFloat() * 1.4f
                    }
                }
            } else if (trick == Trick.CLIMB_EDGE) {
                stepClimbEdge(dt)
            } else if (musicDancing && !dancingFrozen) {
                if (musicHomeX < 0f) {
                    musicHomeX = x
                    musicHomeY = y
                }
                val stageScale = if (tuning.wander) 1f else 0.28f
                val targetX = (musicHomeX + musicStageTargetDx * d * stageScale).coerceIn(minX(), maxX())
                val targetY = (musicHomeY + musicStageTargetDy * d * stageScale).coerceIn(minY(), maxY())
                val kStage = min(1f, dt * 6.5f)
                val wantVx = ((targetX - x) * 5.2f).coerceIn(-210f * d, 210f * d)
                val wantVy = ((targetY - y) * 4.8f).coerceIn(-160f * d, 160f * d)
                vx += (wantVx - vx) * kStage
                vy += (wantVy - vy) * kStage
            }
            if (trick != Trick.WANDER && trick != Trick.CLIMB_EDGE && (!musicDancing || dancingFrozen)) {
                val allowVertSlide = !motionFlatOnSurface && abs(motionTargetLeanY) > 0.52f
                val tiltSliding = !sleeping && !motionUpsideDown &&
                    trick != Trick.BATHROOM_PEE && trick != Trick.BATHROOM_POOP &&
                    boundsW > 0f && boundsH > 0f &&
                    boundsW < 10_000f &&
                    (abs(motionTargetLeanX) > 0.36f || allowVertSlide)
                if (tiltSliding) {
                    val driveX = if (abs(motionTargetLeanX) > 0.36f) motionTargetLeanX * 220f * d else 0f
                    val kDrive = min(1f, dt * 4.2f)
                    vx = (vx + (driveX - vx) * kDrive).coerceIn(-260f * d, 260f * d)
                    if (allowVertSlide) {
                        val driveY = motionTargetLeanY * 155f * d
                        vy = (vy + (driveY - vy) * kDrive).coerceIn(-220f * d, 220f * d)
                    } else {
                        vy *= exp(-10f * dt)
                        if (abs(vy) < 3f * d) vy = 0f
                    }
                } else {
                    val f = exp(if (dancingFrozen) -12f * dt else -2.2f * dt)
                    vx *= f
                    vy *= f
                    if (abs(vx) < 3f * d && abs(vy) < 3f * d) {
                        vx = 0f
                        vy = 0f
                    }
                }
            }
            x += vx * dt
            y += vy * dt
            if (!isEdgeJumping) collide() else collideJumpArc()
            resolvePeerCollision()
            dragVx = 0f
            dragVy = 0f
            prevX = x
            prevY = y
            val tiltTarget = when {
                musicDancing -> (musicTargetTilt + (vx / d) * 0.03f + motionRoll.v * 0.45f).coerceIn(-34f, 34f)
                isClimbing -> sin(animT * 7.5f) * 5.5f
                isEdgeJumping -> (vx / d * 0.055f).coerceIn(-22f, 22f)
                trick == Trick.DANCE -> sin(trickT * 9f) * 14f
                trick == Trick.SHIVER -> sin(trickT * 48f) * 5.5f
                trick == Trick.STUMBLE -> when {
                    trickT < 0.45f -> 24f * (trickT / 0.45f)
                    trickT < 0.85f -> -16f
                    else -> 0f
                }
                else -> ((vx / d * 0.045f) + motionRoll.v).coerceIn(-28f, 28f)
            }
            val kTilt = if (musicDancing && musicStyleHint == 6) 240f else 145f
            val cTilt = if (musicDancing && musicStyleHint == 6) 15f else 10f
            tilt.step(tiltTarget, kTilt, cTilt, dt)
            val targetClimbAngle = desiredClimbAngleDeg()
            val angleDiff = ((targetClimbAngle - climbRot.v + 540f) % 360f) - 180f
            climbRot.step(climbRot.v + angleDiff, 170f, 13f, dt)
            val legsTarget = when {
                musicDancing && !dancingFrozen -> musicTargetLegs
                isClimbing -> sin(animT * 13f) * 18f
                isEdgeJumping -> -16f
                trick == Trick.BATHROOM_PEE || trick == Trick.BATHROOM_POOP -> if (bathroomPhase == 4) 18f else 0f
                else -> motionLeanX.v * 14f
            }
            legs.step(legsTarget, if (musicDancing) 135f else 90f, if (musicDancing) 7f else 5f, dt)
            val antTarget = when {
                musicDancing && !dancingFrozen -> musicTargetAntenna
                trick == Trick.SHIVER -> sin(trickT * 42f) * 18f
                else -> ((-vx / d * 0.06f) - motionLeanX.v * 18f).coerceIn(-38f, 38f)
            }
            antenna.step(antTarget, if (musicDancing) 140f else 90f, if (musicDancing) 6f else 4f, dt)
        }
        if (!held && musicDancing && !musicPaused && time >= musicFreezeUntil) {
            val hz = if (musicBpmHz > 0.4f) musicBpmHz else 1.8f
            musicBeatPhase = (musicBeatPhase + hz * dt) % 1f
        }
        val musicSquashGroove = if (musicDancing && !musicPaused && !held) {
            sin(musicBeatPhase * 2f * PI_F) * 0.055f
        } else 0f
        val squashTarget = when {
            trick == Trick.STRETCH -> -0.22f * sin((trickT / max(0.2f, trickDur)).coerceIn(0f, 1f) * PI_F)
            (trick == Trick.BATHROOM_PEE || trick == Trick.BATHROOM_POOP) && bathroomPhase == 4 -> 0.16f + 0.04f * strainAmt
            trick == Trick.HICCUP && (trickT % 0.55f) < 0.16f -> -0.18f
            else -> musicSquashGroove
        }
        squash.step(squashTarget, 320f, 13f, dt)
        motionLeanX.step(motionTargetLeanX, motionSpringK, motionSpringDamp, dt)
        motionLeanY.step(motionTargetLeanY, motionSpringK, motionSpringDamp, dt)
        motionRoll.step(motionTargetRoll, motionSpringK, motionSpringDamp, dt)

        val poseTgt = when {
            musicDancing && trick != Trick.SPECIAL && abs(musicTargetPose) > 0.01f -> musicTargetPose
            (trick == Trick.BATHROOM_PEE || trick == Trick.BATHROOM_POOP) && bathroomPhase in 3..4 -> -0.7f
            trick == Trick.GROOM || trick == Trick.STRETCH -> 0.85f
            else -> art?.poseTarget(this, mood()) ?: 0f
        }
        pose.step(poseTgt, if (musicDancing) 95f else 70f, 12f, dt)

        // Little hop: a visual offset with gravity, independent of the world position.
        if (hop < 0f || hopV != 0f) {
            hopV += 2200f * d * dt
            hop += hopV * dt
            if (hop >= 0f) {
                if (hopV > 150f * d) squash.vel += min(hopV / d / 110f, 5f)
                hop = 0f
                hopV = 0f
            }
        }
    }

    private fun resolvePeerCollision() {
        val peer = collisionPeer ?: return
        if (boundsW <= 0f || peer.boundsW <= 0f || x < 0f || peer.x < 0f) return
        if (isClimbing && peer.isClimbing) return
        val minDist = (r + peer.r) * 0.90f
        val dx = x - peer.x
        val dy = y - peer.y
        val dist = hypot(dx, dy)
        if (dist >= minDist) return

        val nx: Float
        val ny: Float
        if (dist > 0.001f) {
            nx = dx / dist
            ny = dy / dist
        } else {
            nx = if (x <= peer.x) -1f else 1f
            ny = 0f
        }
        val pen = minDist - dist
        val totalR = (r + peer.r).coerceAtLeast(1f)
        val wSelf = peer.r / totalR
        val wPeer = r / totalR

        when {
            held && !peer.held -> {
                peer.x = (peer.x - nx * pen).coerceIn(peer.minX(), peer.maxX())
                peer.y = (peer.y - ny * pen).coerceIn(peer.minY(), peer.maxY())
                peer.vx -= nx * 95f * peer.d
                peer.vy -= ny * 95f * peer.d
                if (time - lastPeerBumpAt > 0.45f) {
                    lastPeerBumpAt = time
                    peer.wakeForCompanion()
                    peer.squash.vel += 3.0f
                    peer.tilt.vel -= nx * 90f
                    if (peer.livingEffectsEnabled) peer.burst(P_SPARKLE, 2)
                }
            }
            !held && peer.held -> {
                x = (x + nx * pen).coerceIn(minX(), maxX())
                y = (y + ny * pen).coerceIn(minY(), maxY())
                vx += nx * 95f * d
                vy += ny * 95f * d
                if (time - lastPeerBumpAt > 0.45f) {
                    lastPeerBumpAt = time
                    wakeForCompanion()
                    squash.vel += 3.0f
                    tilt.vel += nx * 90f
                }
            }
            !held && !peer.held -> {
                x = (x + nx * pen * wSelf).coerceIn(minX(), maxX())
                y = (y + ny * pen * wSelf).coerceIn(minY(), maxY())
                peer.x = (peer.x - nx * pen * wPeer).coerceIn(peer.minX(), peer.maxX())
                peer.y = (peer.y - ny * pen * wPeer).coerceIn(peer.minY(), peer.maxY())

                val rvn = (vx - peer.vx) * nx + (vy - peer.vy) * ny
                if (rvn < 0f) {
                    val restitution = 0.58f
                    val j = -(1f + restitution) * rvn
                    vx += nx * j * wSelf
                    vy += ny * j * wSelf
                    peer.vx -= nx * j * wPeer
                    peer.vy -= ny * j * wPeer
                    if (-rvn > 75f * d && time - lastPeerBumpAt > 0.45f) {
                        lastPeerBumpAt = time
                        squash.vel += 3.2f
                        peer.squash.vel += 3.2f
                        tilt.vel += nx * 85f
                        peer.tilt.vel -= nx * 85f
                    }
                }
            }
        }
    }

    private fun collide() {
        val lx = minX()
        val hx = maxX()
        val ly = minY()
        val hy = maxY()
        val holdingHorizAtEdge = abs(motionTargetLeanX) > 0.36f
        val holdingVertAtEdge = !motionFlatOnSurface && abs(motionTargetLeanY) > 0.52f
        val holdingX = holdingHorizAtEdge || holdingVertAtEdge
        if (x < lx) {
            x = lx
            if (vx < 0f) {
                if (holdingX && abs(vx) < 320f * d) {
                    vx = 0f
                } else {
                    impact(-vx, sideWall = true)
                    vx = -vx * 0.55f
                }
            }
        } else if (x > hx) {
            x = hx
            if (vx > 0f) {
                if (holdingX && abs(vx) < 320f * d) {
                    vx = 0f
                } else {
                    impact(vx, sideWall = true)
                    vx = -vx * 0.55f
                }
            }
        }
        if (y < ly) {
            y = ly
            if (vy < 0f) {
                if (holdingVertAtEdge && abs(vy) < 320f * d) {
                    vy = 0f
                } else {
                    impact(-vy, sideWall = false)
                    vy = -vy * 0.55f
                }
            }
        } else if (y > hy) {
            y = hy
            if (vy > 0f) {
                if (holdingVertAtEdge && abs(vy) < 320f * d) {
                    vy = 0f
                } else {
                    impact(vy, sideWall = false)
                    vy = -vy * 0.55f
                }
            }
        }
    }

    private fun impact(speed: Float, sideWall: Boolean) {
        val s = speed / d
        if (s < 120f) return
        val amt = min(s / 280f, 8f)
        if (sideWall) squash.vel -= amt else squash.vel += amt
        antenna.vel += (if (sideWall) amt else -amt) * 28f
        if (s > 700f) {
            light()
            burst(P_SPARKLE, 3)
        }
        if (s > 1700f) {
            setMood(Mood.DIZZY, 2.2f)
            if (!speechVisible) say(lines.ouch(), 1.4f)
        }
    }

    private fun stepFace(dt: Float) {
        when {
            held -> {
                lookTX = (dragVx / (500f * d)).coerceIn(-1f, 1f)
                lookTY = (dragVy / (500f * d)).coerceIn(-1f, 1f)
            }
            mood() == Mood.THINKING -> {
                lookTX = 0.55f + sin(animT * 1.3f) * 0.3f // eased clock: settles when resting
                lookTY = -0.85f
            }
            trick == Trick.LOOK_AROUND -> {
                lookTX = when {
                    trickT < 0.7f -> -1f
                    trickT < 1.5f -> 1f
                    else -> 0f
                }
                lookTY = 0.1f
            }
            trick == Trick.EAT -> {
                lookTX = 0f
                lookTY = if (trickT < 0.7f) -0.9f else 0.2f // watches the treat fall
            }
            (trick == Trick.BATHROOM_PEE || trick == Trick.BATHROOM_POOP) -> {
                when (bathroomPhase) {
                    1, 2 -> {
                        lookTX = if ((trickT * 2.5f).toInt() % 2 == 0) -0.95f else 0.95f
                        lookTY = 0.1f
                    }
                    4 -> {
                        lookTX = 0f
                        lookTY = 0.45f
                    }
                    else -> {
                        lookTX = 0f
                        lookTY = 0f
                    }
                }
            }
            vx != 0f || vy != 0f -> {
                val sp = hypot(vx, vy)
                lookTX = vx / sp
                lookTY = vy / sp * 0.7f
            }
            musicDancing && !musicPaused -> {
                lookTX = sin(musicBeatPhase * PI_F * 2f + animT * 1.4f).coerceIn(-0.85f, 0.85f)
                lookTY = -0.12f + cos(musicBeatPhase * PI_F * 4f) * 0.22f
            }
            abs(motionLeanX.v) > 0.15f || abs(motionLeanY.v) > 0.15f -> {
                lookTX = motionLeanX.v.coerceIn(-1f, 1f)
                lookTY = motionLeanY.v.coerceIn(-0.85f, 0.85f)
            }
            time > nextGlance -> {
                if (Random.nextInt(3) == 0) {
                    lookTX = 0f
                    lookTY = 0.15f
                } else {
                    lookTX = Random.nextFloat() * 1.6f - 0.8f
                    lookTY = Random.nextFloat() - 0.4f
                }
                nextGlance = time + 1.2f + Random.nextFloat() * 2.8f
            }
        }
        val k = min(1f, dt * 10f)
        lookX += (lookTX - lookX) * k
        lookY += (lookTY - lookY) * k

        // Continuous audio-synced singing mouth & musical head-bob
        val targetMusicMouth = if (musicDancing && !musicPaused && !held) musicVocalPulse.coerceIn(0f, 1f) else 0f
        val mouthLerp = min(1f, dt * (if (targetMusicMouth > musicMouthOpen) 24f else 11f))
        musicMouthOpen += (targetMusicMouth - musicMouthOpen) * mouthLerp

        val targetHeadBob = if (musicDancing && !musicPaused && !held) {
            (sin(musicBeatPhase * 2f * PI_F) * 6.5f + musicTargetTilt * 0.22f).coerceIn(-12f, 12f)
        } else 0f
        musicHeadBobDeg += (targetHeadBob - musicHeadBobDeg) * min(1f, dt * 14f)

        if (blinkT >= 0f) {
            blinkT += dt
            val halfBlink = 0.075f
            blink = (if (blinkT < halfBlink) blinkT / halfBlink else 1f - (blinkT - halfBlink) / halfBlink).coerceIn(0f, 1f)
            if (blinkT >= halfBlink * 2f) {
                blinkT = -1f
                blink = 0f
            }
        } else if (time > nextBlink && !sleeping) {
            blinkT = 0f
            val idle = idleFor() > tuning.restAfterS
            nextBlink = time + when {
                Random.nextInt(5) == 0 -> 0.3f // double blink
                idle -> 3f + Random.nextFloat() * 4f // rarer while resting: each blink is a short wake
                else -> 2f + Random.nextFloat() * 3.5f
            }
        }
    }

    private fun stepBehaviour(dt: Float) {
        if (trick != Trick.NONE) {
            val prevT = trickT
            trickT += dt
            when (trick) {
                Trick.WAVE -> wave = min(1f, trickT * 5f) * ((trickDur - trickT) / 0.3f).coerceIn(0f, 1f)
                Trick.SPIN -> {
                    val p = (trickT / trickDur).coerceIn(0f, 1f)
                    spin = 360f * p * p * (3f - 2f * p)
                }
                Trick.DANCE -> {
                    val beat = (trickT / 0.42f).toInt()
                    if (beat != lastBeat) {
                        lastBeat = beat
                        jump(160f)
                        if (beat % 2 == 0) burst(P_SPARKLE, 2)
                    }
                }
                Trick.HOP -> {
                    val beat = (trickT / 0.36f).toInt()
                    if (beat != lastBeat && beat < 3) {
                        lastBeat = beat
                        jump(210f)
                    }
                }
                Trick.YAWN -> yawn = sin((trickT / trickDur).coerceIn(0f, 1f) * PI_F)
                Trick.EAT -> stepEat(prevT, trickT)
                Trick.SPECIAL -> art?.specialTick(this, prevT, trickT)
                Trick.BATHROOM_PEE -> stepBathroom(com.example.companion.life.BathroomKind.PEE, prevT, trickT)
                Trick.BATHROOM_POOP -> stepBathroom(com.example.companion.life.BathroomKind.POOP, prevT, trickT)
                Trick.STRETCH -> {
                    mouthOpen = 0.25f * sin((trickT / trickDur).coerceIn(0f, 1f) * PI_F)
                }
                Trick.GROOM -> {
                    val beat = (trickT / 0.45f).toInt()
                    if (beat != lastBeat) {
                        lastBeat = beat
                        tilt.vel += if (beat % 2 == 0) 110f else -110f
                        if (petKind == PetKind.GEMMY || petKind == PetKind.MOCHI) burst(P_SPARKLE, 2)
                    }
                }
                Trick.HICCUP -> {
                    val beat = (trickT / 0.55f).toInt()
                    if (beat != lastBeat && beat < 3) {
                        lastBeat = beat
                        jump(155f)
                        squash.vel -= 4f
                        mouthOpen = 0.5f
                    } else if ((trickT % 0.55f) > 0.2f) {
                        mouthOpen = 0f
                    }
                }
                Trick.SNEEZE -> {
                    if (crossed(prevT, trickT, 0.55f)) {
                        jump(220f)
                        squash.vel += 6f
                        tilt.vel -= 220f
                        mouthOpen = 0.7f
                        burst(if (petKind == PetKind.CINDER) P_SMOKE else P_SPARKLE, 5)
                    } else if (trickT > 0.85f) {
                        mouthOpen = 0f
                    }
                }
                Trick.SHIVER -> {
                    shiverAmt = sin((trickT / trickDur).coerceIn(0f, 1f) * PI_F)
                }
                Trick.STUMBLE -> {
                    if (crossed(prevT, trickT, 0.45f)) {
                        squash.vel += 5.5f
                        jump(140f)
                        burst(P_SWEAT, 2)
                    } else if (crossed(prevT, trickT, 0.9f)) {
                        jump(190f)
                        setMood(Mood.HAPPY, 1.2f)
                    }
                }
                Trick.CLEAN_REACT -> {
                    val beat = (trickT / 0.4f).toInt()
                    if (beat != lastBeat && beat < 3) {
                        lastBeat = beat
                        jump(190f)
                        burst(P_SUDS, 3)
                    }
                }
                else -> Unit
            }
            if (trick != Trick.NONE && trickT >= trickDur) endTrick()
        } else {
            if (wave > 0f) wave = max(0f, wave - dt * 4f)
            if (blushAmt > 0f) blushAmt = max(0f, blushAmt - dt * 1.4f)
            if (shiverAmt > 0f) shiverAmt = max(0f, shiverAmt - dt * 2.5f)
        }

        if (!positionLocked && !videoMode && !inMiniGame && tuning.alwaysActiveLocomotion && !held && !agentWorking && !musicDancing && !bubbleTrapped && trick == Trick.NONE) {
            if (time >= nextActiveRoamAt) {
                if (sleeping) sleeping = false
                val roll = Random.nextInt(100)
                when {
                    roll < 44 -> startTrick(Trick.WANDER)
                    roll < 80 -> startTrick(Trick.CLIMB_EDGE)
                    else -> {
                        val dir = if (x < boundsW * 0.5f) 1f else -1f
                        vx = dir * (95f + Random.nextFloat() * 75f) * d
                        jump(215f)
                        startTrick(Trick.HOP)
                    }
                }
                scheduleNextActiveRoam()
                scheduleNextTrick()
            }
        }

        if (!held && !sleeping && !agentWorking && !inMiniGame && !videoMode && trick == Trick.NONE) {
            if (!tuning.alwaysActiveLocomotion && idleFor() > tuning.sleepAfterS) {
                sleeping = true
                nextFx = time + 0.4f
            } else if (time > nextTrickAt) {
                if (tuning.trickEvery > 0f) {
                    val roll = Random.nextInt(100)
                    var t = when {
                        roll < 24 -> Trick.WANDER
                        roll < 44 -> Trick.CLIMB_EDGE
                        roll < 56 -> Trick.LOOK_AROUND
                        roll < 65 -> Trick.WAVE
                        roll < 74 -> Trick.HOP
                        roll < 81 -> Trick.SPIN
                        roll < 88 -> Trick.YAWN
                        roll < 94 -> Trick.SPECIAL
                        else -> Trick.DANCE
                    }
                    if ((t == Trick.WANDER || t == Trick.CLIMB_EDGE) && (!tuning.wander || positionLocked || videoMode)) t = Trick.LOOK_AROUND
                    startTrick(t)
                }
                scheduleNextTrick()
            }
        }

        if (danceHeatLevel > 0f && (!musicDancing || musicPaused)) {
            danceHeatLevel = max(0f, danceHeatLevel - dt * 0.08f)
        }
        if (danceHeatLevel >= 0.48f && !sleeping && !held && time >= nextHeatFxAt) {
            spawn(P_SWEAT, x + (if (Random.nextBoolean()) 1f else -1f) * r * 0.72f, y - r * 0.55f)
            if (danceHeatLevel >= 0.72f) {
                spawn(P_SMOKE, x + (Random.nextFloat() - 0.5f) * r * 0.5f, y - r * 1.15f)
            }
            nextHeatFxAt = time + (1.15f - danceHeatLevel * 0.65f).coerceIn(0.35f, 1.15f)
        }

        if (time > nextFx) {
            val idle = idleFor() > tuning.restAfterS
            if (sleeping) {
                if (art?.ownSleepFx != true) spawn(P_Z, x + r * 0.55f, y - r * 1.1f)
                nextFx = time + if (idle) 8f + Random.nextFloat() * 4f else 1.1f
            } else if (agentWorking && !held) {
                if (tuning.effects) art?.workTick(this)
                nextFx = time + if (idle) 4f else 0.75f
            }
        }
    }

    private fun scheduleNextTrick() {
        nextTrickAt = if (tuning.trickEvery <= 0f) time + NEVER_S else time + (18f + Random.nextFloat() * 24f) * tuning.trickEvery
    }

    private fun scheduleNextActiveRoam() {
        nextActiveRoamAt = time + 12f + Random.nextFloat() * 13f
    }

    // Treat: falls from above into the mouth (0–0.7 s), chewing (to 1.7 s), then hearts.
    private fun stepEat(prev: Float, t: Float) {
        mouthOpen = when {
            t < 0.7f -> ((t - 0.25f) / 0.35f).coerceIn(0f, 1f)
            t < 1.7f -> abs(sin((t - 0.7f) * 13f)) * 0.55f
            else -> 0f
        }
        if (prev < 0.7f && t >= 0.7f) {
            squash.vel += 5f
            light()
            PetSoundEngine.play(petKind, PetSoundEvent.EAT_TREAT)
            art?.crumbs(this)
        }
        if (prev < 1.75f && t >= 1.75f) {
            setMood(Mood.LOVE, 1.3f)
            jump(200f)
            burst(P_HEART, 4)
            say(lines.eat(), 1.8f)
        }
    }

    /** Where the falling treat is, in body coordinates (y), or null when it is not shown. */
    fun treatY(mouthY: Float): Float? {
        if (trick != Trick.EAT || trickT >= 0.7f) return null
        val p = (trickT / 0.7f).coerceIn(0f, 1f)
        return -2.6f * r + (mouthY + 2.6f * r) * p * p
    }

    // Bathroom sequence:
    // 0.0..0.9s (Phase 1: need expression), 0.9..1.7s (Phase 2: look around),
    // 1.7..2.6s (Phase 3: move to spot & turn), 2.6..4.4s (Phase 4: squat + stream/strain + drop mess),
    // 4.4..5.4s (Phase 5: shake/stretch/finish)
    private fun stepBathroom(kind: com.example.companion.life.BathroomKind, prev: Float, t: Float) {
        bathroomPhase = when {
            t < 0.9f -> 1
            t < 1.7f -> 2
            t < 2.6f -> 3
            t < 4.4f -> 4
            else -> 5
        }
        when (bathroomPhase) {
            1 -> {
                blushAmt = 0.55f
                if (crossed(prev, t, 0.25f)) burst(P_SWEAT, 2)
            }
            2 -> {
                blushAmt = 0.65f
                if (crossed(prev, t, 1.15f)) jump(130f)
            }
            3 -> {
                val p = ((t - 1.7f) / 0.9f).coerceIn(0f, 1f)
                val eased = p * p * (3f - 2f * p)
                x = (bathroomStartX + (bathroomTargetX - bathroomStartX) * eased).coerceIn(minX(), maxX())
                blushAmt = 0.7f
            }
            4 -> {
                val sub = ((t - 2.6f) / 1.8f).coerceIn(0f, 1f)
                blushAmt = 0.9f
                if (kind == com.example.companion.life.BathroomKind.PEE) {
                    streamIntensity = sin(sub * PI_F).coerceIn(0f, 1f)
                    strainAmt = 0.35f
                    if (Random.nextFloat() < 0.45f) {
                        val dropType = if (petKind == PetKind.BEEP) P_DIGITAL else P_DROPLET
                        spawn(dropType, x + facing() * r * 0.15f, y + r * 0.95f)
                    }
                    if (!bathroomMessDropped && crossed(prev, t, 3.65f)) {
                        bathroomMessDropped = true
                        val fx = if (boundsW > 0f) (x / boundsW).coerceIn(0.1f, 0.9f) else 0.5f
                        val fy = if (boundsH > 0f) ((boundsH - r * 0.65f) / boundsH).coerceIn(0.84f, 0.95f) else 0.92f
                        onMessDropped?.invoke(com.example.companion.life.BathroomKind.PEE, fx, fy)
                    }
                } else {
                    streamIntensity = 0f
                    strainAmt = sin(sub * PI_F).coerceIn(0f, 1f)
                    if (crossed(prev, t, 2.95f) || crossed(prev, t, 3.35f)) burst(P_SWEAT, 1)
                    if (!bathroomMessDropped && crossed(prev, t, 3.85f)) {
                        bathroomMessDropped = true
                        jump(175f)
                        squash.vel -= 4f
                        if (petKind == PetKind.CINDER) burst(P_SMOKE, 4)
                        else if (petKind == PetKind.LOTL) burst(P_DROPLET, 3)
                        else burst(P_FLY, 2)
                        val fx = if (boundsW > 0f) (x / boundsW).coerceIn(0.1f, 0.9f) else 0.5f
                        val fy = if (boundsH > 0f) ((y + r * 1.18f) / boundsH).coerceIn(0.2f, 0.92f) else 0.7f
                        onMessDropped?.invoke(com.example.companion.life.BathroomKind.POOP, fx, fy)
                    }
                }
            }
            5 -> {
                streamIntensity = 0f
                strainAmt = 0f
                blushAmt = 0.25f
                if (crossed(prev, t, 4.45f)) {
                    jump(185f)
                    tilt.vel += 210f
                    squash.vel += 4f
                    val pers = com.example.companion.life.LivingPetPersonalities.forKind(petKind)
                    val line = if (kind == com.example.companion.life.BathroomKind.PEE) {
                        com.example.companion.life.LivingPetPersonalities.pick(pers.peeFinishLines)
                    } else {
                        com.example.companion.life.LivingPetPersonalities.pick(pers.poopFinishLines)
                    }
                    say(line, 2.2f)
                    when (petKind) {
                        PetKind.GEMMY, PetKind.MIST -> burst(P_SPARKLE, 5)
                        PetKind.CINDER -> burst(P_SMOKE, 4)
                        PetKind.BEEP -> burst(P_DIGITAL, 5)
                        PetKind.LOTL -> burst(P_DROPLET, 5)
                        else -> burst(P_HEART, 3)
                    }
                }
            }
        }
    }

    private fun stepParticles(dt: Float) {
        var busy = 0
        var alive = 0
        val damp = exp(-3f * dt)
        for (i in 0 until MAX_PARTICLES) {
            if (pLife[i] <= 0f) continue
            pLife[i] -= dt
            when (pType[i]) {
                P_SPARKLE, P_SUDS, P_DIGITAL -> {
                    pVX[i] *= damp
                    pVY[i] *= damp
                    pRot[i] += 200f * dt
                }
                P_DROPLET -> {
                    pVY[i] += pGrav[i] * dt
                }
                P_FLY -> {
                    val age = pMax[i] - pLife[i]
                    pVX[i] = cos(age * 9f + i) * 32f * d
                    pVY[i] = sin(age * 11f + i) * 18f * d - 8f * d
                }
                P_SMOKE -> {
                    pVY[i] -= 18f * d * dt
                    pVX[i] *= damp
                }
                P_FX, P_CONFETTI -> {
                    pVY[i] += pGrav[i] * dt
                    if (pDrag[i] > 0f) {
                        val f = exp(-pDrag[i] * dt)
                        pVX[i] *= f
                        pVY[i] *= f
                    }
                    pRot[i] += pSpin[i] * dt
                    if (pWobble[i] != 0f) pX[i] += sin((pMax[i] - pLife[i]) * 6f + i) * pWobble[i] * dt
                }
                else -> pX[i] += sin((pMax[i] - pLife[i]) * 5f + i) * 14f * d * dt
            }
            pX[i] += pVX[i] * dt
            pY[i] += pVY[i] * dt
            if (pLife[i] > 0f) {
                alive++
                if (pType[i] != P_Z && !(pType[i] == P_FX && pSlow[i])) busy++
            }
        }
        busyParticles = busy
        aliveParticles = alive
    }

    // ---- helpers (also used by each pet's signature move) ----

    fun setMood(m: Mood, dur: Float) {
        tempMood = m
        tempMoodUntil = time + dur
        when (m) {
            Mood.LOVE -> PetSoundEngine.play(petKind, PetSoundEvent.LOVE)
            Mood.ANGRY -> PetSoundEngine.play(petKind, PetSoundEvent.ANGRY_POKE)
            Mood.DIZZY -> PetSoundEngine.play(petKind, PetSoundEvent.DIZZY)
            else -> Unit
        }
    }

    /** Shows a speech bubble scaled dynamically to word count so jokes stay long enough to read cleanly. */
    fun say(text: String, dur: Float = 2.4f, force: Boolean = false) {
        if (videoMode) return
        if (!tuning.speech && !force) return
        speechText = text
        speechVisible = true
        val trimmed = text.trim()
        val wordCount = if (trimmed.isEmpty()) 0 else trimmed.split(Regex("\\s+")).count { it.isNotBlank() }
        val readingSec = if (wordCount > 0) {
            max(1.35f + wordCount * 0.44f, 1.35f + trimmed.length * 0.055f).coerceIn(2.0f, 14.0f)
        } else {
            dur
        }
        val effectiveDur = max(dur, readingSec)
        speechUntil = time + effectiveDur * tuning.bubbleTime
        menuOpen = false
    }

    fun jump(power: Float) {
        if (hop > -4f * d) {
            hopV = -power * d
            PetSoundEngine.play(petKind, PetSoundEvent.JUMP)
        }
    }

    fun light() {
        if (tuning.haptics) hapticLight()
    }

    fun strong() {
        if (tuning.haptics) hapticStrong()
    }

    private fun touched() {
        lastInteraction = time
        if (sleeping) {
            sleeping = false
            art?.onCue(this, PetArt.CUE_WAKE)
            wokeAt = time
            setMood(Mood.SURPRISED, 0.9f)
            jump(240f)
            say(lines.wake(), 1.8f)
        }
    }

    fun startTrick(t: Trick) {
        if ((positionLocked || videoMode || inMiniGame) && (t == Trick.WANDER || t == Trick.CLIMB_EDGE)) return
        trick = t
        trickT = 0f
        lastBeat = -1
        spin = 0f
        mouthOpen = 0f
        bathroomPhase = 0
        streamIntensity = 0f
        strainAmt = 0f
        shiverAmt = 0f
        bathroomMessDropped = false
        trickDur = when (t) {
            Trick.WANDER -> 7f
            Trick.CLIMB_EDGE -> 28f
            Trick.WAVE -> 1.8f
            Trick.HOP -> 1.2f
            Trick.SPIN -> 0.75f
            Trick.DANCE -> 3.4f
            Trick.LOOK_AROUND -> 2.2f
            Trick.YAWN -> 1.8f
            Trick.EAT -> 2.1f
            Trick.SPECIAL -> art?.specialDur ?: 1.5f
            Trick.BATHROOM_PEE -> 5.4f
            Trick.BATHROOM_POOP -> 5.5f
            Trick.STRETCH -> 2.0f
            Trick.GROOM -> 2.1f
            Trick.HICCUP -> 1.7f
            Trick.SNEEZE -> 1.5f
            Trick.SHIVER -> 2.0f
            Trick.STUMBLE -> 1.7f
            Trick.CLEAN_REACT -> 1.6f
            Trick.NONE -> 0f
        }
        when (t) {
            Trick.WANDER -> pickWanderTarget()
            Trick.CLIMB_EDGE -> startClimbEdge()
            Trick.BATHROOM_PEE, Trick.BATHROOM_POOP -> {
                bathroomStartX = x
                val shift = (Random.nextFloat() * 2f - 1f) * 36f * d
                bathroomTargetX = (x + shift).coerceIn(minX(), maxX())
                bathroomPhase = 1
            }
            Trick.WAVE -> if (!speechVisible && Random.nextInt(2) == 0) say(lines.hello(), 1.8f)
            Trick.YAWN -> {
                if (!speechVisible) say("*yawn* 🥱", 1.6f)
                PetSoundEngine.play(petKind, PetSoundEvent.SLEEP_YAWN)
            }
            Trick.SPECIAL -> {
                art?.specialStart(this)
                onSpecialStarted?.invoke(petKind)
                PetSoundEngine.play(petKind, PetSoundEvent.SPECIAL_MOVE)
            }
            else -> Unit
        }
    }

    internal fun endTrick() {
        trick = Trick.NONE
        trickT = 0f
        spin = 0f
        yawn = 0f
        mouthOpen = 0f
        bathroomPhase = 0
        streamIntensity = 0f
        strainAmt = 0f
        blushAmt = 0f
        shiverAmt = 0f
        climbPhase = 0
        climbFullLoop = false
        climbCornersLeft = 0
        lastBeat = -1
    }

    private fun pickWanderTarget() {
        val ang = Random.nextFloat() * 2f * PI_F
        val dist = (80f + Random.nextFloat() * 140f) * d
        val loY = max(minY(), boundsH * 0.15f).coerceAtMost(maxY())
        val hiY = min(maxY(), boundsH * 0.85f).coerceAtLeast(loY)
        wanderTX = (x + cos(ang) * dist).coerceIn(minX(), maxX())
        wanderTY = (y + sin(ang) * dist).coerceIn(loY, hiY)
        wanderNextJumpAt = time + 0.9f + Random.nextFloat() * 1.1f
    }

    private fun startClimbEdge() {
        if (boundsW <= r * 4f || boundsH <= r * 4f) {
            endTrick()
            return
        }
        val lx = minX()
        val hx = maxX()
        val ly = minY()
        val hy = maxY()
        val distLeft = abs(x - lx)
        val distRight = abs(hx - x)
        val distTop = abs(y - ly)
        // Pick the nearest climbable edge (left, right, or top) so entry feels natural.
        climbEdge = when {
            distTop < distLeft && distTop < distRight && distTop < boundsH * 0.25f -> 2
            distLeft <= distRight -> 1
            else -> 3
        }
        climbDir = if (Random.nextBoolean()) 1 else -1
        val fullChance = if (petKind == PetKind.MOCHI || petKind == PetKind.KITSU) 0.38f else 0.26f
        climbFullLoop = Random.nextFloat() < fullChance
        climbCornersLeft = if (climbFullLoop) 4 else Random.nextInt(0, 3)
        climbJumpAtProgress = 0.22f + Random.nextFloat() * 0.62f

        when (climbEdge) {
            1 -> {
                climbEntryX = lx
                climbEntryY = y.coerceIn(ly + (hy - ly) * 0.12f, hy - (hy - ly) * 0.12f)
                climbEdgeProgress = ((climbEntryY - ly) / max(1f, hy - ly)).coerceIn(0.05f, 0.95f)
            }
            3 -> {
                climbEntryX = hx
                climbEntryY = y.coerceIn(ly + (hy - ly) * 0.12f, hy - (hy - ly) * 0.12f)
                climbEdgeProgress = ((climbEntryY - ly) / max(1f, hy - ly)).coerceIn(0.05f, 0.95f)
            }
            else -> {
                climbEntryX = x.coerceIn(lx + (hx - lx) * 0.12f, hx - (hx - lx) * 0.12f)
                climbEntryY = ly
                climbEdgeProgress = ((climbEntryX - lx) / max(1f, hx - lx)).coerceIn(0.05f, 0.95f)
            }
        }
        climbPhase = 1
    }

    private fun desiredClimbAngleDeg(): Float {
        if (trick != Trick.CLIMB_EDGE || climbPhase != 2) return 0f
        return when (climbEdge) {
            1 -> 90f   // Left wall: feet against left edge
            2 -> 180f  // Top edge (ceiling): feet clinging to top
            3 -> -90f  // Right wall: feet against right edge
            else -> 0f // Bottom edge: upright walking
        }
    }

    private fun stepClimbEdge(dt: Float) {
        val lx = minX()
        val hx = maxX()
        val ly = minY()
        val hy = maxY()
        val spanX = max(1f, hx - lx)
        val spanY = max(1f, hy - ly)

        when (climbPhase) {
            1 -> {
                // Approach the chosen wall/ceiling entry point.
                val dx = climbEntryX - x
                val dy = climbEntryY - y
                val dist = hypot(dx, dy)
                if (dist < 7f * d) {
                    x = climbEntryX
                    y = climbEntryY
                    vx = 0f
                    vy = 0f
                    climbPhase = 2
                    squash.vel -= 2.0f
                    light()
                } else {
                    val sp = min(105f * d, dist * 2.4f)
                    val k = min(1f, dt * 5f)
                    vx += (dx / dist * sp - vx) * k
                    vy += (dy / dist * sp - vy) * k
                    if (dy < -30f * d && hop >= -2f * d && Random.nextFloat() < dt * 1.4f) {
                        jump(190f)
                    }
                }
            }
            2 -> {
                // Climb along the active edge; round corners or jump off from any height.
                val baseSpeed = when (petKind) {
                    PetKind.MOCHI, PetKind.KITSU -> 88f
                    PetKind.FROST, PetKind.BEEP -> 68f
                    else -> 78f
                } * d
                val span = if (climbEdge == 1 || climbEdge == 3) spanY else spanX
                // Progress along edge in clockwise direction (0..1):
                // bottom(0): right->left (hx->lx) when dir=+1
                // left(1): bottom->top (hy->ly) when dir=+1
                // top(2): left->right (lx->hx) when dir=+1
                // right(3): top->bottom (ly->hy) when dir=+1
                val step = (baseSpeed * dt) / span
                val signedStep = when (climbEdge) {
                    0 -> -climbDir * step
                    1 -> -climbDir * step
                    2 -> climbDir * step
                    else -> climbDir * step
                }
                climbEdgeProgress = (climbEdgeProgress + signedStep)

                when (climbEdge) {
                    0 -> { x = lx + climbEdgeProgress.coerceIn(0f, 1f) * spanX; y = hy }
                    1 -> { x = lx; y = ly + climbEdgeProgress.coerceIn(0f, 1f) * spanY }
                    2 -> { x = lx + climbEdgeProgress.coerceIn(0f, 1f) * spanX; y = ly }
                    3 -> { x = hx; y = ly + climbEdgeProgress.coerceIn(0f, 1f) * spanY }
                }
                vx = 0f
                vy = 0f

                // Jump off mid-edge at any height once corners are done (if not doing a bottom-walk finish).
                if (climbCornersLeft <= 0 && climbEdge != 0) {
                    val distToJump = abs(climbEdgeProgress - climbJumpAtProgress)
                    if (distToJump <= step * 1.4f + 0.02f) {
                        launchEdgeJump()
                        return
                    }
                }

                // Reached a corner!
                if (climbEdgeProgress <= 0f || climbEdgeProgress >= 1f) {
                    if (climbFullLoop && climbCornersLeft <= 0) {
                        // Completed full perimeter round all edges!
                        if (Random.nextFloat() < 0.55f && climbEdge != 0) {
                            launchEdgeJump()
                        } else {
                            endTrick()
                        }
                        return
                    }
                    if (climbCornersLeft > 0) {
                        climbCornersLeft--
                    }
                    val prevEdge = climbEdge
                    climbEdge = ((climbEdge + climbDir) % 4 + 4) % 4
                    // Map corner continuity cleanly into the next edge's 0..1 coordinate.
                    climbEdgeProgress = when (prevEdge to climbEdge) {
                        0 to 1, 1 to 0 -> 1f
                        1 to 2, 2 to 1 -> 0f
                        2 to 3, 3 to 2 -> 0f
                        3 to 0, 0 to 3 -> 1f
                        else -> if (climbEdgeProgress <= 0f) 0f else 1f
                    }
                    climbJumpAtProgress = 0.22f + Random.nextFloat() * 0.62f
                    squash.vel -= 1.5f
                    if (petKind == PetKind.BEEP) burst(P_DIGITAL, 2)
                }
            }
            3 -> {
                // Airborne parabolic jump off the edge!
                vy += 1050f * d * dt
                if (y >= climbLandY && vy > 0f) {
                    y = climbLandY
                    vx *= 0.25f
                    vy = 0f
                    onEdgeJumpLanding()
                    endTrick()
                }
            }
            else -> endTrick()
        }
    }

    private fun launchEdgeJump() {
        val lx = minX()
        val hx = maxX()
        val ly = minY()
        val hy = maxY()
        climbPhase = 3
        val horizKick = (135f + Random.nextFloat() * 85f) * d
        vx = when (climbEdge) {
            1 -> horizKick
            3 -> -horizKick
            else -> (if (x > (lx + hx) * 0.5f) -1f else 1f) * horizKick * 0.8f
        }
        vy = when (climbEdge) {
            2 -> (60f + Random.nextFloat() * 70f) * d // drop/leap down from ceiling
            else -> -(190f + Random.nextFloat() * 110f) * d // arc upward & outward from side wall
        }
        val minLand = max(y + 30f * d, ly + (hy - ly) * 0.35f).coerceAtMost(hy)
        climbLandY = (minLand + Random.nextFloat() * (hy - minLand)).coerceIn(ly, hy)
        squash.vel -= 3.2f
        setMood(Mood.HAPPY, 1.4f)
        if (petKind == PetKind.CINDER) burst(P_SMOKE, 3) else burst(P_SPARKLE, 3)
    }

    private fun onEdgeJumpLanding() {
        squash.vel += 5.2f
        light()
        PetSoundEngine.play(petKind, PetSoundEvent.LAND)
        when (petKind) {
            PetKind.GEMMY -> burst(P_SPARKLE, 5)
            PetKind.KITSU -> burst(P_SPARKLE, 4)
            PetKind.FROST -> burst(P_SMOKE, 4)
            PetKind.BEEP -> burst(P_DIGITAL, 4)
            PetKind.MOCHI -> burst(P_HEART, 3)
            PetKind.CINDER -> burst(P_SMOKE, 4)
            PetKind.MIST -> burst(P_SPARKLE, 3)
            PetKind.LOTL -> burst(P_SUDS, 4)
            PetKind.PACK -> burst(P_SPARKLE, 4)
        }
    }

    private fun collideJumpArc() {
        val lx = minX()
        val hx = maxX()
        val ly = minY()
        val hy = maxY()
        if (x < lx) { x = lx; vx = abs(vx) * 0.45f }
        if (x > hx) { x = hx; vx = -abs(vx) * 0.45f }
        if (y < ly) { y = ly; vy = abs(vy) * 0.3f }
        if (y > hy) {
            y = hy
            vx *= 0.25f
            vy = 0f
            onEdgeJumpLanding()
            endTrick()
        }
    }

    private fun slot(): Int {
        val i = nextSlot
        nextSlot = (nextSlot + 1) % MAX_PARTICLES
        return i
    }

    fun spawn(type: Int, px: Float, py: Float) {
        if ((!tuning.effects || !livingEffectsEnabled) && type != P_Z) return
        val i = slot()
        pType[i] = type
        pVar[i] = 0
        pX[i] = px
        pY[i] = py
        pGrav[i] = 0f
        pDrag[i] = 0f
        pSpin[i] = 0f
        pWobble[i] = 0f
        pSlow[i] = false
        when (type) {
            P_HEART -> {
                pVX[i] = (Random.nextFloat() - 0.5f) * 70f * d
                pVY[i] = -(60f + Random.nextFloat() * 50f) * d
                pLife[i] = 1.2f + Random.nextFloat() * 0.4f
                pSize[i] = (6f + Random.nextFloat() * 3f) * d
                pRot[i] = (Random.nextFloat() - 0.5f) * 30f
            }
            P_SPARKLE -> {
                val a = Random.nextFloat() * 2f * PI_F
                val sp = (90f + Random.nextFloat() * 140f) * d
                pVX[i] = cos(a) * sp
                pVY[i] = sin(a) * sp
                pLife[i] = 0.5f + Random.nextFloat() * 0.3f
                pSize[i] = (4.5f + Random.nextFloat() * 3f) * d
                pRot[i] = Random.nextFloat() * 90f
            }
            P_DROPLET -> {
                pVX[i] = (Random.nextFloat() - 0.5f) * 44f * d
                pVY[i] = (55f + Random.nextFloat() * 65f) * d
                pGrav[i] = 280f * d
                pLife[i] = 0.55f + Random.nextFloat() * 0.25f
                pSize[i] = (3.4f + Random.nextFloat() * 2f) * d
                pRot[i] = 0f
            }
            P_SWEAT -> {
                pVX[i] = (if (Random.nextBoolean()) 1f else -1f) * (25f + Random.nextFloat() * 25f) * d
                pVY[i] = -(35f + Random.nextFloat() * 30f) * d
                pGrav[i] = 180f * d
                pLife[i] = 0.85f
                pSize[i] = 4.6f * d
                pRot[i] = 0f
            }
            P_FLY -> {
                pVX[i] = 18f * d
                pVY[i] = -14f * d
                pLife[i] = 2.2f
                pSize[i] = 4.2f * d
                pRot[i] = 0f
            }
            P_NOTE -> {
                pVX[i] = (Random.nextFloat() - 0.5f) * 40f * d
                pVY[i] = -(50f + Random.nextFloat() * 45f) * d
                pLife[i] = 1.25f
                pSize[i] = (5.4f + Random.nextFloat() * 2f) * d
                pRot[i] = (Random.nextFloat() - 0.5f) * 20f
            }
            P_SUDS -> {
                val a = Random.nextFloat() * 2f * PI_F
                val sp = (60f + Random.nextFloat() * 95f) * d
                pVX[i] = cos(a) * sp
                pVY[i] = sin(a) * sp - 24f * d
                pLife[i] = 0.85f + Random.nextFloat() * 0.35f
                pSize[i] = (4.8f + Random.nextFloat() * 3f) * d
                pRot[i] = 0f
            }
            P_SMOKE -> {
                pVX[i] = (Random.nextFloat() - 0.5f) * 55f * d
                pVY[i] = -(25f + Random.nextFloat() * 35f) * d
                pLife[i] = 1.0f + Random.nextFloat() * 0.3f
                pSize[i] = (5.8f + Random.nextFloat() * 3f) * d
                pRot[i] = Random.nextFloat() * 360f
            }
            P_DIGITAL -> {
                val a = Random.nextFloat() * 2f * PI_F
                val sp = (75f + Random.nextFloat() * 110f) * d
                pVX[i] = cos(a) * sp
                pVY[i] = sin(a) * sp
                pLife[i] = 0.7f
                pSize[i] = 4.2f * d
                pRot[i] = 0f
            }
            else -> {
                pVX[i] = 14f * d
                pVY[i] = -24f * d
                pLife[i] = 2.4f
                pSize[i] = 5f * d
                pRot[i] = -12f
            }
        }
        pMax[i] = pLife[i]
    }

    /**
     * A pet effect particle (see [PetArt.drawFx]). Speeds, gravity and wobble are in dp (times [d] here), size in dp.
     * [slow] ones (ambient glints) don't hold the loop at full frame rate.
     */
    fun fx(
        variant: Int, px: Float, py: Float, vx: Float, vy: Float, life: Float, size: Float,
        gravity: Float = 0f, drag: Float = 0f, spin: Float = 0f, wobble: Float = 0f, rot: Float = 0f, slow: Boolean = false
    ) {
        if (!tuning.effects) return
        val i = slot()
        pType[i] = P_FX
        pVar[i] = variant
        pX[i] = px
        pY[i] = py
        pVX[i] = vx * d
        pVY[i] = vy * d
        pLife[i] = life
        pMax[i] = life
        pSize[i] = size * d
        pGrav[i] = gravity * d
        pDrag[i] = drag
        pSpin[i] = spin
        pWobble[i] = wobble * d
        pRot[i] = rot
        pSlow[i] = slow
    }

    /** [n] effects shot out from ([px], [py]) in random directions at [speed] dp/s (±40 %). */
    fun fxBurst(variant: Int, n: Int, px: Float, py: Float, speed: Float, life: Float, size: Float, gravity: Float = 0f, upBias: Float = 0f) {
        repeat(n) {
            val a = Random.nextFloat() * 2f * PI_F
            val sp = speed * (0.6f + Random.nextFloat() * 0.8f)
            fx(
                variant, px, py, cos(a) * sp, sin(a) * sp - upBias, life * (0.8f + Random.nextFloat() * 0.4f),
                size * (0.75f + Random.nextFloat() * 0.5f), gravity = gravity, drag = 2.2f,
                spin = (Random.nextFloat() - 0.5f) * 360f, rot = Random.nextFloat() * 360f
            )
        }
    }

    /**
     * Celebratory colorful confetti & graffiti splash explosion around the pet.
     * Spreads vibrant streamers, diamonds, stars, and paint specks across the stage without allocations.
     */
    fun confettiBurst(n: Int = 26, forceShow: Boolean = false) {
        if (!tuning.effects && !forceShow) return
        val px = x
        val py = y - r * 0.55f + hop
        repeat(n) {
            val i = slot()
            val angle = -PI_F / 2f + (Random.nextFloat() - 0.5f) * PI_F * 1.45f
            val speed = (140f + Random.nextFloat() * 230f) * d
            pType[i] = P_CONFETTI
            // Encode both color index (0..7) and shape index (0..4) in pVar: colorIdx + shapeIdx * 8
            pVar[i] = Random.nextInt(40)
            pX[i] = px + (Random.nextFloat() - 0.5f) * r * 0.8f
            pY[i] = py + (Random.nextFloat() - 0.5f) * r * 0.4f
            pVX[i] = cos(angle) * speed
            pVY[i] = sin(angle) * speed - 65f * d
            pLife[i] = 1.35f + Random.nextFloat() * 0.75f
            pMax[i] = pLife[i]
            pSize[i] = (4.8f + Random.nextFloat() * 3.6f) * d
            pGrav[i] = 270f * d
            pDrag[i] = 1.65f
            pSpin[i] = (Random.nextFloat() - 0.5f) * 520f
            pWobble[i] = (Random.nextFloat() - 0.5f) * 32f * d
            pRot[i] = Random.nextFloat() * 360f
            pSlow[i] = false
        }
        poke()
    }

    fun burst(type: Int, n: Int) {
        if (type == P_CONFETTI) {
            confettiBurst(n)
            return
        }
        repeat(n) { spawn(type, x + (Random.nextFloat() - 0.5f) * r, y - r * 0.6f + hop) }
    }

    // ---- outside events ----

    fun setAgentWorking(working0: Boolean) {
        val working = working0 && tuning.agentReact
        if (working == agentWorking) return
        poke()
        agentWorking = working
        lastInteraction = time
        if (working) {
            workStartedAt = time
            sleeping = false
            if (trick == Trick.WANDER || trick == Trick.CLIMB_EDGE || trick == Trick.YAWN || trick == Trick.STRETCH || trick == Trick.GROOM) endTrick()
            if (!menuOpen && Random.nextInt(2) == 0) say(lines.work(), 1.8f)
        } else if (time - workStartedAt > 3f && time - celebratedAt >= 4f) {
            celebrate()
        }
    }

    /** The agent finished (or "Done" was tried in Settings): jump, confetti graffiti burst, effects and a line. */
    fun celebrate() {
        poke()
        celebratedAt = time
        touched()
        setMood(Mood.HAPPY, 2.4f)
        jump(300f)
        confettiBurst(28)
        burst(P_SPARKLE, 8)
        art?.celebrate(this)
        art?.onCue(this, PetArt.CUE_DONE)
        PetSoundEngine.play(petKind, PetSoundEvent.HAPPY_CELEBRATE)
        // a bubble would close an open menu / glance (it shows the news itself)
        if (!menuOpen) say(lines.done(), 2.4f)
    }

    /** How many chats wait for the user (the badge); none while the pet does not react to the agent. */
    fun setWaiting(n: Int) {
        val v = if (tuning.agentReact) n.coerceAtLeast(0) else 0
        if (v == waitingBadge) return
        waitingBadge = v
        poke() // redraw with the new badge, also while resting
    }

    private fun wakeForNews() {
        poke()
        lastInteraction = time
        if (sleeping) {
            sleeping = false
            art?.onCue(this, PetArt.CUE_WAKE)
            wokeAt = time
        }
    }

    fun wakeForCompanion() {
        wakeForNews()
    }

    fun applyMusicBeat(
        hopPower: Float,
        squashKick: Float,
        tiltDeg: Float,
        antennaDeg: Float,
        legsDeg: Float,
        poseVal: Float,
        armL: Float,
        armR: Float,
        bpmHz: Float,
        speedFactor: Float,
        styleHint: Int,
        freezeDurSec: Float = 0f,
        triggerSpin: Boolean = false,
        stageDxDp: Float = 0f,
        stageDyDp: Float = 0f,
        armWaveAmp: Float = 18f,
        footLiftFreq: Float = 11f,
        footLiftAmp: Float = 0.14f,
        vocalPulse: Float = 0f,
        mouthShape: Int = 0,
        eyeMode: Int = 0,
        beatPhaseHint: Float = -1f
    ) {
        poke()
        lastInteraction = time
        if (!musicDancing) {
            musicHomeX = x
            musicHomeY = y
        }
        musicDancing = true
        musicPaused = freezeDurSec > 0f
        musicFreezeUntil = if (freezeDurSec > 0f) time + freezeDurSec else 0f
        musicTargetTilt = tiltDeg.coerceIn(-30f, 30f)
        musicTargetAntenna = antennaDeg.coerceIn(-45f, 45f)
        musicTargetLegs = legsDeg.coerceIn(-38f, 38f)
        musicTargetPose = poseVal.coerceIn(-1f, 1f)
        musicArmOffsetL = armL
        musicArmOffsetR = armR
        musicArmWaveAmp = armWaveAmp.coerceIn(0f, 45f)
        musicFootLiftFreq = footLiftFreq.coerceIn(3f, 24f)
        musicFootLiftAmp = footLiftAmp.coerceIn(0f, 0.28f)
        musicStageTargetDx = stageDxDp.coerceIn(-120f, 120f)
        musicStageTargetDy = stageDyDp.coerceIn(-48f, 48f)
        musicBpmHz = bpmHz
        musicSpeedFactor = speedFactor.coerceIn(0.6f, 2.0f)
        musicStyleHint = styleHint
        musicVocalPulse = vocalPulse.coerceIn(0f, 1f)
        musicMouthShape = mouthShape.coerceIn(0, 3)
        musicEyeMode = eyeMode.coerceIn(0, 4)
        if (beatPhaseHint in 0f..1f) {
            musicBeatPhase = beatPhaseHint
        }
        if (freezeDurSec <= 0f) {
            if (hopPower > 0f) jump(hopPower)
            if (squashKick != 0f) squash.vel += squashKick
            if (triggerSpin && trick == Trick.NONE) startTrick(Trick.SPIN)
        }
        poke()
    }

    fun stopMusicChoreography() {
        val wasDancing = musicDancing
        musicDancing = false
        musicPaused = false
        musicFreezeUntil = 0f
        musicTargetTilt = 0f
        musicTargetAntenna = 0f
        musicTargetLegs = 0f
        musicTargetPose = 0f
        musicArmOffsetL = 0f
        musicArmOffsetR = 0f
        musicArmWaveAmp = 18f
        musicFootLiftFreq = 11f
        musicFootLiftAmp = 0.14f
        musicStageTargetDx = 0f
        musicStageTargetDy = 0f
        musicHomeX = -1f
        musicHomeY = -1f
        musicBpmHz = 0f
        musicSpeedFactor = 1f
        musicStyleHint = 0
        musicBeatPhase = 0f
        musicVocalPulse = 0f
        musicMouthOpen = 0f
        musicMouthShape = 0
        musicEyeMode = 0
        musicHeadBobDeg = 0f
        if (trick == Trick.DANCE) endTrick()
        if (wasDancing) poke()
    }

    fun clearCompanionAlertState() {
        poke()
        stopMusicChoreography()
        danceHeatLevel = 0f
        tempMood = Mood.NORMAL
        tempMoodUntil = 0f
        persistentMood = null
        packStateOverride = null
        waitingBadge = 0
        if (speechVisible) speechVisible = false
        if (agentWorking) agentWorking = false
        if (trick == Trick.SPECIAL || trick == Trick.WAVE || trick == Trick.LOOK_AROUND || trick == Trick.HOP) {
            endTrick()
        }
        art?.onRemote(this, PackStates.IDLE, 100L)
        poke()
    }

    /** A chat asks for an approval or an answer: it perks up and says which one. */
    fun onChatNeedsYou(line: String) {
        if (!tuning.agentReact) return
        wakeForNews()
        if (trick == Trick.WANDER || trick == Trick.CLIMB_EDGE || trick == Trick.YAWN) endTrick()
        setMood(Mood.SURPRISED, 1.8f)
        jump(260f)
        antenna.vel += 320f
        art?.onCue(this, PetArt.CUE_NEEDS_YOU)
        if (!menuOpen) say(line, 2.8f)
    }

    /** A chat finished: it cheers, unless it just did (the chat on screen, or the last working one, finishing). */
    fun onChatDone() {
        if (!tuning.agentReact) return
        poke()
        if (time - celebratedAt < 4f) return
        celebrate()
    }

    /** A chat stopped with an error. */
    fun onChatFailed(line: String) {
        if (!tuning.agentReact) return
        wakeForNews()
        setMood(Mood.DIZZY, 2.2f)
        tilt.vel += 260f
        art?.onCue(this, PetArt.CUE_FAILED)
        if (!menuOpen) say(line, 2.6f)
    }

    /**
     * Over other apps, before it opens a chat: one short happy hop (about 0.2 s, no particles). The chat window is built
     * on the same thread as the pet, which then can't move for a moment: it should be standing still by then.
     */
    fun onOpenChat() {
        poke()
        touched()
        menuOpen = false
        setMood(Mood.HAPPY, 1f)
        jump(220f)
    }

    // ---- motion physics & gestures ----

    fun applyMotionPhysics(
        leanX: Float,
        leanY: Float,
        rollDeg: Float,
        springK: Float = 140f,
        springDamp: Float = 10f,
        upsideDown: Boolean = false,
        flatOnSurface: Boolean = false
    ) {
        motionTargetLeanX = leanX.coerceIn(-1f, 1f)
        motionTargetLeanY = leanY.coerceIn(-1f, 1f)
        motionTargetRoll = rollDeg.coerceIn(-28f, 28f)
        motionSpringK = springK.coerceIn(60f, 320f)
        motionSpringDamp = springDamp.coerceIn(4f, 24f)
        motionUpsideDown = upsideDown
        motionFlatOnSurface = flatOnSurface
        poke()
    }

    fun clearMotionPhysics() {
        motionTargetLeanX = 0f
        motionTargetLeanY = 0f
        motionTargetRoll = 0f
        motionUpsideDown = false
        motionFlatOnSurface = false
        poke()
    }

    /** Computes semantic body hit zone from local offsets around pet center (px). */
    fun classifyTouchZone(bx: Float, by: Float): com.example.companion.life.TouchZone {
        val nr = r.coerceAtLeast(1f)
        val nx = bx / nr
        val ny = by / nr
        return when {
            ny < -0.35f -> com.example.companion.life.TouchZone.HEAD
            abs(nx) > 0.72f -> com.example.companion.life.TouchZone.TAIL_OR_EAR
            ny in -0.25f..0.48f && abs(nx) <= 0.62f -> com.example.companion.life.TouchZone.BELLY
            nx < 0f -> com.example.companion.life.TouchZone.LEFT_SIDE
            else -> com.example.companion.life.TouchZone.RIGHT_SIDE
        }
    }

    fun onPress(side: Int = 0, zone: com.example.companion.life.TouchZone = com.example.companion.life.TouchZone.GENERAL) {
        poke()
        touchSide = side
        lastTouchZone = zone
        art?.onCue(this, PetArt.CUE_PRESS)
        if (sleeping) {
            sleeping = false
            art?.onCue(this, PetArt.CUE_WAKE)
            wokeAt = time
            setMood(Mood.SURPRISED, 0.9f)
            startTrick(Trick.STRETCH)
            val pers = com.example.companion.life.LivingPetPersonalities.forKind(petKind)
            say(pers.wakeupStretchLine, 1.9f)
            lastInteraction = time
        } else {
            lastInteraction = time
        }
        squash.vel += 3.5f
        lookTX = 0f
        lookTY = 0.2f
        nextGlance = time + 1.5f
    }

    fun onTap(zone: com.example.companion.life.TouchZone = lastTouchZone) {
        poke()
        lastTouchZone = zone
        if (menuOpen) {
            menuOpen = false
            return
        }
        if (time - wokeAt < 1f) return // this tap just woke it up
        if (positionLocked) {
            positionLocked = false
            edgeHoldAccumS = 0f
            light()
            jump(140f)
            burst(P_SPARKLE, 4)
            say("Unlocked! Back to normal 🔓✨", 1.8f)
            return
        }
        PetSoundEngine.play(petKind, PetSoundEvent.TAP)
        if (bubbleTrapped) {
            bubbleTrapped = false
            burst(P_SUDS, 8)
            jump(170f)
            setMood(Mood.HAPPY, 1.8f)
            PetSoundEngine.play(petKind, PetSoundEvent.LAND)
            say("POP! Freed from bubble! 🫧✨", 1.8f)
            return
        }

        // Context-aware pokes: do not corrupt ongoing eating / music / bathroom states!
        if (trick == Trick.BATHROOM_PEE || trick == Trick.BATHROOM_POOP) {
            blushAmt = 1f
            setMood(Mood.SURPRISED, 1.1f)
            burst(P_SWEAT, 2)
            say("Hey! Don't look! 😳", 1.3f)
            light()
            return
        }
        if (trick == Trick.EAT) {
            mouthOpen = 0.25f
            setMood(Mood.SURPRISED, 0.9f)
            say("Mm? Want a bite? 😋", 1.3f)
            light()
            return
        }
        if (musicDancing) {
            jump(220f)
            setMood(Mood.LOVE, 1.1f)
            burst(P_NOTE, 3)
            say("Vibing together! 🎵", 1.2f)
            light()
            return
        }

        val gap = time - lastPokeAt
        pokes = if (gap < 1.3f) pokes + 1 else 1
        rapidPokes = if (gap < 0.45f) rapidPokes + 1 else 1
        lastPokeAt = time
        light()

        if (rapidPokes >= 6) {
            rapidPokes = 0
            pokes = 0
            dizzy()
            return
        }
        if (pokes >= 5) {
            pokes = 0
            angry()
            return
        }
        if (pokes == 4) {
            setMood(Mood.THINKING, 1.4f)
            tilt.vel += 140f
            say("Hmm? That's a lot of pokes… 👀", 1.4f)
            return
        }

        // picture pets: a tap on the left / right half, three quick ones tickle (as in dsh-Go)
        art?.onCue(this, if (pokes == 3) PetArt.CUE_TICKLE else PetArt.CUE_TAP)

        if (pokeZonesEnabled && zone != com.example.companion.life.TouchZone.GENERAL) {
            val pers = com.example.companion.life.LivingPetPersonalities.forKind(petKind)
            when (zone) {
                com.example.companion.life.TouchZone.HEAD -> {
                    setMood(Mood.LOVE, 1.6f)
                    jump(165f)
                    squash.vel += 3.5f
                    burst(P_HEART, 4)
                    say(com.example.companion.life.LivingPetPersonalities.pick(pers.headPatLines), 1.8f)
                    return
                }
                com.example.companion.life.TouchZone.BELLY -> {
                    setMood(Mood.HAPPY, 1.6f)
                    squash.vel -= 7.5f
                    tilt.vel += if (Random.nextBoolean()) 190f else -190f
                    jump(215f)
                    burst(P_SPARKLE, 4)
                    say(com.example.companion.life.LivingPetPersonalities.pick(pers.bellyTickleLines), 1.8f)
                    return
                }
                com.example.companion.life.TouchZone.TAIL_OR_EAR,
                com.example.companion.life.TouchZone.LEFT_SIDE,
                com.example.companion.life.TouchZone.RIGHT_SIDE -> {
                    setMood(if (pokes >= 2) Mood.SURPRISED else Mood.HAPPY, 1.4f)
                    pose.vel += 3.5f
                    antenna.vel += (if (zone == com.example.companion.life.TouchZone.LEFT_SIDE) -1 else 1) * 260f
                    burst(P_SPARKLE, 3)
                    say(com.example.companion.life.LivingPetPersonalities.pick(pers.sideOrTailPokeLines), 1.8f)
                    return
                }
                com.example.companion.life.TouchZone.GENERAL -> Unit
            }
        }

        when (Random.nextInt(5)) {
            0 -> {
                setMood(Mood.HAPPY, 1.4f)
                jump(260f)
                burst(P_HEART, 3)
            }
            1, 2 -> {
                setMood(Mood.HAPPY, 1.6f)
                jump(200f)
                say(lines.tap())
            }
            3 -> {
                setMood(Mood.SURPRISED, 0.8f)
                squash.vel -= 6f
                say("Boop! 👉", 1.4f)
            }
            else -> {
                setMood(Mood.LOVE, 1.4f)
                burst(P_HEART, 5)
            }
        }
    }

    fun angry() {
        poke()
        touched()
        setMood(Mood.ANGRY, 2.4f)
        say(lines.angry())
        tilt.vel += 260f
        squash.vel -= 4f
        art?.angryTick(this)
        art?.onCue(this, PetArt.CUE_ANNOYED)
    }

    fun dizzy() {
        poke()
        touched()
        setMood(Mood.DIZZY, 2.6f)
        tilt.vel += 400f
        art?.onCue(this, PetArt.CUE_DIZZY)
        say(lines.dizzy(), 2f)
    }

    fun onDoubleTap() {
        poke()
        touched()
        menuOpen = false
        startTrick(Trick.SPIN)
        burst(P_SPARKLE, 8)
        art?.onCue(this, PetArt.CUE_DOUBLE)
        say("Wheee! ✨", 1.4f)
        light()
        PetSoundEngine.play(petKind, PetSoundEvent.DOUBLE_TAP_SPIN)
    }

    /**
     * pet_play / Try it: a pack state, reaction, move or animation name (picture pets), or one of the moves every pet
     * has (dance, special, treat, nap, wave, spin, celebrate, angry, dizzy, think, pee, poop, stretch, groom).
     */
    fun remote(what: String, ms: Long): Boolean {
        poke()
        if (art?.onRemote(this, what, ms) == true) {
            lastInteraction = time
            return true
        }
        when (what.trim().lowercase()) {
            "dance" -> dance()
            "special" -> special()
            "treat", "eat" -> treat()
            "nap", "sleep", "sleeping" -> nap()
            "wave", "hello", "hi" -> waveHello()
            "spin", "tickle" -> onDoubleTap()
            "celebrate", "done", "attention", "happy" -> celebrate()
            "angry", "annoyed" -> angry()
            "dizzy", "error" -> dizzy()
            "think", "thinking", "working" -> if (!agentWorking) toggleThinking()
            "stop", "idle" -> if (agentWorking) toggleThinking()
            "pee", "urinate" -> startTrick(Trick.BATHROOM_PEE)
            "poop", "defecate" -> startTrick(Trick.BATHROOM_POOP)
            "stretch" -> startTrick(Trick.STRETCH)
            "groom", "scratch" -> startTrick(Trick.GROOM)
            "shiver" -> startTrick(Trick.SHIVER)
            "stumble" -> startTrick(Trick.STUMBLE)
            else -> return false
        }
        return true
    }

    /** Long-press: its menu, open [menuSeconds] (longer for the glance over other apps, which has more to read). */
    fun onLongPress(menuSeconds: Float = 6f) {
        poke()
        touched()
        strong()
        speechVisible = false
        menuOpen = true
        menuUntil = time + menuSeconds
        setMood(Mood.LOVE, 1.2f)
        burst(P_HEART, 2)
    }

    /** The menu is being used: it stays open [seconds] more. */
    fun keepMenuOpen(seconds: Float) {
        poke()
        if (menuOpen) menuUntil = max(menuUntil, time + seconds)
    }

    fun onDragStart() {
        poke()
        touched()
        held = true
        heldTime = 0f
        edgeHoldAccumS = 0f
        vx = 0f
        vy = 0f
        if (trick != Trick.NONE) endTrick()
        menuOpen = false
        shakeFlips = 0f
        lastDragSign = 0
        prevX = x
        prevY = y
        dragVx = 0f
        dragVy = 0f
        if (Random.nextInt(3) == 0) say(lines.grab(), 1.6f)
        light()
    }

    fun onDrag(dx: Float, dy: Float) {
        if (!held) return
        poke()
        x = (x + dx).coerceIn(minX(), maxX())
        y = (y + dy).coerceIn(minY(), maxY())
        lastInteraction = time
    }

    fun onDragEnd(velX: Float, velY: Float) {
        if (!held) return
        poke()
        held = false
        lastInteraction = time
        val maxV = 4200f * d
        vx = velX.coerceIn(-maxV, maxV)
        vy = velY.coerceIn(-maxV, maxV)
        val speed = hypot(vx, vy) / d
        when {
            time < tempMoodUntil && tempMood == Mood.DIZZY -> say(lines.dizzy(), 2f)
            speed > 1400f -> say(lines.fling(), 1.4f)
            speed < 150f -> {
                vx = 0f
                vy = 0f
                squash.vel += 5f
                setMood(Mood.HAPPY, 0.7f)
            }
        }
        shakeFlips = 0f
        lastDragSign = 0
    }

    // ---- long-press menu (and the "Try it" buttons in Settings) ----

    fun dance() {
        poke()
        touched()
        startTrick(Trick.DANCE)
        say(lines.dance(), 1.8f)
    }

    fun special() {
        poke()
        touched()
        menuOpen = false
        startTrick(Trick.SPECIAL)
    }

    fun treat() {
        poke()
        touched()
        menuOpen = false
        startTrick(Trick.EAT)
    }

    fun waveHello() {
        poke()
        touched()
        startTrick(Trick.WAVE)
        say(lines.hello(), 1.8f)
    }

    fun nap() {
        poke()
        menuOpen = false
        stopMusicChoreography()
        endTrick()
        sleeping = true
        nextFx = time + 0.4f
        lastInteraction = time
        say(lines.nap(), 1.6f)
    }

    /** Settings' "Think" button: acts as if the agent were working, until pressed again. */
    fun toggleThinking(): Boolean {
        val was = agentWorking
        agentWorking = !was
        poke()
        lastInteraction = time
        if (!was) {
            workStartedAt = time
            sleeping = false
            if (trick == Trick.WANDER || trick == Trick.CLIMB_EDGE || trick == Trick.YAWN || trick == Trick.STRETCH || trick == Trick.GROOM) endTrick()
            say(lines.work(), 1.8f)
        } else {
            celebrate()
        }
        return agentWorking
    }

    /** Says its name (tapping it in Settings): always shown, even with speech bubbles off. */
    fun sayName() {
        poke()
        touched()
        setMood(Mood.HAPPY, 1.4f)
        jump(220f)
        burst(P_HEART, 2)
        say(lines.name(), 1.8f, force = true)
        light()
    }

    fun hide() {
        poke()
        touched()
        startTrick(Trick.WAVE)
        say(lines.bye(), 1.2f)
        hideRequested = true
    }
}

/**
 * The single frame loop: fixed 1/60 s sub-steps, then one state write that redraws/re-places the pet.
 * Paces itself to the pet's wanted frame rate and parks with no frames at all while it rests (see the header).
 */
internal suspend fun runPetLoop(sim: PetSim) {
    // pet_play / Try it reach every pet on screen through here
    val remote: (com.example.pet.pack.PackRemote.Command) -> Unit = { c -> sim.remote(c.what, c.ms) }
    com.example.pet.pack.PackRemote.listen(remote)
    sim.art?.attach(sim)
    try {
        petLoop(sim)
    } finally {
        com.example.pet.pack.PackRemote.unlisten(remote)
        sim.art?.detach(sim)
    }
}

private suspend fun petLoop(sim: PetSim) {
    var last = 0L
    while (true) {
        val now = withFrameNanos { it }
        var dt = if (last == 0L) 1f / 60f else ((now - last) / 1_000_000_000f).coerceIn(0f, 0.25f)
        last = now
        while (dt > 0.0005f) {
            val h = min(dt, 1f / 60f)
            sim.step(h)
            dt -= h
        }
        sim.frame = now
        if (sim.canDeepRest()) {
            // Still pose: request no frames at all until the next scheduled wake or a touch/agent event.
            sim.beginRest()
            withTimeoutOrNull(sim.msUntilNextWake()) { sim.wakeSignal.receive() }
            sim.endRest()
            last = 0L
        } else {
            val fps = sim.targetFps()
            if (fps > 0) {
                // wake a little before the frame after the wanted interval (frame times are System.nanoTime based)
                val elapsedMs = ((System.nanoTime() - now) / 1_000_000f).coerceAtLeast(0f)
                val waitMs = 1000f / fps - elapsedMs - 4f
                if (waitMs >= 1f) delay(waitMs.toLong())
            }
        }
    }
}
