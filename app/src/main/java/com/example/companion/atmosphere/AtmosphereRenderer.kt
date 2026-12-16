/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.atmosphere

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

/**
 * Reusable, delta-time driven, zero-per-frame-allocation full-screen atmosphere renderer.
 *
 * All particle pools and geometric paths live in flat pre-allocated arrays so overlay rendering
 * remains smooth above other Android apps with minimal GC pressure.
 */
class AtmosphereRenderer {

    private companion object {
        const val MAX_PRIMARY = 320
        const val MAX_SECONDARY = 48
        const val MAX_SPLASH = 42
        const val TWO_PI = (PI * 2.0).toFloat()
    }

    // Primary element pool
    private val pX = FloatArray(MAX_PRIMARY)
    private val pY = FloatArray(MAX_PRIMARY)
    private val pVx = FloatArray(MAX_PRIMARY)
    private val pVy = FloatArray(MAX_PRIMARY)
    private val pSize = FloatArray(MAX_PRIMARY)
    private val pPhase = FloatArray(MAX_PRIMARY)
    private val pRot = FloatArray(MAX_PRIMARY)
    private val pRotVel = FloatArray(MAX_PRIMARY)
    private val pDepth = FloatArray(MAX_PRIMARY)
    private val pKind = IntArray(MAX_PRIMARY)
    private var primaryCount = 0

    // Secondary blended layer pool (e.g. wind streaks over rain/leaves, or stars/meteors)
    private val sX = FloatArray(MAX_SECONDARY)
    private val sY = FloatArray(MAX_SECONDARY)
    private val sVx = FloatArray(MAX_SECONDARY)
    private val sVy = FloatArray(MAX_SECONDARY)
    private val sSize = FloatArray(MAX_SECONDARY)
    private val sPhase = FloatArray(MAX_SECONDARY)
    private val sKind = IntArray(MAX_SECONDARY)
    private var secondaryCount = 0

    // Bottom rain splash ripple pool
    private val spX = FloatArray(MAX_SPLASH)
    private val spY = FloatArray(MAX_SPLASH)
    private val spAge = FloatArray(MAX_SPLASH)
    private val spMax = FloatArray(MAX_SPLASH)
    private val spRad = FloatArray(MAX_SPLASH)
    private var splashCursor = 0

    // Lightning state (non-strobing, safety-capped)
    private var boltMainX = FloatArray(9)
    private var boltMainY = FloatArray(9)
    private var boltBranchX = FloatArray(5)
    private var boltBranchY = FloatArray(5)
    private var lightningAlpha = 0f
    private var nextLightningInSec = 4.5f
    private var lastLightningStartSec = -10f

    private var simTime = 0f
    private var windGust = 0f
    private var activePrimary: AtmosphereEffectType? = null
    private var activeSecondary: AtmosphereEffectType? = null
    private var initializedW = 0f
    private var initializedH = 0f

    // Reusable geometric Paths (allocated once per renderer)
    private val workPath = Path()
    private val sakuraPath = Path().apply {
        moveTo(0f, -1f)
        cubicTo(0.45f, -0.82f, 0.78f, -0.15f, 0.55f, 0.52f)
        cubicTo(0.32f, 0.92f, 0.12f, 0.95f, 0f, 0.70f)
        cubicTo(-0.12f, 0.95f, -0.32f, 0.92f, -0.55f, 0.52f)
        cubicTo(-0.78f, -0.15f, -0.45f, -0.82f, 0f, -1f)
        close()
    }
    private val autumnLeafPath = Path().apply {
        moveTo(0f, -1f)
        lineTo(0.24f, -0.42f)
        lineTo(0.85f, -0.55f)
        lineTo(0.48f, -0.05f)
        lineTo(0.95f, 0.30f)
        lineTo(0.30f, 0.38f)
        lineTo(0.42f, 0.85f)
        lineTo(0f, 0.62f)
        lineTo(-0.42f, 0.85f)
        lineTo(-0.30f, 0.38f)
        lineTo(-0.95f, 0.30f)
        lineTo(-0.48f, -0.05f)
        lineTo(-0.85f, -0.55f)
        lineTo(-0.24f, -0.42f)
        close()
    }
    private val sparklePath = Path().apply {
        moveTo(0f, -1f)
        quadraticTo(0.14f, -0.14f, 1f, 0f)
        quadraticTo(0.14f, 0.14f, 0f, 1f)
        quadraticTo(-0.14f, 0.14f, -1f, 0f)
        quadraticTo(-0.14f, -0.14f, 0f, -1f)
        close()
    }
    private val featherPath = Path().apply {
        moveTo(0f, -1f)
        cubicTo(0.55f, -0.72f, 0.62f, -0.04f, 0.34f, 0.46f)
        lineTo(0.22f, 0.36f)
        lineTo(0.28f, 0.66f)
        cubicTo(0.18f, 0.86f, 0.08f, 0.96f, 0f, 1.0f)
        cubicTo(-0.08f, 0.96f, -0.20f, 0.84f, -0.32f, 0.62f)
        lineTo(-0.20f, 0.44f)
        lineTo(-0.36f, 0.48f)
        cubicTo(-0.60f, -0.02f, -0.52f, -0.70f, 0f, -1f)
        close()
    }

    fun reset() {
        primaryCount = 0
        secondaryCount = 0
        for (i in 0 until MAX_SPLASH) spAge[i] = 999f
        lightningAlpha = 0f
        nextLightningInSec = 3.5f
        simTime = 0f
        activePrimary = null
        activeSecondary = null
        initializedW = 0f
        initializedH = 0f
    }

    fun step(
        dtSec: Float,
        width: Float,
        height: Float,
        config: AtmosphereConfig,
        primary: AtmosphereEffectType,
        secondary: AtmosphereEffectType? = null,
        intensityMultiplier: Float = 1f,
        thermalThrottleFactor: Float = 1f
    ) {
        if (width <= 1f || height <= 1f || !dtSec.isFinite()) return
        val dt = dtSec.coerceIn(0.001f, 0.08f)
        simTime += dt
        windGust = sin(simTime * 0.42f) * 0.35f + sin(simTime * 1.13f) * 0.18f

        val custom = config.customFor(primary)
        val desiredPrimary = desiredCount(primary, config, custom, intensityMultiplier, thermalThrottleFactor)
        val desiredSecondary = if (secondary != null && config.blendingEnabled) {
            min(MAX_SECONDARY, (16 * config.performanceMode.particleFactor * thermalThrottleFactor).toInt().coerceAtLeast(5))
        } else 0

        if (activePrimary != primary || abs(initializedW - width) > 20f || abs(initializedH - height) > 20f) {
            activePrimary = primary
            initializedW = width
            initializedH = height
            seedPrimaryPool(primary, desiredPrimary, width, height, config)
            for (i in 0 until MAX_SPLASH) spAge[i] = 999f
            lightningAlpha = 0f
            nextLightningInSec = if (primary == AtmosphereEffectType.THUNDERSTORM) 1.4f else 4.2f
        } else {
            primaryCount = desiredPrimary
        }

        if (activeSecondary != secondary || (desiredSecondary > 0 && secondaryCount == 0)) {
            activeSecondary = secondary
            if (secondary != null && desiredSecondary > 0) {
                seedSecondaryPool(secondary, desiredSecondary, width, height)
            } else {
                secondaryCount = 0
            }
        } else if (desiredSecondary == 0) {
            secondaryCount = 0
        }

        stepPrimaryPool(primary, dt, width, height, config, custom, intensityMultiplier)
        if (secondary != null && secondaryCount > 0) {
            stepSecondaryPool(secondary, dt, width, height, config)
        }
        stepSplashes(dt)
        stepLightning(primary, dt, width, height, config)
    }

    fun draw(
        scope: DrawScope,
        config: AtmosphereConfig,
        state: ActiveAtmosphereState
    ) {
        val primary = state.primaryEffect ?: return
        val alpha = state.alpha.coerceIn(0f, 1f)
        if (alpha <= 0.005f) return

        val w = scope.size.width
        val h = scope.size.height
        if (w <= 1f || h <= 1f) return

        val custom = config.customFor(primary)
        val masterAlpha = (alpha * custom.opacity).coerceIn(0f, 1f)

        // Optional compatible secondary layer behind primary
        state.secondaryEffect?.takeIf { config.blendingEnabled && secondaryCount > 0 }?.let { sec ->
            drawSecondaryEffect(scope, sec, w, h, masterAlpha * 0.65f, config)
        }

        drawPrimaryEffect(scope, primary, w, h, masterAlpha, config, custom, state.intensityMultiplier)
    }

    private fun desiredCount(
        type: AtmosphereEffectType,
        config: AtmosphereConfig,
        custom: EffectCustomization,
        intensityMult: Float,
        thermalFactor: Float
    ): Int {
        val perf = config.performanceMode.particleFactor * thermalFactor * custom.densityScale * intensityMult
        val base = when (type) {
            AtmosphereEffectType.RAINFALL -> (52 * config.rain.intensity.factor * config.rain.density).toInt()
            AtmosphereEffectType.THUNDERSTORM -> 68
            AtmosphereEffectType.SNOWFALL -> 46
            AtmosphereEffectType.SAKURA -> 44
            AtmosphereEffectType.AUTUMN -> 28
            AtmosphereEffectType.FIREFLIES -> 24
            AtmosphereEffectType.UNDERWATER -> 30
            AtmosphereEffectType.AURORA -> 34 // stars behind aurora ribbons
            AtmosphereEffectType.METEOR_SHOWER -> 34
            AtmosphereEffectType.WIND -> 24
            AtmosphereEffectType.MAGICAL_DUST -> 36
            AtmosphereEffectType.COSMIC_SPACE -> 56
            AtmosphereEffectType.PIXEL_GLITCH -> 20
            AtmosphereEffectType.FLOATING_FEATHERS -> 32
            AtmosphereEffectType.RAINBOW_MIST -> 26
            AtmosphereEffectType.FALLING_EMBERS -> 42
        }
        return (base * perf).toInt().coerceIn(6, MAX_PRIMARY)
    }

    private fun seedPrimaryPool(
        type: AtmosphereEffectType,
        count: Int,
        w: Float,
        h: Float,
        config: AtmosphereConfig
    ) {
        primaryCount = count.coerceIn(0, MAX_PRIMARY)
        for (i in 0 until MAX_PRIMARY) {
            respawnPrimary(i, type, w, h, randomY = true, config = config)
        }
    }

    private fun seedSecondaryPool(type: AtmosphereEffectType, count: Int, w: Float, h: Float) {
        secondaryCount = count.coerceIn(0, MAX_SECONDARY)
        for (i in 0 until secondaryCount) {
            sX[i] = Random.nextFloat() * w
            sY[i] = Random.nextFloat() * h
            sPhase[i] = Random.nextFloat() * TWO_PI
            sKind[i] = Random.nextInt(4)
            sSize[i] = 0.7f + Random.nextFloat() * 0.8f
            when (type) {
                AtmosphereEffectType.WIND -> {
                    sVx[i] = 280f + Random.nextFloat() * 240f
                    sVy[i] = -15f + Random.nextFloat() * 45f
                }
                AtmosphereEffectType.METEOR_SHOWER -> {
                    sVx[i] = 420f + Random.nextFloat() * 280f
                    sVy[i] = 240f + Random.nextFloat() * 190f
                }
                else -> {
                    sVx[i] = (Random.nextFloat() - 0.5f) * 45f
                    sVy[i] = 35f + Random.nextFloat() * 65f
                }
            }
        }
    }

    private fun respawnPrimary(
        i: Int,
        type: AtmosphereEffectType,
        w: Float,
        h: Float,
        randomY: Boolean,
        config: AtmosphereConfig
    ) {
        val depth = 0.45f + Random.nextFloat() * 0.75f
        pDepth[i] = depth
        pPhase[i] = Random.nextFloat() * TWO_PI
        pRot[i] = Random.nextFloat() * 360f
        pKind[i] = Random.nextInt(6)

        when (type) {
            AtmosphereEffectType.RAINFALL, AtmosphereEffectType.THUNDERSTORM -> {
                val rCfg = config.rain
                val isStorm = type == AtmosphereEffectType.THUNDERSTORM
                val baseSpeed = (if (isStorm) 1150f else 820f * rCfg.speedScale) * depth *
                    (if (isStorm) 1.25f else rCfg.intensity.factor.coerceIn(0.75f, 1.35f))
                val angleRad = Math.toRadians(if (isStorm) 17.0 else rCfg.diagonalAngleDeg.toDouble()).toFloat()
                val dir = if (isStorm) 0.65f else rCfg.windDirection
                pVy[i] = baseSpeed
                pVx[i] = tan(angleRad) * baseSpeed * dir
                pSize[i] = (if (isStorm) 24f else 18f * rCfg.dropletSize) * depth
                pX[i] = Random.nextFloat() * (w + 180f) - 90f
                pY[i] = if (randomY) Random.nextFloat() * h else -Random.nextFloat() * h * 0.25f
                pRotVel[i] = 0f
            }
            AtmosphereEffectType.SNOWFALL -> {
                pSize[i] = (3.2f + Random.nextFloat() * 5.8f) * depth
                pVy[i] = (55f + Random.nextFloat() * 65f) * depth
                pVx[i] = (Random.nextFloat() - 0.5f) * 32f
                pX[i] = Random.nextFloat() * w
                pY[i] = if (randomY) Random.nextFloat() * h else -20f
                pRotVel[i] = (Random.nextFloat() - 0.5f) * 55f
            }
            AtmosphereEffectType.SAKURA -> {
                pSize[i] = (7f + Random.nextFloat() * 6f) * depth
                pVy[i] = (62f + Random.nextFloat() * 52f) * depth
                pVx[i] = 28f + Random.nextFloat() * 44f
                pX[i] = Random.nextFloat() * w
                pY[i] = if (randomY) Random.nextFloat() * h else -25f
                pRotVel[i] = (Random.nextFloat() - 0.5f) * 90f
            }
            AtmosphereEffectType.AUTUMN -> {
                pSize[i] = (9f + Random.nextFloat() * 7.5f) * depth
                pVy[i] = (72f + Random.nextFloat() * 60f) * depth
                pVx[i] = (Random.nextFloat() - 0.35f) * 65f
                pX[i] = Random.nextFloat() * w
                pY[i] = if (randomY) Random.nextFloat() * h else -28f
                pRotVel[i] = (Random.nextFloat() - 0.5f) * 120f
            }
            AtmosphereEffectType.FIREFLIES -> {
                pSize[i] = (3.2f + Random.nextFloat() * 3.8f) * depth
                pVx[i] = (Random.nextFloat() - 0.5f) * 34f
                pVy[i] = (Random.nextFloat() - 0.5f) * 26f
                pX[i] = Random.nextFloat() * w
                pY[i] = h * (0.22f + Random.nextFloat() * 0.72f)
                pRotVel[i] = 0f
            }
            AtmosphereEffectType.UNDERWATER -> {
                pSize[i] = (4.5f + Random.nextFloat() * 9.5f) * depth
                pVy[i] = -(75f + Random.nextFloat() * 95f) * depth
                pVx[i] = (Random.nextFloat() - 0.5f) * 22f
                pX[i] = Random.nextFloat() * w
                pY[i] = if (randomY) Random.nextFloat() * h else h + 25f
                pRotVel[i] = 0f
            }
            AtmosphereEffectType.AURORA, AtmosphereEffectType.COSMIC_SPACE -> {
                pSize[i] = (1.5f + Random.nextFloat() * 2.8f) * depth
                pVx[i] = (Random.nextFloat() - 0.5f) * 8f
                pVy[i] = (Random.nextFloat() - 0.5f) * 6f
                pX[i] = Random.nextFloat() * w
                pY[i] = if (type == AtmosphereEffectType.AURORA) Random.nextFloat() * h * 0.55f else Random.nextFloat() * h
                pRotVel[i] = 0f
            }
            AtmosphereEffectType.METEOR_SHOWER -> {
                val isMeteor = (i % 5 == 0)
                if (isMeteor) {
                    pSize[i] = 58f + Random.nextFloat() * 68f
                    pVx[i] = 480f + Random.nextFloat() * 340f
                    pVy[i] = 300f + Random.nextFloat() * 220f
                    pX[i] = Random.nextFloat() * w * 0.85f - w * 0.15f
                    pY[i] = if (randomY) Random.nextFloat() * h * 0.65f else -Random.nextFloat() * h * 0.35f
                } else {
                    // Twinkle stars
                    pSize[i] = 1.6f + Random.nextFloat() * 2.2f
                    pVx[i] = 0f
                    pVy[i] = 0f
                    pX[i] = Random.nextFloat() * w
                    pY[i] = Random.nextFloat() * h * 0.78f
                }
                pRotVel[i] = 0f
            }
            AtmosphereEffectType.WIND -> {
                pSize[i] = (18f + Random.nextFloat() * 32f) * depth
                pVx[i] = (340f + Random.nextFloat() * 320f) * depth
                pVy[i] = (-18f + Random.nextFloat() * 44f) * depth
                pX[i] = if (randomY) Random.nextFloat() * w else -120f
                pY[i] = Random.nextFloat() * h
                pRotVel[i] = (Random.nextFloat() - 0.5f) * 140f
            }
            AtmosphereEffectType.MAGICAL_DUST, AtmosphereEffectType.RAINBOW_MIST -> {
                pSize[i] = (4.5f + Random.nextFloat() * 6.5f) * depth
                pVx[i] = (Random.nextFloat() - 0.5f) * 32f
                pVy[i] = -28f - Random.nextFloat() * 36f
                pX[i] = Random.nextFloat() * w
                pY[i] = if (randomY) Random.nextFloat() * h else h + 20f
                pRotVel[i] = (Random.nextFloat() - 0.5f) * 85f
            }
            AtmosphereEffectType.PIXEL_GLITCH -> {
                pSize[i] = (12f + Random.nextFloat() * 38f) * depth
                pVx[i] = (Random.nextFloat() - 0.5f) * 160f
                pVy[i] = 18f + Random.nextFloat() * 38f
                pX[i] = Random.nextFloat() * w
                pY[i] = Random.nextFloat() * h
                pRotVel[i] = 0f
            }
            AtmosphereEffectType.FLOATING_FEATHERS -> {
                pSize[i] = (10f + Random.nextFloat() * 8f) * depth
                pVy[i] = (38f + Random.nextFloat() * 34f) * depth
                pVx[i] = (Random.nextFloat() - 0.5f) * 28f
                pX[i] = Random.nextFloat() * w
                pY[i] = if (randomY) Random.nextFloat() * h else -30f
                pRotVel[i] = 0f
            }
            AtmosphereEffectType.FALLING_EMBERS -> {
                pSize[i] = (3.2f + Random.nextFloat() * 4.5f) * depth
                pVy[i] = -(75f + Random.nextFloat() * 85f) * depth // Glowing embers rise gently
                pVx[i] = (Random.nextFloat() - 0.5f) * 48f
                pX[i] = Random.nextFloat() * w
                pY[i] = if (randomY) Random.nextFloat() * h else h + 15f
                pRotVel[i] = 0f
            }
        }
    }

    private fun stepPrimaryPool(
        type: AtmosphereEffectType,
        dt: Float,
        w: Float,
        h: Float,
        config: AtmosphereConfig,
        custom: EffectCustomization,
        intensityMult: Float
    ) {
        val speedFactor = custom.speedScale * (0.75f + 0.25f * intensityMult)
        for (i in 0 until primaryCount) {
            pPhase[i] = (pPhase[i] + dt * (1.8f + pDepth[i])) % TWO_PI
            pRot[i] = (pRot[i] + pRotVel[i] * dt * speedFactor) % 360f

            when (type) {
                AtmosphereEffectType.RAINFALL, AtmosphereEffectType.THUNDERSTORM -> {
                    val gustDx = windGust * 95f * pDepth[i]
                    pX[i] += (pVx[i] + gustDx) * dt * speedFactor
                    pY[i] += pVy[i] * dt * speedFactor
                    val groundY = h * (0.94f + 0.05f * (i % 3) / 2f)
                    if (pY[i] >= groundY) {
                        val splashChance = if (type == AtmosphereEffectType.THUNDERSTORM) 0.55f else (0.35f * config.rain.splashIntensity)
                        if (Random.nextFloat() < splashChance) {
                            spawnSplash(pX[i].coerceIn(8f, w - 8f), groundY, 7f + pDepth[i] * 7f)
                        }
                        respawnPrimary(i, type, w, h, randomY = false, config = config)
                    } else if (pX[i] < -120f) {
                        pX[i] += w + 180f
                    } else if (pX[i] > w + 120f) {
                        pX[i] -= w + 180f
                    }
                }
                AtmosphereEffectType.SNOWFALL, AtmosphereEffectType.SAKURA, AtmosphereEffectType.AUTUMN -> {
                    val swayAmp = when (type) {
                        AtmosphereEffectType.SAKURA -> 44f
                        AtmosphereEffectType.AUTUMN -> 58f
                        else -> 26f
                    }
                    val sway = sin(pPhase[i]) * swayAmp + windGust * 38f
                    pX[i] += (pVx[i] + sway) * dt * speedFactor
                    pY[i] += pVy[i] * dt * speedFactor
                    if (pY[i] > h + 32f) {
                        respawnPrimary(i, type, w, h, randomY = false, config = config)
                    } else {
                        if (pX[i] < -35f) pX[i] += w + 65f
                        if (pX[i] > w + 35f) pX[i] -= w + 65f
                    }
                }
                AtmosphereEffectType.FLOATING_FEATHERS -> {
                    val rock = sin(pPhase[i] * 1.15f)
                    pX[i] += (pVx[i] + rock * 48f) * dt * speedFactor
                    pY[i] += pVy[i] * dt * speedFactor * (0.75f + 0.25f * abs(rock))
                    pRot[i] = rock * 32f
                    if (pY[i] > h + 36f) respawnPrimary(i, type, w, h, randomY = false, config = config)
                }
                AtmosphereEffectType.FIREFLIES -> {
                    pX[i] += (pVx[i] + sin(pPhase[i] * 0.9f) * 22f) * dt * speedFactor
                    pY[i] += (pVy[i] + cos(pPhase[i] * 1.1f) * 18f) * dt * speedFactor
                    if (pX[i] < 10f || pX[i] > w - 10f) pVx[i] = -pVx[i]
                    if (pY[i] < h * 0.14f || pY[i] > h * 0.95f) pVy[i] = -pVy[i]
                }
                AtmosphereEffectType.UNDERWATER, AtmosphereEffectType.MAGICAL_DUST,
                AtmosphereEffectType.RAINBOW_MIST, AtmosphereEffectType.FALLING_EMBERS -> {
                    val drift = sin(pPhase[i] * 1.3f) * (if (type == AtmosphereEffectType.FALLING_EMBERS) 34f else 20f)
                    pX[i] += (pVx[i] + drift) * dt * speedFactor
                    pY[i] += pVy[i] * dt * speedFactor
                    if (pY[i] < -30f) respawnPrimary(i, type, w, h, randomY = false, config = config)
                    if (pX[i] < -20f) pX[i] += w + 35f
                    if (pX[i] > w + 20f) pX[i] -= w + 35f
                }
                AtmosphereEffectType.METEOR_SHOWER -> {
                    if (i % 5 == 0) {
                        pX[i] += pVx[i] * dt * speedFactor
                        pY[i] += pVy[i] * dt * speedFactor
                        if (pX[i] > w + 160f || pY[i] > h + 160f) {
                            respawnPrimary(i, type, w, h, randomY = false, config = config)
                        }
                    }
                }
                AtmosphereEffectType.WIND -> {
                    pX[i] += pVx[i] * dt * speedFactor
                    pY[i] += (pVy[i] + sin(pPhase[i]) * 24f) * dt * speedFactor
                    if (pX[i] > w + 160f) respawnPrimary(i, type, w, h, randomY = false, config = config)
                }
                AtmosphereEffectType.PIXEL_GLITCH -> {
                    // Non-strobing smooth step every ~0.22s for authentic retro drift
                    pX[i] += pVx[i] * dt * speedFactor
                    pY[i] += pVy[i] * dt * speedFactor
                    if (pX[i] < -50f) pX[i] += w + 90f
                    if (pX[i] > w + 50f) pX[i] -= w + 90f
                    if (pY[i] > h + 30f) pY[i] = -20f
                }
                AtmosphereEffectType.AURORA, AtmosphereEffectType.COSMIC_SPACE -> {
                    pX[i] = (pX[i] + pVx[i] * dt + w) % w
                    pY[i] = (pY[i] + pVy[i] * dt + h) % h
                }
            }
        }
    }

    private fun stepSecondaryPool(
        type: AtmosphereEffectType,
        dt: Float,
        w: Float,
        h: Float,
        config: AtmosphereConfig
    ) {
        val factor = config.customFor(type).speedScale
        for (i in 0 until secondaryCount) {
            sPhase[i] = (sPhase[i] + dt * 2.1f) % TWO_PI
            sX[i] += sVx[i] * dt * factor
            sY[i] += (sVy[i] + sin(sPhase[i]) * 18f) * dt * factor
            if (sX[i] > w + 100f) sX[i] = -80f
            if (sX[i] < -100f) sX[i] = w + 80f
            if (sY[i] > h + 60f) sY[i] = -40f
        }
    }

    private fun spawnSplash(x: Float, y: Float, maxRadius: Float) {
        val idx = splashCursor % MAX_SPLASH
        splashCursor++
        spX[idx] = x
        spY[idx] = y
        spAge[idx] = 0f
        spMax[idx] = 0.26f + Random.nextFloat() * 0.14f
        spRad[idx] = maxRadius
    }

    private fun stepSplashes(dt: Float) {
        for (i in 0 until MAX_SPLASH) {
            if (spAge[i] < spMax[i]) {
                spAge[i] += dt
            }
        }
    }

    private fun stepLightning(
        primary: AtmosphereEffectType,
        dt: Float,
        w: Float,
        h: Float,
        config: AtmosphereConfig
    ) {
        if (lightningAlpha > 0f) {
            lightningAlpha = max(0f, lightningAlpha - dt * 2.4f)
        }
        val allowLightning = primary == AtmosphereEffectType.THUNDERSTORM ||
            (primary == AtmosphereEffectType.RAINFALL && config.rain.lightningFreq > 0.08f)
        if (!allowLightning) return

        nextLightningInSec -= dt
        // Enforce minimum safe interval between flashes when Reduced Flashing is on (no strobing!)
        val minInterval = if (config.reducedFlashing) 4.2f else 2.4f
        if (nextLightningInSec <= 0f && simTime - lastLightningStartSec >= minInterval) {
            lastLightningStartSec = simTime
            val freq = if (primary == AtmosphereEffectType.THUNDERSTORM) 1f else config.rain.lightningFreq
            nextLightningInSec = (minInterval + Random.nextFloat() * 5.5f) / freq.coerceIn(0.25f, 1.2f)
            lightningAlpha = if (config.reducedFlashing) 0.13f else 0.24f

            // Build procedural jagged bolt
            var bx = w * (0.18f + Random.nextFloat() * 0.64f)
            var by = 0f
            val stepH = (h * 0.56f) / (boltMainX.size - 1)
            for (k in boltMainX.indices) {
                boltMainX[k] = bx
                boltMainY[k] = by
                bx += (Random.nextFloat() - 0.5f) * w * 0.09f
                by += stepH
            }
            val splitIdx = 2 + Random.nextInt(3)
            var rx = boltMainX[splitIdx]
            var ry = boltMainY[splitIdx]
            val side = if (Random.nextBoolean()) 1f else -1f
            for (k in boltBranchX.indices) {
                boltBranchX[k] = rx
                boltBranchY[k] = ry
                rx += side * (w * 0.045f) + (Random.nextFloat() - 0.5f) * 14f
                ry += stepH * 0.72f
            }
        }
    }

    private fun drawPrimaryEffect(
        scope: DrawScope,
        type: AtmosphereEffectType,
        w: Float,
        h: Float,
        alpha: Float,
        config: AtmosphereConfig,
        custom: EffectCustomization,
        intensityMult: Float
    ) {
        val scale = custom.particleScale
        val bright = custom.brightness
        when (type) {
            AtmosphereEffectType.RAINFALL -> drawRain(scope, w, h, alpha, config, scale, stormMode = false)
            AtmosphereEffectType.THUNDERSTORM -> drawRain(scope, w, h, alpha, config, scale, stormMode = true)
            AtmosphereEffectType.SNOWFALL -> drawSnow(scope, w, h, alpha, scale, bright)
            AtmosphereEffectType.SAKURA -> drawSakura(scope, w, h, alpha, scale, bright)
            AtmosphereEffectType.AUTUMN -> drawAutumn(scope, alpha, scale)
            AtmosphereEffectType.FIREFLIES -> drawFireflies(scope, alpha, scale, bright)
            AtmosphereEffectType.UNDERWATER -> drawUnderwater(scope, w, h, alpha, scale)
            AtmosphereEffectType.AURORA -> drawAurora(scope, w, h, alpha, bright)
            AtmosphereEffectType.METEOR_SHOWER -> drawMeteorShower(scope, alpha, scale, bright)
            AtmosphereEffectType.WIND -> drawWind(scope, w, h, alpha, scale)
            AtmosphereEffectType.MAGICAL_DUST -> drawMagicalDust(scope, alpha, scale, bright)
            AtmosphereEffectType.COSMIC_SPACE -> drawCosmicSpace(scope, w, h, alpha, scale)
            AtmosphereEffectType.PIXEL_GLITCH -> drawPixelGlitch(scope, w, h, alpha, scale, config.reducedFlashing)
            AtmosphereEffectType.FLOATING_FEATHERS -> drawFeathers(scope, w, h, alpha, scale)
            AtmosphereEffectType.RAINBOW_MIST -> drawRainbowMist(scope, w, h, alpha, scale)
            AtmosphereEffectType.FALLING_EMBERS -> drawEmbers(scope, w, h, alpha, scale, bright)
        }
    }

    private fun drawRain(
        scope: DrawScope,
        w: Float,
        h: Float,
        alpha: Float,
        config: AtmosphereConfig,
        scale: Float,
        stormMode: Boolean
    ) {
        val rCfg = config.rain
        val baseColor = if (stormMode) Color(0xFF7CB8FF) else Color(rCfg.tint.argbPrimary)
        val mistColor = if (stormMode) Color(0xFF1A2538) else Color(rCfg.tint.argbMist)
        val tr = if (stormMode) alpha else (alpha * (0.28f + 0.72f * rCfg.transparency)).coerceIn(0f, 1f)
        val mistAmt = if (stormMode) 0.50f else rCfg.mistAmount

        // Atmospheric mist top + bottom veil
        if (mistAmt > 0.04f) {
            scope.drawRect(
                brush = Brush.verticalGradient(
                    0f to mistColor.copy(alpha = (mistAmt * 0.24f * tr).coerceIn(0f, 0.30f)),
                    0.32f to Color.Transparent,
                    0.78f to Color.Transparent,
                    1f to mistColor.copy(alpha = (mistAmt * 0.28f * tr).coerceIn(0f, 0.34f))
                ),
                size = Size(w, h)
            )
        }

        // Lightning flash & branching bolt
        if (lightningAlpha > 0.005f) {
            scope.drawRect(
                color = Color(0xFFE6F0FF).copy(alpha = lightningAlpha * tr),
                size = Size(w, h)
            )
            if (boltMainX.isNotEmpty()) {
                workPath.reset()
                workPath.moveTo(boltMainX[0], boltMainY[0])
                for (k in 1 until boltMainX.size) workPath.lineTo(boltMainX[k], boltMainY[k])
                scope.drawPath(
                    path = workPath,
                    color = Color(0xFF1A437A).copy(alpha = min(0.55f, lightningAlpha * 2.5f) * tr),
                    style = Stroke(width = 5.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                scope.drawPath(
                    path = workPath,
                    color = Color(0xFFFFFFFF).copy(alpha = min(0.92f, lightningAlpha * 4.2f) * tr),
                    style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                workPath.reset()
                workPath.moveTo(boltBranchX[0], boltBranchY[0])
                for (k in 1 until boltBranchX.size) workPath.lineTo(boltBranchX[k], boltBranchY[k])
                scope.drawPath(
                    path = workPath,
                    color = Color(0xFFBFE3FF).copy(alpha = min(0.78f, lightningAlpha * 3.2f) * tr),
                    style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }

        // Rain streaks with deep contrast under-stroke so drops stand out cleanly on bright screens
        val contrastRim = Color(0xFF1A437A)
        for (i in 0 until primaryCount) {
            val speed = max(1f, hypot2(pVx[i], pVy[i]))
            val len = pSize[i] * scale
            val dx = (pVx[i] / speed) * len
            val dy = (pVy[i] / speed) * len
            val streakAlpha = ((0.58f + 0.42f * pDepth[i]) * tr).coerceIn(0f, 0.98f)
            val width = (1.3f + 1.4f * pDepth[i]) * scale
            val startPt = Offset(pX[i], pY[i])
            val endPt = Offset(pX[i] - dx, pY[i] - dy)
            scope.drawLine(
                color = contrastRim.copy(alpha = (streakAlpha * 0.45f).coerceIn(0f, 0.48f)),
                start = startPt,
                end = endPt,
                strokeWidth = width + 1.3f,
                cap = StrokeCap.Round
            )
            scope.drawLine(
                color = baseColor.copy(alpha = streakAlpha),
                start = startPt,
                end = endPt,
                strokeWidth = width,
                cap = StrokeCap.Round
            )
        }

        // Ground ripples / droplet splashes
        for (i in 0 until MAX_SPLASH) {
            val age = spAge[i]
            val maxA = spMax[i]
            if (age < maxA) {
                val p = (age / maxA).coerceIn(0f, 1f)
                val rad = spRad[i] * (0.28f + p * 0.95f)
                val a = ((1f - p) * 0.75f * tr).coerceIn(0f, 0.78f)
                scope.drawOval(
                    color = contrastRim.copy(alpha = (a * 0.48f).coerceIn(0f, 0.42f)),
                    topLeft = Offset(spX[i] - rad, spY[i] - rad * 0.35f),
                    size = Size(rad * 2f, rad * 0.7f),
                    style = Stroke(width = 2.6f)
                )
                scope.drawOval(
                    color = baseColor.copy(alpha = a),
                    topLeft = Offset(spX[i] - rad, spY[i] - rad * 0.35f),
                    size = Size(rad * 2f, rad * 0.7f),
                    style = Stroke(width = 1.8f)
                )
            }
        }
    }

    private fun drawSnow(scope: DrawScope, w: Float, h: Float, alpha: Float, scale: Float, bright: Float) {
        scope.drawRect(
            brush = Brush.verticalGradient(
                0f to Color(0xFF9AC8F5).copy(alpha = 0.08f * alpha),
                0.5f to Color.Transparent,
                1f to Color(0xFFAAD2FA).copy(alpha = 0.10f * alpha)
            ),
            size = Size(w, h)
        )
        val snowWhite = Color(0xFFF6FBFF)
        val icyRim = Color(0xFF5D89BA)
        for (i in 0 until primaryCount) {
            val rad = pSize[i] * scale
            val a = ((0.48f + 0.50f * pDepth[i]) * alpha * bright).coerceIn(0f, 0.98f)
            scope.drawCircle(
                color = icyRim.copy(alpha = (a * 0.52f).coerceIn(0f, 0.52f)),
                radius = rad * 1.38f,
                center = Offset(pX[i], pY[i])
            )
            if (i % 3 == 0) {
                // Crystalline 6-spoke star flake
                scope.withTransform({
                    translate(pX[i], pY[i])
                    rotate(pRot[i])
                }) {
                    for (arm in 0 until 3) {
                        val ang = arm * (PI / 3.0).toFloat()
                        val ax = cos(ang) * rad * 1.35f
                        val ay = sin(ang) * rad * 1.35f
                        drawLine(
                            color = icyRim.copy(alpha = (a * 0.55f).coerceIn(0f, 0.55f)),
                            start = Offset(-ax, -ay),
                            end = Offset(ax, ay),
                            strokeWidth = max(2.2f, rad * 0.42f),
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = snowWhite.copy(alpha = a),
                            start = Offset(-ax, -ay),
                            end = Offset(ax, ay),
                            strokeWidth = max(1.2f, rad * 0.25f),
                            cap = StrokeCap.Round
                        )
                    }
                }
            } else {
                scope.drawCircle(
                    color = snowWhite.copy(alpha = a),
                    radius = rad,
                    center = Offset(pX[i], pY[i])
                )
            }
        }
    }

    private fun drawSakura(scope: DrawScope, w: Float, h: Float, alpha: Float, scale: Float, bright: Float) {
        val pinks = arrayOf(
            Color(0xFFFF6CA8),
            Color(0xFFFF8EC0),
            Color(0xFFF45197),
            Color(0xFFFFA9D2)
        )
        val viewportScale = (min(w, h) / 260f).coerceIn(1.0f, 3.6f)
        val berryOutline = Color(0xFF9E1F54)
        for (i in 0 until primaryCount) {
            val sz = pSize[i] * scale * viewportScale
            val tumble = 0.38f + 0.62f * abs(cos(pPhase[i] * 1.4f))
            val a = ((0.68f + 0.30f * pDepth[i]) * alpha * bright).coerceIn(0f, 0.98f)
            val col = pinks[pKind[i] % pinks.size].copy(alpha = a)
            scope.withTransform({
                translate(pX[i], pY[i])
                rotate(pRot[i])
                scale(sz, sz * tumble)
            }) {
                drawPath(sakuraPath, color = col)
                drawPath(sakuraPath, color = berryOutline.copy(alpha = (a * 0.78f).coerceIn(0f, 0.85f)), style = Stroke(0.18f))
                drawLine(
                    color = Color(0xFFFFE4F0).copy(alpha = (a * 0.85f).coerceIn(0f, 0.90f)),
                    start = Offset(0f, -0.55f),
                    end = Offset(0f, 0.45f),
                    strokeWidth = 0.14f,
                    cap = StrokeCap.Round
                )
            }
        }
    }

    private fun drawAutumn(scope: DrawScope, alpha: Float, scale: Float) {
        val tones = arrayOf(
            Color(0xFFE8601C),
            Color(0xFFC9311A),
            Color(0xFFEB9B23),
            Color(0xFFAD471C)
        )
        for (i in 0 until primaryCount) {
            val sz = pSize[i] * scale
            val wobble = 0.55f + 0.45f * abs(sin(pPhase[i]))
            val a = ((0.58f + 0.38f * pDepth[i]) * alpha).coerceIn(0f, 0.95f)
            val col = tones[pKind[i] % tones.size].copy(alpha = a)
            scope.withTransform({
                translate(pX[i], pY[i])
                rotate(pRot[i])
                scale(sz, sz * wobble)
            }) {
                drawPath(autumnLeafPath, color = col)
                drawPath(autumnLeafPath, color = Color(0xFF4A1B0A).copy(alpha = (a * 0.65f).coerceIn(0f, 0.72f)), style = Stroke(0.12f))
                drawLine(
                    color = Color(0xFF4A1B0A).copy(alpha = (a * 0.70f).coerceIn(0f, 0.75f)),
                    start = Offset(0f, -0.55f),
                    end = Offset(0f, 0.92f),
                    strokeWidth = 0.12f
                )
            }
        }
    }

    private fun drawFireflies(scope: DrawScope, alpha: Float, scale: Float, bright: Float) {
        val coreColors = arrayOf(Color(0xFF9EE825), Color(0xFFFFB81C), Color(0xFF69DB7C))
        val haloRim = Color(0xFFB38600)
        for (i in 0 until primaryCount) {
            val pulse = 0.25f + 0.75f * ((sin(pPhase[i] * 1.4f) + 1f) * 0.5f)
            val a = (pulse * alpha * bright).coerceIn(0f, 0.98f)
            val rad = pSize[i] * scale
            val col = coreColors[pKind[i] % coreColors.size]
            val c = Offset(pX[i], pY[i])
            scope.drawCircle(color = haloRim.copy(alpha = (a * 0.28f).coerceIn(0f, 0.35f)), radius = rad * 4.0f, center = c)
            scope.drawCircle(color = col.copy(alpha = (a * 0.62f).coerceIn(0f, 0.72f)), radius = rad * 2.0f, center = c)
            scope.drawCircle(color = Color(0xFFFFFF99).copy(alpha = a), radius = rad * 0.85f, center = c)
        }
    }

    private fun drawUnderwater(scope: DrawScope, w: Float, h: Float, alpha: Float, scale: Float) {
        scope.drawRect(
            brush = Brush.verticalGradient(
                0f to Color(0xFF17A5B5).copy(alpha = 0.20f * alpha),
                0.5f to Color(0xFF0E6C8F).copy(alpha = 0.12f * alpha),
                1f to Color(0xFF0A4A6E).copy(alpha = 0.22f * alpha)
            ),
            size = Size(w, h)
        )
        // Diagonal caustic light rays from water surface
        for (r in 0 until 5) {
            val baseX = w * (0.12f + r * 0.20f) + sin(simTime * 0.6f + r) * w * 0.04f
            val rayW = w * (0.06f + 0.02f * (r % 2))
            workPath.reset()
            workPath.moveTo(baseX, 0f)
            workPath.lineTo(baseX + rayW, 0f)
            workPath.lineTo(baseX + rayW * 1.9f + w * 0.12f, h * 0.72f)
            workPath.lineTo(baseX + w * 0.08f, h * 0.72f)
            workPath.close()
            val rayAlpha = (0.065f + 0.03f * sin(simTime * 0.9f + r)) * alpha
            scope.drawPath(
                path = workPath,
                brush = Brush.verticalGradient(
                    0f to Color(0xFF56DDE8).copy(alpha = rayAlpha),
                    1f to Color.Transparent
                )
            )
        }
        // Refractive rising bubbles
        for (i in 0 until primaryCount) {
            val rad = pSize[i] * scale
            val a = ((0.44f + 0.48f * pDepth[i]) * alpha).coerceIn(0f, 0.94f)
            val cx = pX[i] + sin(pPhase[i] * 1.4f) * 3.5f
            val cy = pY[i]
            scope.drawCircle(
                color = Color(0xFF28B5C9).copy(alpha = a * 0.24f),
                radius = rad,
                center = Offset(cx, cy)
            )
            scope.drawCircle(
                color = Color(0xFF0C5B7A).copy(alpha = (a * 0.62f).coerceIn(0f, 0.65f)),
                radius = rad,
                center = Offset(cx, cy),
                style = Stroke(width = max(1.8f, rad * 0.26f))
            )
            scope.drawCircle(
                color = Color(0xFF9DF8FF).copy(alpha = a * 0.90f),
                radius = rad,
                center = Offset(cx, cy),
                style = Stroke(width = max(1.0f, rad * 0.14f))
            )
            scope.drawCircle(
                color = Color.White.copy(alpha = a * 0.92f),
                radius = max(1.2f, rad * 0.24f),
                center = Offset(cx - rad * 0.34f, cy - rad * 0.34f)
            )
        }
    }

    private fun drawAurora(scope: DrawScope, w: Float, h: Float, alpha: Float, bright: Float) {
        // Upper twilight sky veil
        scope.drawRect(
            brush = Brush.verticalGradient(
                0f to Color(0xFF0A1432).copy(alpha = 0.25f * alpha),
                0.55f to Color.Transparent
            ),
            size = Size(w, h)
        )
        // Background stars with darker contrast halo
        for (i in 0 until primaryCount) {
            val tw = 0.40f + 0.60f * ((sin(pPhase[i] * 1.6f) + 1f) * 0.5f)
            val a = (tw * 0.80f * alpha).coerceIn(0f, 0.90f)
            scope.drawCircle(
                color = Color(0xFF1F3864).copy(alpha = a * 0.55f),
                radius = pSize[i] * 1.5f,
                center = Offset(pX[i], pY[i])
            )
            scope.drawCircle(
                color = Color(0xFFEAF6FF).copy(alpha = a),
                radius = pSize[i],
                center = Offset(pX[i], pY[i])
            )
        }
        // Flowing multi-ribbon northern lights
        val ribbonColors = arrayOf(
            Color(0xFF1EDB7E),
            Color(0xFF1EB8D4),
            Color(0xFF9A4CEB)
        )
        for (band in 0 until 3) {
            val yBase = h * (0.14f + band * 0.085f)
            val waveAmp = h * (0.045f + band * 0.012f)
            workPath.reset()
            val segs = 12
            workPath.moveTo(0f, yBase + sin(simTime * 0.6f + band) * waveAmp)
            for (k in 1..segs) {
                val frac = k.toFloat() / segs
                val px = frac * w
                val py = yBase + sin(frac * 5.2f + simTime * (0.55f + band * 0.15f) + band) * waveAmp
                workPath.lineTo(px, py)
            }
            for (k in segs downTo 0) {
                val frac = k.toFloat() / segs
                val px = frac * w
                val py = yBase + h * 0.17f + cos(frac * 4.4f + simTime * 0.45f + band) * (waveAmp * 0.6f)
                workPath.lineTo(px, py)
            }
            workPath.close()
            scope.drawPath(
                path = workPath,
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.35f to ribbonColors[band].copy(alpha = (0.34f * alpha * bright).coerceIn(0f, 0.48f)),
                    0.75f to ribbonColors[(band + 1) % 3].copy(alpha = (0.24f * alpha * bright).coerceIn(0f, 0.36f)),
                    1f to Color.Transparent
                )
            )
        }
    }

    private fun drawMeteorShower(scope: DrawScope, alpha: Float, scale: Float, bright: Float) {
        val rim = Color(0xFF394D8F)
        for (i in 0 until primaryCount) {
            if (i % 5 == 0) {
                val len = pSize[i] * scale
                val speed = max(1f, hypot2(pVx[i], pVy[i]))
                val dx = (pVx[i] / speed) * len
                val dy = (pVy[i] / speed) * len
                val head = Offset(pX[i], pY[i])
                val tail = Offset(pX[i] - dx, pY[i] - dy)
                val a = (0.92f * alpha * bright).coerceIn(0f, 0.98f)
                scope.drawLine(
                    brush = Brush.linearGradient(
                        0f to rim.copy(alpha = a * 0.55f),
                        0.6f to rim.copy(alpha = a * 0.25f),
                        1f to Color.Transparent,
                        start = head,
                        end = tail
                    ),
                    start = head,
                    end = tail,
                    strokeWidth = 5.0f * scale,
                    cap = StrokeCap.Round
                )
                scope.drawLine(
                    brush = Brush.linearGradient(
                        0f to Color(0xFFFFFFFF).copy(alpha = a),
                        0.35f to Color(0xFF5CE1FF).copy(alpha = a * 0.80f),
                        1f to Color(0xFF4A6BFF).copy(alpha = 0f),
                        start = head,
                        end = tail
                    ),
                    start = head,
                    end = tail,
                    strokeWidth = 3.2f * scale,
                    cap = StrokeCap.Round
                )
                scope.drawCircle(
                    color = rim.copy(alpha = a * 0.5f),
                    radius = 3.8f * scale,
                    center = head
                )
                scope.drawCircle(
                    color = Color.White.copy(alpha = a),
                    radius = 2.6f * scale,
                    center = head
                )
            } else {
                val tw = 0.30f + 0.70f * ((sin(pPhase[i] * 1.9f) + 1f) * 0.5f)
                val sa = (tw * 0.80f * alpha).coerceIn(0f, 0.90f)
                scope.drawCircle(
                    color = rim.copy(alpha = sa * 0.55f),
                    radius = pSize[i] * scale * 1.45f,
                    center = Offset(pX[i], pY[i])
                )
                scope.drawCircle(
                    color = Color(0xFFEFF6FF).copy(alpha = sa),
                    radius = pSize[i] * scale,
                    center = Offset(pX[i], pY[i])
                )
            }
        }
    }

    private fun drawWind(scope: DrawScope, w: Float, h: Float, alpha: Float, scale: Float) {
        val slateRim = Color(0xFF527D99)
        for (i in 0 until primaryCount) {
            val a = ((0.38f + 0.45f * pDepth[i]) * alpha).coerceIn(0f, 0.85f)
            if (i % 2 == 0) {
                // Translucent curved wind ribbon with cool slate rim for bright-screen contrast
                val len = (65f + pSize[i] * 2.2f) * scale
                val cy = pY[i] + sin(pPhase[i] * 1.3f) * 14f
                workPath.reset()
                workPath.moveTo(pX[i] - len, cy)
                workPath.cubicTo(
                    pX[i] - len * 0.55f, cy - 16f,
                    pX[i] - len * 0.20f, cy + 16f,
                    pX[i], cy - 4f
                )
                scope.drawPath(
                    path = workPath,
                    color = slateRim.copy(alpha = (a * 0.65f).coerceIn(0f, 0.65f)),
                    style = Stroke(width = (2.6f + pDepth[i] * 1.2f) * scale, cap = StrokeCap.Round)
                )
                scope.drawPath(
                    path = workPath,
                    color = Color(0xFFE6F4FA).copy(alpha = a),
                    style = Stroke(width = (1.4f + pDepth[i]) * scale, cap = StrokeCap.Round)
                )
            } else {
                // Carried breeze mote / petal speck
                val rad = (2.2f + pDepth[i] * 1.8f) * scale
                scope.drawCircle(
                    color = slateRim.copy(alpha = a * 0.60f),
                    radius = rad * 1.45f,
                    center = Offset(pX[i], pY[i])
                )
                scope.drawCircle(
                    color = Color(0xFFBDF2E4).copy(alpha = a * 0.95f),
                    radius = rad,
                    center = Offset(pX[i], pY[i])
                )
            }
        }
    }

    private fun drawMagicalDust(scope: DrawScope, alpha: Float, scale: Float, bright: Float) {
        val magicColors = arrayOf(
            Color(0xFFFFD13B),
            Color(0xFFE46BFF),
            Color(0xFF42D9FF),
            Color(0xFFFF6EA9)
        )
        val rim = Color(0xFF6B4FA8)
        for (i in 0 until primaryCount) {
            val tw = 0.40f + 0.60f * ((sin(pPhase[i] * 1.8f) + 1f) * 0.5f)
            val a = (tw * alpha * bright).coerceIn(0f, 0.98f)
            val sz = pSize[i] * scale
            val col = magicColors[pKind[i] % magicColors.size]
            if (i % 3 == 0) {
                scope.drawCircle(color = rim.copy(alpha = a * 0.22f), radius = sz * 2.1f, center = Offset(pX[i], pY[i]))
            }
            scope.withTransform({
                translate(pX[i], pY[i])
                rotate(pRot[i])
                scale(sz, sz)
            }) {
                drawPath(sparklePath, color = rim.copy(alpha = (a * 0.62f).coerceIn(0f, 0.68f)), style = Stroke(0.16f))
                drawPath(sparklePath, color = col.copy(alpha = a))
            }
        }
    }

    private fun drawCosmicSpace(scope: DrawScope, w: Float, h: Float, alpha: Float, scale: Float) {
        // Soft nebula veil gradients
        scope.drawRect(
            brush = Brush.radialGradient(
                0f to Color(0xFF6B3FD9).copy(alpha = 0.22f * alpha),
                0.55f to Color(0xFF281959).copy(alpha = 0.14f * alpha),
                1f to Color.Transparent,
                center = Offset(w * 0.30f, h * 0.28f),
                radius = max(w, h) * 0.62f
            ),
            size = Size(w, h)
        )
        scope.drawRect(
            brush = Brush.radialGradient(
                0f to Color(0xFFD94FA8).copy(alpha = 0.16f * alpha),
                0.6f to Color.Transparent,
                center = Offset(w * 0.74f, h * 0.64f),
                radius = max(w, h) * 0.48f
            ),
            size = Size(w, h)
        )
        val starTints = arrayOf(Color(0xFFFFFFFF), Color(0xFF9AD8FF), Color(0xFFFFB2E6))
        val rim = Color(0xFF33266B)
        for (i in 0 until primaryCount) {
            val tw = 0.35f + 0.65f * ((sin(pPhase[i] * 1.5f) + 1f) * 0.5f)
            val rad = pSize[i] * scale * (0.75f + 0.5f * tw)
            val a = (tw * 0.92f * alpha).coerceIn(0f, 0.96f)
            val col = starTints[pKind[i] % starTints.size].copy(alpha = a)
            if (i % 9 == 0) {
                scope.withTransform({
                    translate(pX[i], pY[i])
                    scale(rad * 2.4f, rad * 2.4f)
                }) {
                    drawPath(sparklePath, color = rim.copy(alpha = a * 0.55f), style = Stroke(0.18f))
                    drawPath(sparklePath, color = col)
                }
            } else {
                scope.drawCircle(color = rim.copy(alpha = a * 0.48f), radius = rad * 1.45f, center = Offset(pX[i], pY[i]))
                scope.drawCircle(color = col, radius = rad, center = Offset(pX[i], pY[i]))
            }
        }
    }

    private fun drawPixelGlitch(
        scope: DrawScope,
        w: Float,
        h: Float,
        alpha: Float,
        scale: Float,
        reducedFlashing: Boolean
    ) {
        val safeCap = if (reducedFlashing) 0.55f else 0.85f
        val effectiveAlpha = (alpha * safeCap).coerceIn(0f, 0.88f)
        // Subtle calm scanlines across screen
        val stepPx = 18f
        var yLine = 0f
        while (yLine < h) {
            scope.drawLine(
                color = Color(0xFF0EC4AE).copy(alpha = 0.06f * effectiveAlpha),
                start = Offset(0f, yLine),
                end = Offset(w, yLine),
                strokeWidth = 1f
            )
            yLine += stepPx
        }
        // Chromatic RGB split horizontal bars + digital bit squares (stepped slowly, never strobing)
        val rgbPalette = arrayOf(Color(0xFF00C8E0), Color(0xFFF52988), Color(0xFF6AD930))
        val borderColor = Color(0xFF1B1F3B)
        for (i in 0 until primaryCount) {
            val col = rgbPalette[pKind[i] % rgbPalette.size]
            val bw = pSize[i] * scale
            val bh = (4f + (pKind[i] % 3) * 3f) * scale
            if (i % 3 == 0) {
                val sz = Size(bw * 1.4f, bh * 0.7f)
                scope.drawRect(
                    color = col.copy(alpha = (effectiveAlpha * 0.72f).coerceIn(0f, 0.82f)),
                    topLeft = Offset(pX[i], pY[i]),
                    size = sz
                )
                scope.drawRect(
                    color = borderColor.copy(alpha = effectiveAlpha * 0.42f),
                    topLeft = Offset(pX[i], pY[i]),
                    size = sz,
                    style = Stroke(width = 1.2f)
                )
            } else {
                val sq = (5f + pDepth[i] * 6f) * scale
                val sz = Size(sq, sq)
                scope.drawRect(
                    color = col.copy(alpha = (effectiveAlpha * 0.88f).coerceIn(0f, 0.92f)),
                    topLeft = Offset(pX[i], pY[i]),
                    size = sz
                )
                scope.drawRect(
                    color = borderColor.copy(alpha = effectiveAlpha * 0.45f),
                    topLeft = Offset(pX[i], pY[i]),
                    size = sz,
                    style = Stroke(width = 1.1f)
                )
            }
        }
    }

    private fun drawFeathers(scope: DrawScope, w: Float, h: Float, alpha: Float, scale: Float) {
        val tints = arrayOf(
            Color(0xFFFFE5B4),
            Color(0xFFFFD1E3),
            Color(0xFFC4DBFF),
            Color(0xFFF3E8FF)
        )
        val outline = Color(0xFF3E355C)
        val viewportScale = (min(w, h) / 260f).coerceIn(1.0f, 3.6f)
        for (i in 0 until primaryCount) {
            val sz = pSize[i] * scale * viewportScale
            val a = ((0.70f + 0.28f * pDepth[i]) * alpha).coerceIn(0f, 0.98f)
            val col = tints[pKind[i] % tints.size].copy(alpha = a)
            scope.withTransform({
                translate(pX[i], pY[i])
                rotate(pRot[i])
                scale(sz, sz * 1.42f)
            }) {
                drawPath(featherPath, color = col)
                drawPath(featherPath, color = outline.copy(alpha = (a * 0.78f).coerceIn(0f, 0.85f)), style = Stroke(0.14f))
                drawLine(
                    color = outline.copy(alpha = (a * 0.82f).coerceIn(0f, 0.88f)),
                    start = Offset(0f, -0.92f),
                    end = Offset(0f, 1.05f),
                    strokeWidth = 0.11f,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = outline.copy(alpha = (a * 0.45f).coerceIn(0f, 0.55f)),
                    start = Offset(0f, -0.25f),
                    end = Offset(0.32f, -0.45f),
                    strokeWidth = 0.08f
                )
                drawLine(
                    color = outline.copy(alpha = (a * 0.45f).coerceIn(0f, 0.55f)),
                    start = Offset(0f, 0.05f),
                    end = Offset(-0.34f, -0.15f),
                    strokeWidth = 0.08f
                )
            }
        }
    }

    private fun drawRainbowMist(scope: DrawScope, w: Float, h: Float, alpha: Float, scale: Float) {
        val driftX = sin(simTime * 0.25f) * w * 0.08f
        scope.drawRect(
            brush = Brush.linearGradient(
                0f to Color(0xFFFF88AC).copy(alpha = 0.20f * alpha),
                0.22f to Color(0xFFFFC16B).copy(alpha = 0.20f * alpha),
                0.44f to Color(0xFF6FE399).copy(alpha = 0.18f * alpha),
                0.68f to Color(0xFF5CD1FF).copy(alpha = 0.20f * alpha),
                1f to Color(0xFFB388FF).copy(alpha = 0.20f * alpha),
                start = Offset(driftX, 0f),
                end = Offset(w + driftX, h)
            ),
            size = Size(w, h)
        )
        val prismColors = arrayOf(
            Color(0xFFFF7EB0),
            Color(0xFFFFC44D),
            Color(0xFF4CE09B),
            Color(0xFF40CCFF),
            Color(0xFFAE80FF)
        )
        val rim = Color(0xFF6B4FA8)
        for (i in 0 until primaryCount) {
            val tw = 0.42f + 0.58f * ((sin(pPhase[i] * 1.5f) + 1f) * 0.5f)
            val a = (tw * 0.88f * alpha).coerceIn(0f, 0.94f)
            val col = prismColors[pKind[i] % prismColors.size].copy(alpha = a)
            val sz = pSize[i] * scale
            scope.drawCircle(color = col.copy(alpha = a * 0.24f), radius = sz * 2.2f, center = Offset(pX[i], pY[i]))
            scope.withTransform({
                translate(pX[i], pY[i])
                rotate(pRot[i])
                scale(sz, sz)
            }) {
                drawPath(sparklePath, color = rim.copy(alpha = a * 0.55f), style = Stroke(0.16f))
                drawPath(sparklePath, color = col)
            }
        }
    }

    private fun drawEmbers(scope: DrawScope, w: Float, h: Float, alpha: Float, scale: Float, bright: Float) {
        scope.drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                0.70f to Color.Transparent,
                1f to Color(0xFFE64A19).copy(alpha = 0.20f * alpha)
            ),
            size = Size(w, h)
        )
        val emberColors = arrayOf(Color(0xFFFF8800), Color(0xFFFF3D3D), Color(0xFFFFC400))
        val haloRim = Color(0xFFB7280E)
        for (i in 0 until primaryCount) {
            val pulse = 0.50f + 0.50f * ((sin(pPhase[i] * 2.0f) + 1f) * 0.5f)
            val rad = pSize[i] * scale
            val col = emberColors[pKind[i] % emberColors.size]
            val a = (pulse * alpha * bright).coerceIn(0f, 0.98f)
            val c = Offset(pX[i], pY[i])
            scope.drawCircle(color = haloRim.copy(alpha = a * 0.48f), radius = rad * 2.3f, center = c)
            scope.drawCircle(color = col.copy(alpha = a), radius = rad, center = c)
        }
    }

    private fun drawSecondaryEffect(
        scope: DrawScope,
        sec: AtmosphereEffectType,
        w: Float,
        h: Float,
        alpha: Float,
        config: AtmosphereConfig
    ) {
        when (sec) {
            AtmosphereEffectType.WIND -> {
                for (i in 0 until secondaryCount) {
                    val len = 75f * sSize[i]
                    val cy = sY[i] + sin(sPhase[i]) * 12f
                    workPath.reset()
                    workPath.moveTo(sX[i] - len, cy)
                    workPath.cubicTo(sX[i] - len * 0.5f, cy - 10f, sX[i] - len * 0.2f, cy + 10f, sX[i], cy)
                    scope.drawPath(
                        path = workPath,
                        color = Color(0xFF527D99).copy(alpha = 0.30f * alpha),
                        style = Stroke(width = 2.6f, cap = StrokeCap.Round)
                    )
                    scope.drawPath(
                        path = workPath,
                        color = Color(0xFFE3F5FF).copy(alpha = 0.45f * alpha),
                        style = Stroke(width = 1.6f, cap = StrokeCap.Round)
                    )
                }
            }
            AtmosphereEffectType.METEOR_SHOWER -> {
                for (i in 0 until min(secondaryCount, 8)) {
                    val head = Offset(sX[i], sY[i])
                    val tail = Offset(sX[i] - 48f * sSize[i], sY[i] - 28f * sSize[i])
                    scope.drawLine(
                        brush = Brush.linearGradient(
                            0f to Color(0xFF394D8F).copy(alpha = 0.5f * alpha),
                            1f to Color.Transparent,
                            start = head,
                            end = tail
                        ),
                        start = head,
                        end = tail,
                        strokeWidth = 3.8f,
                        cap = StrokeCap.Round
                    )
                    scope.drawLine(
                        brush = Brush.linearGradient(
                            0f to Color.White.copy(alpha = 0.85f * alpha),
                            1f to Color.Transparent,
                            start = head,
                            end = tail
                        ),
                        start = head,
                        end = tail,
                        strokeWidth = 2.4f,
                        cap = StrokeCap.Round
                    )
                }
            }
            else -> Unit
        }
    }

    private fun hypot2(x: Float, y: Float): Float = kotlin.math.sqrt(x * x + y * y)
}
