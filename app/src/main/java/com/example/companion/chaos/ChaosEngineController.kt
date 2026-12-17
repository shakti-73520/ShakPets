/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.chaos

import com.example.companion.sound.PetSoundEngine
import com.example.companion.sound.PetSoundEvent
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_CONFETTI
import com.example.pet.P_DIGITAL
import com.example.pet.P_HEART
import com.example.pet.P_SMOKE
import com.example.pet.P_SPARKLE
import com.example.pet.P_SUDS
import com.example.pet.PetKind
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Drives all 6 interactive Chaos & Superpower systems tailored to each [PetKind]:
 * 1) Screen-edge trampolines & portals
 * 2) Superpowers (Tornado Spin, Giant/Tiny Potion, Earthquake Stomp)
 * 3) Mini Arcade Target Battle (both pets zap floating targets with combo counter)
 * 4) Pet Evolution & Aura transformation
 * 5) Physics Toybox (Bubble Trap & Gravity Magnet)
 * 6) Pet-specific glowing footprint & particle trails
 */
internal class ChaosEngineController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loopJob: Job? = null
    private var powerJob: Job? = null

    private var sim: PetSim? = null
    private var buddySim: PetSim? = null
    private var screenOn = true

    private val _overlayState = MutableStateFlow(ChaosOverlayState())
    val overlayState: StateFlow<ChaosOverlayState> = _overlayState.asStateFlow()

    private val trailBuffer = ArrayList<TrailPoint>(28)
    private var lastTrailX = -1f
    private var lastTrailY = -1f

    private var portalCooldownMs = 0L
    private var portalActiveUntilMs = 0L
    private var portalLeftY = 0f
    private var portalRightY = 0f
    private var trampolineActive = false
    private var trampolineX = 0f
    private var trampolineY = 0f
    private var trampolineUntilMs = 0L

    private var targets = mutableListOf<ArcadeTarget>()
    private var beams = mutableListOf<ArcadeBeam>()
    private var comboCount = 0
    private var nextTargetId = 1
    private var lastBeamMs = 0L

    private var magnetActive = false
    private var magnetX = 0f
    private var magnetY = 0f
    private var magnetUntilMs = 0L
    private var magnetRot = 0f

    private var shockActive = false
    private var shockX = 0f
    private var shockY = 0f
    private var shockR = 0f
    private var shockAlpha = 0f

    private var tornadoActive = false
    private var lastAutoChaosMs = System.currentTimeMillis()

    fun attach(primary: PetSim?, buddy: PetSim? = null) {
        sim = primary
        buddySim = buddy
        if (primary != null) startLoop() else stop()
    }

    fun updateBuddy(buddy: PetSim?) {
        buddySim = buddy
    }

    fun onScreenStateChanged(on: Boolean) {
        screenOn = on
        if (on && sim != null) startLoop() else {
            loopJob?.cancel()
            loopJob = null
        }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
        powerJob?.cancel()
        powerJob = null
        targets.clear()
        beams.clear()
        trailBuffer.clear()
        magnetActive = false
        trampolineActive = false
        portalActiveUntilMs = 0L
        shockActive = false
        tornadoActive = false
        sim?.chaosScale = 1f
        sim?.bubbleTrapped = false
        sim?.superAuraIntensity = 0f
        buddySim?.chaosScale = 1f
        buddySim?.bubbleTrapped = false
        buddySim?.superAuraIntensity = 0f
        _overlayState.value = ChaosOverlayState()
    }

    private fun startLoop() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (isActive) {
                delay(40L) // ~25 Hz smooth simulation for trails, portals, targets, shockwaves
                step()
            }
        }
    }

    private fun step() {
        val s = sim ?: return
        val cfg = PetPreferences.settings.value.companion.chaos
        if (!cfg.enabled || !screenOn || s.videoMode || s.inMiniGame) {
            if (_overlayState.value.hasVisuals) _overlayState.value = ChaosOverlayState()
            return
        }

        val nowMs = System.currentTimeMillis()
        val w = s.boundsW
        val h = s.boundsH

        // 1. Evolution Aura hype decay / boost
        if (cfg.evolutionAuraEnabled) {
            if (s.superAuraUntilTime > s.time) {
                s.superAuraIntensity = (s.superAuraIntensity + 0.08f).coerceAtMost(1f)
            } else {
                val targetAura = if (s.musicDancing || s.danceHeatLevel > 0.65f || comboCount >= 3) 0.75f else 0f
                s.superAuraIntensity += (targetAura - s.superAuraIntensity) * 0.08f
                if (s.superAuraIntensity < 0.02f) s.superAuraIntensity = 0f
            }
        } else {
            s.superAuraIntensity = 0f
        }

        // 2. Footprint & Trail Recorder
        if (cfg.footprintTrailsEnabled && !s.held && !s.sleeping) {
            val moved = if (lastTrailX < 0f) 999f else hypot(s.x - lastTrailX, s.y - lastTrailY)
            if (moved > 18f * s.d && (abs(s.vx) > 25f * s.d || abs(s.vy) > 25f * s.d || s.isClimbing || s.isEdgeJumping)) {
                lastTrailX = s.x
                lastTrailY = s.y
                if (trailBuffer.size >= 26) trailBuffer.removeAt(0)
                trailBuffer.add(TrailPoint(s.x, s.y + s.r * 0.6f, 0.9f, s.petKind))
            }
        }
        if (trailBuffer.isNotEmpty()) {
            val it = trailBuffer.listIterator()
            while (it.hasNext()) {
                val tp = it.next()
                val nextA = tp.alpha - 0.032f
                if (nextA <= 0.02f) it.remove() else it.set(tp.copy(alpha = nextA))
            }
        }

        // 3. Parkour Trampoline & Edge Portals
        if (cfg.parkourPortalsEnabled && w > s.r * 4f && h > s.r * 4f) {
            if (!trampolineActive && nowMs > portalCooldownMs && (s.trick == Trick.WANDER || s.isClimbing) && Random.nextFloat() < 0.015f) {
                spawnParkourProps(s)
            }
            if (trampolineActive && nowMs > trampolineUntilMs) trampolineActive = false
            if (trampolineActive && !s.held && hypot(s.x - trampolineX, s.y - trampolineY) < s.r * 1.45f) {
                trampolineActive = false
                s.jump(310f)
                s.spin = 0f
                s.startTrick(Trick.SPIN)
                s.setMood(Mood.HAPPY, 1.8f)
                s.burst(P_SPARKLE, 6)
                PetSoundEngine.play(s.petKind, PetSoundEvent.JUMP)
                s.say("BOING! Triple flip! 🤸✨", 1.8f)
            }
            if (nowMs < portalActiveUntilMs && !s.held) {
                val nearLeft = hypot(s.x - s.r * 1.3f, s.y - portalLeftY) < s.r * 1.3f
                val nearRight = hypot(s.x - (w - s.r * 1.3f), s.y - portalRightY) < s.r * 1.3f
                if (nearLeft) {
                    s.x = w - s.r * 2.4f
                    s.y = portalRightY
                    s.vx = -120f * s.d
                    portalActiveUntilMs = 0L
                    s.burst(P_SPARKLE, 7)
                    PetSoundEngine.play(s.petKind, PetSoundEvent.DOUBLE_TAP_SPIN)
                    s.say("Portal warp! 🌀✨", 1.6f)
                } else if (nearRight) {
                    s.x = s.r * 2.4f
                    s.y = portalLeftY
                    s.vx = 120f * s.d
                    portalActiveUntilMs = 0L
                    s.burst(P_SPARKLE, 7)
                    PetSoundEngine.play(s.petKind, PetSoundEvent.DOUBLE_TAP_SPIN)
                    s.say("Portal warp! 🌀✨", 1.6f)
                }
            }
        } else {
            trampolineActive = false
            portalActiveUntilMs = 0L
        }

        // 4. Buoyant Soap-Bubble Trap physics
        if (s.bubbleTrapped && !s.held) {
            s.vx = cos(s.time * 1.4f) * 38f * s.d
            s.vy = sin(s.time * 2.4f) * 28f * s.d - 16f * s.d
            s.tilt.vel += sin(s.time * 3.1f) * 18f
        }

        // 5. Gravity Magnet Physics
        if (magnetActive) {
            if (nowMs > magnetUntilMs) {
                magnetActive = false
                s.burst(P_SPARKLE, 6)
            } else {
                magnetRot = (magnetRot + 14f) % 360f
                pullTowardMagnet(s)
                buddySim?.let { pullTowardMagnet(it) }
            }
        }

        // 6. Shockwave Ring
        if (shockActive) {
            shockR += 18f * s.d
            shockAlpha -= 0.055f
            if (shockAlpha <= 0f) shockActive = false
        }

        // 7. Arcade Target Battle
        if (targets.isNotEmpty()) {
            stepArcade(s, nowMs)
        } else if (beams.isNotEmpty()) {
            beams.clear()
        }

        // 8. Autonomous Chaos rotation when idle/free (every ~32s)
        if (!s.held && !s.sleeping && !s.musicDancing && s.trick == Trick.NONE &&
            !trampolineActive && nowMs >= portalActiveUntilMs && !magnetActive &&
            targets.isEmpty() && !s.bubbleTrapped && !tornadoActive &&
            nowMs - lastAutoChaosMs >= 32_000L
        ) {
            lastAutoChaosMs = nowMs
            val pool = buildList {
                if (cfg.parkourPortalsEnabled) add(ChaosPowerKind.PARKOUR_PORTALS)
                if (cfg.superpowersEnabled) {
                    add(ChaosPowerKind.TORNADO)
                    add(ChaosPowerKind.EARTHQUAKE)
                    add(ChaosPowerKind.GIANT)
                    add(ChaosPowerKind.TINY)
                }
                if (cfg.arcadeTargetsEnabled) add(ChaosPowerKind.ARCADE_WAVE)
                if (cfg.evolutionAuraEnabled) add(ChaosPowerKind.SUPER_AURA)
                if (cfg.toyboxEnabled) {
                    add(ChaosPowerKind.BUBBLE_TRAP)
                    add(ChaosPowerKind.GRAVITY_MAGNET)
                }
            }
            if (pool.isNotEmpty()) {
                triggerPower(pool.random())
            }
        }

        _overlayState.value = ChaosOverlayState(
            active = true,
            trampolineActive = trampolineActive,
            trampolineX = trampolineX,
            trampolineY = trampolineY,
            portalsActive = nowMs < portalActiveUntilMs,
            portalLeftY = portalLeftY,
            portalRightY = portalRightY,
            portalPhase = (nowMs % 2000L) / 2000f,
            targets = targets.toList(),
            beams = beams.toList(),
            comboCount = comboCount,
            magnetActive = magnetActive,
            magnetX = magnetX,
            magnetY = magnetY,
            magnetRotDeg = magnetRot,
            shockwaveActive = shockActive,
            shockwaveX = shockX,
            shockwaveY = shockY,
            shockwaveRadius = shockR,
            shockwaveAlpha = shockAlpha.coerceIn(0f, 1f),
            tornadoActive = tornadoActive,
            tornadoX = s.x,
            tornadoY = s.y,
            tornadoPhase = (nowMs % 900L) / 900f,
            trails = trailBuffer.toList(),
            themeKind = s.petKind
        )
    }

    private fun pullTowardMagnet(target: PetSim) {
        if (target.held) return
        val dx = magnetX - target.x
        val dy = magnetY - target.y
        val dist = hypot(dx, dy).coerceAtLeast(1f)
        // Swirl tangential + inward pull
        val tx = -dy / dist
        val ty = dx / dist
        target.vx = (dx / dist * 165f + tx * 115f) * target.d
        target.vy = (dy / dist * 165f + ty * 115f) * target.d
        target.tilt.vel += 28f
    }

    private fun stepArcade(s: PetSim, nowMs: Long) {
        val w = s.boundsW.coerceAtLeast(100f)
        val h = s.boundsH.coerceAtLeast(100f)
        val updated = ArrayList<ArcadeTarget>(targets.size)
        for (t in targets) {
            var nx = t.x + t.vx * 0.04f
            var ny = t.y + t.vy * 0.04f
            var nvx = t.vx
            var nvy = t.vy
            val pad = t.radiusDp * s.d * 1.4f
            if (nx < pad) { nx = pad; nvx = abs(nvx) }
            if (nx > w - pad) { nx = w - pad; nvx = -abs(nvx) }
            if (ny < pad * 2f) { ny = pad * 2f; nvy = abs(nvy) }
            if (ny > h - pad * 2f) { ny = h - pad * 2f; nvy = -abs(nvy) }
            updated.add(t.copy(x = nx, y = ny, vx = nvx, vy = nvy))
        }
        targets = updated

        // Fade beams
        beams = beams.mapNotNull { b ->
            val a = b.alpha - 0.14f
            if (a <= 0.05f) null else b.copy(alpha = a)
        }.toMutableList()

        // Pet fires energy beam at nearest target every ~750ms
        if (nowMs - lastBeamMs >= 750L && targets.isNotEmpty() && !s.held) {
            lastBeamMs = nowMs
            val tgt = targets.minByOrNull { hypot(it.x - s.x, it.y - s.y) } ?: return
            beams.add(ArcadeBeam(s.x, s.y, tgt.x, tgt.y, beamColorFor(s.petKind), 1.0f))
            buddySim?.let { b ->
                if (!b.held) beams.add(ArcadeBeam(b.x, b.y, tgt.x, tgt.y, beamColorFor(b.petKind), 1.0f))
            }
            s.jump(140f)
            PetSoundEngine.play(s.petKind, PetSoundEvent.SPECIAL_MOVE)
            targets.removeAll { it.id == tgt.id }
            comboCount++
            s.setMood(Mood.HAPPY, 1.5f)
            s.burst(P_SPARKLE, 5)
            if (targets.isEmpty()) {
                PetSoundEngine.play(s.petKind, PetSoundEvent.GOAL_CHEER)
                s.burst(P_CONFETTI, 12)
                s.say("WAVE CLEARED! COMBO x$comboCount! 🏆✨", 2.3f)
            } else {
                s.say("ZAP! COMBO x$comboCount! ⚡", 1.3f)
            }
        }
    }

    private fun spawnParkourProps(s: PetSim) {
        val nowMs = System.currentTimeMillis()
        portalCooldownMs = nowMs + 28_000L
        trampolineActive = true
        trampolineX = (s.boundsW * (0.25f + Random.nextFloat() * 0.5f))
        trampolineY = (s.boundsH - s.r * 1.65f).coerceAtLeast(s.r * 3f)
        trampolineUntilMs = nowMs + 11_000L

        portalLeftY = s.boundsH * (0.28f + Random.nextFloat() * 0.42f)
        portalRightY = s.boundsH * (0.28f + Random.nextFloat() * 0.42f)
        portalActiveUntilMs = nowMs + 12_000L
    }

    fun triggerPower(kind: ChaosPowerKind, force: Boolean = false) {
        val s = sim ?: return
        if (s.videoMode || s.inMiniGame) return
        val cfg = PetPreferences.settings.value.companion.chaos
        if (!force && !cfg.enabled) return
        s.poke()

        when (kind) {
            ChaosPowerKind.TORNADO -> {
                powerJob?.cancel()
                powerJob = scope.launch {
                    try {
                        tornadoActive = true
                        s.setMood(Mood.SURPRISED, 2.5f)
                        s.say("${tornadoLine(s.petKind)} 🌪️", 2.1f)
                        PetSoundEngine.play(s.petKind, PetSoundEvent.DOUBLE_TAP_SPIN)
                        for (i in 0 until 18) {
                            s.spin += 75f
                            s.jump(120f)
                            s.burst(if (s.petKind == PetKind.CINDER) P_SMOKE else P_SPARKLE, 3)
                            delay(110L)
                        }
                        s.spin = 0f
                    } finally {
                        tornadoActive = false
                    }
                }
            }
            ChaosPowerKind.GIANT -> {
                powerJob?.cancel()
                powerJob = scope.launch {
                    s.chaosScale = 1.85f
                    s.squash.vel -= 4f
                    s.jump(180f)
                    s.setMood(Mood.HAPPY, 2.5f)
                    PetSoundEngine.play(s.petKind, PetSoundEvent.SPECIAL_MOVE)
                    s.say("GIANT ${s.petKind.id.uppercase()} MODE! 🦖💥", 2.2f)
                    delay(11_000L)
                    s.chaosScale = 1f
                    s.squash.vel += 3f
                }
            }
            ChaosPowerKind.TINY -> {
                powerJob?.cancel()
                powerJob = scope.launch {
                    s.chaosScale = 0.54f
                    s.squash.vel += 4f
                    s.jump(220f)
                    s.setMood(Mood.LOVE, 2.5f)
                    PetSoundEngine.play(s.petKind, PetSoundEvent.JUMP)
                    s.say("Teeny tiny pocket mode! 🔬✨", 2.2f)
                    delay(11_000L)
                    s.chaosScale = 1f
                    s.squash.vel -= 3f
                }
            }
            ChaosPowerKind.EARTHQUAKE -> {
                s.jump(250f)
                s.squash.vel += 6.5f
                s.strong()
                shockActive = true
                shockX = s.x
                shockY = s.y + s.r * 0.6f
                shockR = s.r * 0.8f
                shockAlpha = 1.0f
                s.burst(P_SMOKE, 7)
                buddySim?.let { b ->
                    if (!b.held) {
                        b.jump(210f)
                        b.squash.vel += 5f
                        val dir = if (b.x >= s.x) 1f else -1f
                        b.vx += dir * 160f * b.d
                        b.burst(P_SMOKE, 4)
                    }
                }
                PetSoundEngine.play(s.petKind, PetSoundEvent.LAND)
                s.say("BOOM! Shockwave stomp! 💥", 1.9f)
            }
            ChaosPowerKind.ARCADE_WAVE -> {
                comboCount = 0
                targets.clear()
                val w = s.boundsW.coerceAtLeast(200f)
                val h = s.boundsH.coerceAtLeast(200f)
                repeat(4) { idx ->
                    targets.add(
                        ArcadeTarget(
                            id = nextTargetId++,
                            x = w * (0.18f + Random.nextFloat() * 0.64f),
                            y = h * (0.18f + Random.nextFloat() * 0.52f),
                            vx = (if (idx % 2 == 0) 1f else -1f) * (75f + Random.nextFloat() * 55f) * s.d,
                            vy = (if (Random.nextBoolean()) 1f else -1f) * (55f + Random.nextFloat() * 45f) * s.d
                        )
                    )
                }
                s.say("Target wave incoming! Zap 'em! 👾⚡", 2.0f)
            }
            ChaosPowerKind.BUBBLE_TRAP -> {
                powerJob?.cancel()
                powerJob = scope.launch {
                    s.bubbleTrapped = true
                    s.setMood(Mood.SURPRISED, 2.5f)
                    s.vy = -45f * s.d
                    s.vx = 35f * s.d
                    PetSoundEngine.play(s.petKind, PetSoundEvent.BATHROOM_RELIEF)
                    s.say("Floating in a bubble! Tap me to pop! 🫧", 2.4f)
                    delay(7_500L)
                    if (s.bubbleTrapped) {
                        s.bubbleTrapped = false
                        s.burst(P_SUDS, 7)
                        PetSoundEngine.play(s.petKind, PetSoundEvent.LAND)
                    }
                }
            }
            ChaosPowerKind.GRAVITY_MAGNET -> {
                magnetActive = true
                magnetX = (s.boundsW * 0.5f).coerceAtLeast(s.r * 2f)
                magnetY = (s.boundsH * 0.45f).coerceAtLeast(s.r * 2f)
                magnetUntilMs = System.currentTimeMillis() + 6_000L
                s.setMood(Mood.SURPRISED, 2.5f)
                PetSoundEngine.play(s.petKind, PetSoundEvent.DIZZY)
                s.say("WHOA! Gravity vortex! 🌀💫", 2.2f)
            }
            ChaosPowerKind.PARKOUR_PORTALS -> {
                spawnParkourProps(s)
                s.say("Trampoline & portals ready! 🦘🌀", 2.0f)
                powerJob?.cancel()
                powerJob = scope.launch {
                    // Actively steer pet onto the trampoline so parkour happens live!
                    var ticks = 0
                    while (trampolineActive && !s.held && ticks < 45) {
                        val dx = trampolineX - s.x
                        val dy = trampolineY - s.y
                        val dist = hypot(dx, dy).coerceAtLeast(1f)
                        if (dist < s.r * 1.2f) break
                        s.vx = dx / dist * 195f * s.d
                        s.vy = dy / dist * 195f * s.d
                        if (ticks % 12 == 0 && s.hop >= -2f * s.d) s.jump(125f)
                        ticks++
                        delay(45L)
                    }
                }
            }
            ChaosPowerKind.SUPER_AURA -> {
                s.superAuraUntilTime = s.time + 12f
                s.superAuraIntensity = 1f
                s.jump(210f)
                s.setMood(Mood.HAPPY, 3.0f)
                s.burst(P_SPARKLE, 8)
                PetSoundEngine.play(s.petKind, PetSoundEvent.HAPPY_CELEBRATE)
                s.say("${auraLine(s.petKind)} ⚡✨", 2.2f)
            }
        }
    }

    private fun tornadoLine(kind: PetKind): String = when (kind) {
        PetKind.CINDER -> "Fire vortex spin!"
        PetKind.FROST -> "Blizzard spin!"
        PetKind.KITSU -> "Nine-tail whirlwind!"
        PetKind.GEMMY -> "Crystal cyclone!"
        PetKind.BEEP -> "Turbo rotor engaged!"
        PetKind.MIST -> "Phantom swirl!"
        PetKind.LOTL -> "Whirlpool spin!"
        else -> "Hyper tornado!"
    }

    private fun auraLine(kind: PetKind): String = when (kind) {
        PetKind.CINDER -> "Inferno Dragon Form!"
        PetKind.FROST -> "Arctic Crystal Aura!"
        PetKind.KITSU -> "Nine-Tails Spirit Mode!"
        PetKind.GEMMY -> "Prism Overdrive!"
        PetKind.BEEP -> "Overclocked 9000!"
        PetKind.MIST -> "Cosmic Phantom Form!"
        PetKind.LOTL -> "Aqua Super Glow!"
        else -> "Super Evolution Aura!"
    }

    private fun beamColorFor(kind: PetKind): Long = when (kind) {
        PetKind.CINDER -> 0xFFFF6D00
        PetKind.FROST -> 0xFF4FC3F7
        PetKind.KITSU -> 0xFFFFAB40
        PetKind.GEMMY -> 0xFFE040FB
        PetKind.BEEP -> 0xFF00E676
        PetKind.MOCHI -> 0xFFFF80AB
        PetKind.MIST -> 0xFFB388FF
        PetKind.LOTL -> 0xFF18FFFF
        PetKind.PACK -> 0xFFFFD54F
    }
}
