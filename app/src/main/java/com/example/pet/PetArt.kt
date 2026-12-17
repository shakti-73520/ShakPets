/*
 * Original source from AntiGem (https://github.com/antigem/antigem)
 * Copyright (C) AntiGem Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * Adapted for standalone AntiGem Pet Companion (package relocated).
 * See LICENSE in the project root for full license text.
 */
package com.example.pet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/*
 * How a pet looks and what its signature move does. Every shape is built once per pet, look and size; drawing a frame
 * allocates nothing (dynamic shapes reuse one Path). All pets share the face (eyes, mouth, blush for every mood),
 * the particle look (hearts, sparkles, z) and the frame, so each pet file only draws its body and its own effects.
 */

/** Where the face sits and how it looks, in body radii (r = 1) around the body center. */
internal class FaceSpec(
    val eyeY: Float = -0.12f,
    val eyeDX: Float = 0.36f,
    val eyeW: Float = 0.23f, // half width
    val eyeH: Float = 0.27f, // half height
    val mouthY: Float = 0.3f,
    val mouthScale: Float = 1f,
    val cheekY: Float = 0.11f,
    val cheekDX: Float = 0.6f,
    val plainEyes: Boolean = false, // dark eyes without whites (bear, ghost, axolotl...)
    val animalMouth: Boolean = false, // a little "ω" when calm (fox, bear, cat)
    val headTop: Float = -1.0f, // for the dizzy stars and the sleeping "z"
    val pupil: Color = Color(0xFF1B1840),
    val cheek: Color = Color(0xFFFF8FB8),
    val tongue: Color = Color(0xFFFF7A9A),
    val ink: Color = Color(0xFF2E2A6B)
)

internal abstract class PetArt(val d: Float) {
    val r = 24f * d

    abstract val face: FaceSpec
    open val heartColor = Color(0xFFFF5C8A)
    open val sparkleColor = Color(0xFFFFE27A)
    open val zColor = Color(0xFFA9B4FF)
    open val starColor = Color(0xFFFFD45E)
    /** Floating pets (ghost) bob more and cast a fainter shadow. */
    open val bobScale = 1f
    open val shadowAlpha = 1f
    /** How much of the shared body motion a pet takes (picture pets: from their pack; 1 = as the code-drawn pets). */
    open val breatheScale = 1f
    open val squashScale = 1f
    open val tiltScale = 1f
    open val spinScale = 1f
    /** The waiting badge's place, in body radii around the body center. */
    open val badgeX = 0.8f
    open val badgeY = -0.95f

    // ---- picture pets (pack/SpritePetArt); the code-drawn pets keep these defaults ----

    /** false: no bob, breathing or blinking of its own, so the loop may park between picture changes. */
    open val proceduralIdle = true
    /** The pet draws its own sleeping look (no floating "z" from the simulation). */
    open val ownSleepFx = false
    open fun attach(s: PetSim) {}
    open fun detach(s: PetSim) {}
    /** After every simulation step. */
    open fun afterStep(s: PetSim) {}
    /** ms until the picture changes by itself (Long.MAX_VALUE: it doesn't). */
    open fun msUntilChange(s: PetSim): Long = Long.MAX_VALUE
    /** Needs every screen frame right now (a crossfade). */
    open fun needsFrames(): Boolean = false
    /** A trick that moves nothing for this pet (its picture shows it): the loop may rest through it. */
    open fun quietTrick(t: Trick): Boolean = false
    /** A gesture or event ([CUE_TAP]…): the code-drawn pets show these through moods, picture pets play a reaction. */
    open fun onCue(s: PetSim, cue: Int) {}
    /** pet_play / Try it: a state, reaction or animation by name; true when this pet has it. */
    open fun onRemote(s: PetSim, what: String, ms: Long): Boolean = false
    /** The window over other apps, px around the body center: left, top, right, bottom. */
    open fun windowFrame(s: PetSim, out: FloatArray) {
        val scale = kotlin.math.max(1f, s.renderScale) *
            if (s.superAuraIntensity > 0.08f || s.bubbleTrapped) 1.18f else 1f
        val rotated = kotlin.math.abs(s.climbRot.v) > 20f || kotlin.math.abs(s.spin) > 10f
        val horiz = if (rotated) 2.35f else 1.80f
        val top = if (rotated) -2.45f else -2.85f
        val bot = if (rotated) 2.35f else 1.65f
        out[0] = -horiz * r * scale
        out[1] = top * r * scale
        out[2] = horiz * r * scale
        out[3] = bot * r * scale
    }
    /** Where a touch counts (px around the body center, as [windowFrame]); keeps taps behind tails/padding passing through. */
    open fun hitFrame(s: PetSim, out: FloatArray): Boolean {
        val scale = kotlin.math.max(0.5f, s.renderScale)
        out[0] = -1.08f * r * scale
        out[1] = -1.35f * r * scale
        out[2] = 1.08f * r * scale
        out[3] = 1.08f * r * scale
        return true
    }

    val outlineStroke = Stroke(width = 2.2f * d, join = StrokeJoin.Round)
    val thinStroke = Stroke(width = 1.3f * d, cap = StrokeCap.Round)
    val featureStroke = Stroke(width = 2.2f * d, cap = StrokeCap.Round)
    val mouthStroke = Stroke(width = 1.8f * d, cap = StrokeCap.Round)

    // Unit-size shapes (about -1..1), drawn with a scale transform; their strokes are in unit space.
    val unitOutline = Stroke(width = 0.16f, join = StrokeJoin.Round)
    val unitThin = Stroke(width = 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val zStroke = Stroke(width = 0.32f, cap = StrokeCap.Round, join = StrokeJoin.Round)

    val heart = Path().apply {
        moveTo(0f, 0.9f)
        cubicTo(-0.5f, 0.5f, -1f, 0.15f, -1f, -0.3f)
        cubicTo(-1f, -0.75f, -0.45f, -1f, 0f, -0.55f)
        cubicTo(0.45f, -1f, 1f, -0.75f, 1f, -0.3f)
        cubicTo(1f, 0.15f, 0.5f, 0.5f, 0f, 0.9f)
        close()
    }
    val sparkle = Path().apply {
        moveTo(0f, -1f)
        quadraticTo(0.12f, -0.12f, 1f, 0f)
        quadraticTo(0.12f, 0.12f, 0f, 1f)
        quadraticTo(-0.12f, 0.12f, -1f, 0f)
        quadraticTo(-0.12f, -0.12f, 0f, -1f)
        close()
    }
    val star = Path().apply {
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) 1f else 0.45f
            val ang = -PI_F / 2f + i * PI_F / 5f
            if (i == 0) moveTo(cos(ang) * rad, sin(ang) * rad) else lineTo(cos(ang) * rad, sin(ang) * rad)
        }
        close()
    }
    val zPath = Path().apply {
        moveTo(-0.55f, -0.55f)
        lineTo(0.55f, -0.55f)
        lineTo(-0.55f, 0.55f)
        lineTo(0.55f, 0.55f)
    }
    /** A flame pointing up: a main tip with a smaller tongue on the left, round base around y = 0.6. */
    val flame = Path().apply {
        moveTo(0.08f, -1f)
        cubicTo(0.3f, -0.62f, 0.72f, -0.42f, 0.62f, 0.18f)
        cubicTo(0.54f, 0.72f, -0.54f, 0.74f, -0.62f, 0.22f)
        cubicTo(-0.68f, -0.16f, -0.46f, -0.3f, -0.4f, -0.62f)
        cubicTo(-0.24f, -0.42f, -0.08f, -0.44f, 0.08f, -1f)
        close()
    }

    // ---- behaviour hooks (the signature move and the pet's own effects) ----

    open val specialDur = 1.6f
    /** Where [PetSim.pose] springs to (-1..1); what it means is up to the pet. */
    open fun poseTarget(s: PetSim, mood: Mood): Float = 0f
    open fun specialMood(s: PetSim): Mood = Mood.HAPPY
    open fun specialStart(s: PetSim) {}
    open fun specialTick(s: PetSim, prev: Float, t: Float) {}
    /** Called every ~0.75 s (every 4 s once still) while the agent works: one ambient effect. */
    open fun workTick(s: PetSim) {
        s.fx(FX_GLINT, s.x, s.y - s.r * 1.7f, (Random.nextFloat() - 0.5f) * 40f, -40f, 1.1f, 3.5f, drag = 2f, spin = 200f, slow = true)
    }
    open fun celebrate(s: PetSim) {}
    /** The treat was swallowed. */
    open fun crumbs(s: PetSim) {}
    open fun angryTick(s: PetSim) {}

    // ---- drawing ----

    /** The whole pet, in body space: origin at the body center, tilt / squash already applied. */
    abstract fun DrawScope.drawCharacter(s: PetSim, mood: Mood)

    /** The treat, in unit space (about -1..1). */
    abstract fun DrawScope.drawTreat()

    /** One effect particle of [variant], in unit space; FX_GLINT is a sparkle unless a pet draws its own. */
    open fun DrawScope.drawFx(variant: Int, alpha: Float) {
        drawPath(sparkle, sparkleColor.copy(alpha = alpha))
    }

    companion object {
        const val FX_GLINT = 0

        const val CUE_PRESS = 1
        const val CUE_TAP = 2
        const val CUE_TICKLE = 3
        const val CUE_ANNOYED = 4
        const val CUE_DOUBLE = 5
        const val CUE_DONE = 6
        const val CUE_FAILED = 7
        const val CUE_WAKE = 8
        const val CUE_DIZZY = 9
        const val CUE_NEEDS_YOU = 10
    }
}

internal fun crossed(prev: Float, now: Float, at: Float) = prev < at && now >= at

/** Smooth 0..1 between [a] and [b]. */
internal fun smooth(a: Float, b: Float, v: Float): Float {
    val p = ((v - a) / (b - a)).coerceIn(0f, 1f)
    return p * p * (3f - 2f * p)
}

/** Arm angle for [side] (0 left, 1 right): > 0 down, < 0 up; waves, dances, flails while held. */
internal fun armAngle(s: PetSim, mood: Mood, side: Int): Float {
    val t = s.animT
    var ang = 28f + sin(t * 2.1f + side) * 4f
    when {
        s.held -> ang = -55f + sin(t * 16f + side * PI_F) * 14f
        s.musicDancing -> {
            val baseOff = if (side == 0) s.musicArmOffsetL else s.musicArmOffsetR
            val waveAmt = if (s.musicPaused) 0f else s.musicArmWaveAmp
            ang = -25f + baseOff + sin(t * (6.5f + s.musicBpmHz * 3.0f) + side * PI_F) * waveAmt
        }
        s.trick == Trick.DANCE -> ang = -60f + sin(t * 9f + side * PI_F) * 45f
        mood == Mood.ANGRY -> ang = 60f
        mood == Mood.HAPPY || mood == Mood.LOVE -> ang = -20f + sin(t * 10f + side * PI_F) * 10f
    }
    if (side == 1 && s.wave > 0f) ang += ((-125f + sin(t * 15f) * 22f) - ang) * s.wave
    return ang
}

/** Two oval arms anchored at (±[ax], [ay]) (in r), [len] × [thick] (in r). */
internal fun DrawScope.drawArms(
    s: PetSim, a: PetArt, mood: Mood, fill: Color, outline: Color,
    ax: Float = 0.88f, ay: Float = 0.12f, len: Float = 0.46f, thick: Float = 0.26f, extra: Float = 0f
) {
    val r = a.r
    for (side in 0..1) {
        val sgn = if (side == 0) -1f else 1f
        val ang = armAngle(s, mood, side) + extra
        withTransform({
            translate(sgn * ax * r, ay * r)
            scale(sgn, 1f, Offset.Zero)
            rotate(ang, Offset.Zero)
        }) {
            drawOval(fill, topLeft = Offset(-0.06f * r, -thick / 2f * r), size = Size(len * r, thick * r))
            drawOval(outline, topLeft = Offset(-0.06f * r, -thick / 2f * r), size = Size(len * r, thick * r), style = a.thinStroke)
        }
    }
}

/** Two feet at (±[dx], [y]) (in r): paddle while wandering, dangle and swing while held. */
internal fun DrawScope.drawFeet(
    s: PetSim, a: PetArt, fill: Color, outline: Color,
    dx: Float = 0.42f, y: Float = 0.84f, w: Float = 0.42f, h: Float = 0.3f
) {
    val r = a.r
    val t = s.animT
    for (side in 0..1) {
        val sgn = if (side == 0) -1f else 1f
        val musicStep = if (s.musicDancing && !s.musicPaused && !s.held) {
            max(0f, sin(t * s.musicFootLiftFreq + side * PI_F)) * s.musicFootLiftAmp * r
        } else 0f
        val lift = (if (s.trick == Trick.WANDER || s.isClimbing) max(0f, sin(t * (if (s.isClimbing) 13f else 11f) + side * PI_F)) * 0.14f * r else 0f) + musicStep
        val dangle = if (s.held) 0.12f * r else 0f
        val swing = s.legs.v + if (s.held) sin(t * 9f + side * PI_F) * 6f else 0f
        withTransform({
            translate(sgn * dx * r, y * r + dangle - lift)
            rotate(swing, Offset(0f, -0.35f * r))
        }) {
            drawOval(fill, topLeft = Offset(-w / 2f * r, -0.12f * r), size = Size(w * r, h * r))
            drawOval(outline, topLeft = Offset(-w / 2f * r, -0.12f * r), size = Size(w * r, h * r), style = a.thinStroke)
        }
    }
}

/** A unit-space shape at ([x], [y]) (px, body space), [size] px, rotated [rot] degrees. */
internal inline fun DrawScope.unit(x: Float, y: Float, size: Float, rot: Float = 0f, block: DrawScope.() -> Unit) {
    withTransform({
        translate(x, y)
        if (rot != 0f) rotate(rot, Offset.Zero)
        scale(size, size, Offset.Zero)
    }) { block() }
}

/**
 * The whole frame: ground shadow, the pet with its bob / squash / tilt, the falling treat, then the particles
 * ([particles] false: not them; over other apps they go in a window of their own, see PetFloating).
 */
internal fun DrawScope.drawPet(s: PetSim, a: PetArt, particles: Boolean = true) {
    val d = a.d
    val r = a.r
    val t = s.animT
    val mood = s.mood()
    val sleeping = mood == Mood.SLEEP
    val bobSpeed = when (mood) {
        Mood.SLEEP -> 1.3f
        Mood.THINKING -> 3.2f
        else -> 2.1f
    }
    val bob = if (s.held || a.bobScale == 0f) 0f else sin(t * bobSpeed) * (if (sleeping) 1.5f else 3f) * d * a.bobScale
    val breathe = if (a.breatheScale == 0f) 0f else sin(t * bobSpeed + 1.1f) * (if (sleeping) 0.035f else 0.018f) * a.breatheScale
    val squatY = if ((s.trick == Trick.BATHROOM_PEE || s.trick == Trick.BATHROOM_POOP) && s.bathroomPhase == 4) {
        r * 0.22f
    } else 0f
    val shiverX = if (s.shiverAmt > 0.01f) sin(t * 58f) * 2.2f * d * s.shiverAmt else 0f
    val motionShiftX = s.motionLeanX.v * r * 0.34f
    val motionShiftY = s.motionLeanY.v * r * 0.24f
    val cx = size.width / 2f + shiverX + motionShiftX
    val cy = size.height / 2f + bob + s.hop + squatY + motionShiftY

    // Soft shadow on the "ground" line: shrinks while it hops, faint while held, hidden while climbing or edge-jumping.
    if (a.shadowAlpha > 0f && !s.isClimbing && !s.isEdgeJumping) {
        val lift = (-(bob + s.hop) / (40f * d)).coerceIn(0f, 1f)
        val shadowW = r * 1.5f * (1f - 0.35f * lift)
        drawOval(
            color = Color.Black.copy(alpha = 0.16f * a.shadowAlpha * (1f - 0.5f * lift) * (if (s.held) 0.4f else 1f)),
            topLeft = Offset(cx - shadowW / 2f, size.height / 2f + r * 1.18f),
            size = Size(shadowW, r * 0.32f)
        )
    }

    val sq = (s.squash.v * a.squashScale).coerceIn(-0.35f, 0.35f)
    val sx = (1f + sq) * (1f - breathe * 0.5f) * s.renderScale
    val sy = (1f - sq) * (1f + breathe) * s.renderScale
    val flipTurn = if ((s.trick == Trick.BATHROOM_PEE || s.trick == Trick.BATHROOM_POOP) && s.bathroomPhase in 3..4) {
        -s.facing() * 14f
    } else 0f
    val upsideRot = if (s.motionUpsideDown) 180f else 0f
    val rot = s.tilt.v * a.tiltScale + s.spin * a.spinScale + flipTurn + upsideRot + s.climbRot.v
    withTransform({
        translate(cx, cy)
        if (rot != 0f) rotate(rot, Offset.Zero)
        if (sx != 1f || sy != 1f) scale(sx, sy, Offset.Zero)
    }) {
        if (s.superAuraIntensity > 0.04f) {
            val auraColor = when (s.petKind) {
                PetKind.CINDER -> Color(0xFFFF6D00)
                PetKind.FROST -> Color(0xFF4FC3F7)
                PetKind.KITSU -> Color(0xFFFFAB40)
                PetKind.GEMMY -> Color(0xFFE040FB)
                PetKind.BEEP -> Color(0xFF00E676)
                PetKind.MOCHI -> Color(0xFFFF80AB)
                PetKind.MIST -> Color(0xFFB388FF)
                PetKind.LOTL -> Color(0xFF18FFFF)
                PetKind.PACK -> Color(0xFFFFD54F)
            }
            val pulse = 1f + 0.14f * sin(t * 11f)
            drawCircle(
                color = auraColor.copy(alpha = 0.24f * s.superAuraIntensity),
                radius = r * 1.48f * pulse,
                center = Offset.Zero
            )
            drawCircle(
                color = Color(0xFFFFEA00).copy(alpha = 0.55f * s.superAuraIntensity),
                radius = r * 1.24f * pulse,
                center = Offset.Zero,
                style = Stroke(width = 2.0f * d)
            )
        }
        if (s.danceHeatLevel > 0.35f) {
            val heatAlpha = ((s.danceHeatLevel - 0.35f) * 0.42f).coerceIn(0f, 0.28f)
            val heatRadius = r * (1.28f + 0.14f * sin(t * 7f))
            drawCircle(
                color = Color(0xFFFF6D3B).copy(alpha = heatAlpha),
                radius = heatRadius,
                center = Offset.Zero
            )
        }
        with(a) { drawCharacter(s, mood) }
        val ty = s.treatY(a.face.mouthY * r)
        if (ty != null) unit(0f, ty, 0.32f * r, rot = sin(s.trickT * 9f) * 12f) { with(a) { drawTreat() } }
        if (s.bubbleTrapped) {
            drawCircle(
                color = Color(0xFF80DEEA).copy(alpha = 0.24f),
                radius = r * 1.42f,
                center = Offset.Zero
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.78f),
                radius = r * 1.42f,
                center = Offset.Zero,
                style = Stroke(width = 2.0f * d)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.75f),
                radius = r * 0.24f,
                center = Offset(-r * 0.52f, -r * 0.55f)
            )
        }
    }

    // Stylized cartoon urination droplet chain & bottom-edge splash (overlay draws full-screen via AtmosphereOverlay; previews draw local)
    if (particles && s.trick == Trick.BATHROOM_PEE && s.streamIntensity > 0.05f) {
        drawUrinationFlowStream(
            s = s,
            r = r,
            d = d,
            petCenterX = size.width / 2f,
            petCenterY = size.height / 2f,
            bottomY = size.height - 4f * d,
            viewWidth = size.width
        )
    }

    // chats waiting for the user: a count at the top right, upright whatever the pet does
    if (s.waitingBadge > 0) drawWaitingBadge(s.waitingBadge, cx + r * a.badgeX, cy + r * a.badgeY, r * 0.36f)

    // The canvas center is where the body is (overlay: the box around x/y; preview: a zoomed canvas).
    if (particles) drawParticles(s, a, s.x - size.width / 2f, s.y - size.height / 2f)
}

private val BadgeAmber = Color(0xFFF5A524)
private val BadgeRing = Color(0xFF1B1840)
private val badgeLabels = Array(10) { if (it == 0) "" else it.toString() }
private val ConfettiColors = arrayOf(
    Color(0xFFFF4D8D), // Hot magenta
    Color(0xFF00D4FF), // Electric cyan
    Color(0xFFFFD43B), // Sunny gold
    Color(0xFF51CF66), // Lime pop
    Color(0xFF9775FA), // Lavender violet
    Color(0xFFFF922B), // Coral orange
    Color(0xFF20C997), // Fresh mint
    Color(0xFFF06595)  // Berry pink
)
private val confettiDiamond = Path().apply {
    moveTo(0f, -1f)
    lineTo(0.75f, 0f)
    lineTo(0f, 1f)
    lineTo(-0.75f, 0f)
    close()
}
private val dropPath = Path().apply {
    moveTo(0f, -1f)
    cubicTo(0.75f, -0.1f, 0.8f, 0.9f, 0f, 1f)
    cubicTo(-0.8f, 0.9f, -0.75f, -0.1f, 0f, -1f)
    close()
}
private val kinkColorRim = Color(0xFF1E3A6E)
private val stinkPath = Path()
private val SudsColor = Color(0xFFA9F1FF)
private val SweatColor = Color(0xFF7AD7FF)
private val SmokeColor = Color(0xFFBDB8CC)
private val DigitalColor = Color(0xFF69F0AE)
private val NoteColor = Color(0xFFFF75B5)
private val PoopDark = Color(0xFF7C4F2B)
private val PoopMid = Color(0xFF9C6638)
private val PoopLight = Color(0xFFB87F4D)
private val PoopInk = Color(0xFF3E2412)

// one paint for every badge (drawn on the main thread only): nothing allocated per frame
private val badgePaint by lazy {
    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(0x1B, 0x18, 0x40)
        textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
}

/** The number of chats waiting for the user, in an amber dot ("9+" from ten on). */
internal fun DrawScope.drawWaitingBadge(n: Int, x: Float, y: Float, rad: Float) {
    val c = Offset(x, y)
    drawCircle(BadgeRing, rad * 1.2f, c)
    drawCircle(BadgeAmber, rad, c)
    val label = if (n > 9) "9+" else badgeLabels[n]
    badgePaint.textSize = rad * (if (n > 9) 1.05f else 1.35f)
    drawContext.canvas.nativeCanvas.drawText(label, x, y + badgePaint.textSize * 0.36f, badgePaint)
}

/**
 * Draws a continuous animated chain of oriented water droplets starting slightly away from the
 * pet's lower-front pubic edge and arcing all the way down to [bottomY], deflecting dynamically
 * with phone tilt ([PetSim.motionLeanX] & [PetSim.motionRoll]).
 */
internal fun DrawScope.drawUrinationFlowStream(
    s: PetSim,
    r: Float,
    d: Float,
    petCenterX: Float,
    petCenterY: Float,
    bottomY: Float,
    viewWidth: Float
) {
    val intensity = s.streamIntensity.coerceIn(0f, 1f)
    val alpha = (0.94f * intensity).coerceIn(0f, 0.96f)
    if (alpha <= 0.01f) return

    val pers = com.example.companion.life.LivingPetPersonalities.forKind(s.petKind)
    val dir = s.facing()
    val squatY = if (s.bathroomPhase == 4) r * 0.22f else 0f
    val bodyCx = petCenterX + s.motionLeanX.v * r * 0.34f
    val bodyCy = petCenterY + s.hop + squatY + s.motionLeanY.v * r * 0.24f

    // Start cleanly outside the lower-front pubic outline with a visible gap from the body.
    val startX = bodyCx + dir * (r * 1.12f)
    val startY = bodyCy + r * 0.56f

    // Phone tilt deflects both the mid-arc and the bottom landing point cleanly.
    val tiltSteer = (s.motionLeanX.v * 1.15f + (s.motionRoll.v / 28f) * 0.45f).coerceIn(-1.5f, 1.5f)
    val endY = max(startY + r * 1.25f, bottomY - 6f * d)
    val heightSpan = (endY - startY).coerceAtLeast(r)
    val horizontalReach = dir * (r * 1.45f) + tiltSteer * (heightSpan * 0.36f + r * 0.9f)
    val endX = (startX + horizontalReach).coerceIn(14f * d, max(14f * d, viewWidth - 14f * d))

    // Projectile quadratic Bezier control point: arcs outward from the pubic gap then drops to bottom edge.
    val ctrlX = startX + dir * (r * 1.15f) + tiltSteer * (heightSpan * 0.16f)
    val ctrlY = startY + heightSpan * 0.24f

    val approxLen = hypot(endX - startX, endY - startY)
    val dropCount = (approxLen / (13.5f * d)).toInt().coerceIn(10, 48)
    val dropOutline = Stroke(width = 0.28f, join = StrokeJoin.Round)
    val flowPhase = s.animT * 2.8f

    for (i in 0 until dropCount) {
        val u = ((i.toFloat() / dropCount) + flowPhase) % 1f
        val inv = 1f - u
        val bx = inv * inv * startX + 2f * inv * u * ctrlX + u * u * endX
        val by = inv * inv * startY + 2f * inv * u * ctrlY + u * u * endY
        val tx = 2f * inv * (ctrlX - startX) + 2f * u * (endX - ctrlX)
        val ty = 2f * inv * (ctrlY - startY) + 2f * u * (endY - ctrlY)
        val rotDeg = atan2(ty, tx) * (180f / PI_F) - 90f

        val taper = 0.85f + 0.35f * sin(u * PI_F)
        val sz = (2.9f + 1.5f * intensity) * taper * d

        unit(bx, by, sz, rot = rotDeg) {
            drawPath(dropPath, kinkColorRim.copy(alpha = 0.44f * alpha), style = dropOutline)
            drawPath(dropPath, pers.streamColor.copy(alpha = alpha))
            drawCircle(
                color = Color.White.copy(alpha = 0.86f * alpha),
                radius = 0.24f,
                center = Offset(-0.22f, 0.26f)
            )
        }

        // Companion bead droplet mid-gap for an unmistakable continuous flowing chain
        val uBead = (u + 0.5f / dropCount) % 1f
        val invB = 1f - uBead
        val mx = invB * invB * startX + 2f * invB * uBead * ctrlX + uBead * uBead * endX
        val my = invB * invB * startY + 2f * invB * uBead * ctrlY + uBead * uBead * endY
        val mTx = 2f * invB * (ctrlX - startX) + 2f * uBead * (endX - ctrlX)
        val mTy = 2f * invB * (ctrlY - startY) + 2f * uBead * (endY - ctrlY)
        val mRot = atan2(mTy, mTx) * (180f / PI_F) - 90f
        unit(mx, my, sz * 0.56f, rot = mRot) {
            drawPath(dropPath, kinkColorRim.copy(alpha = 0.36f * alpha), style = dropOutline)
            drawPath(dropPath, pers.puddleHighlight.copy(alpha = 0.92f * alpha))
        }
    }

    // Bottom-edge landing puddle + expanding ripple rings + micro-splash droplets
    val puddleW = r * (1.05f + 0.35f * intensity)
    val puddleH = r * (0.28f + 0.08f * intensity)
    drawOval(
        color = pers.puddleColor.copy(alpha = 0.84f * alpha),
        topLeft = Offset(endX - puddleW / 2f, endY - puddleH * 0.55f),
        size = Size(puddleW, puddleH)
    )
    drawOval(
        color = kinkColorRim.copy(alpha = 0.38f * alpha),
        topLeft = Offset(endX - puddleW / 2f, endY - puddleH * 0.55f),
        size = Size(puddleW, puddleH),
        style = Stroke(width = 1.4f * d)
    )
    drawOval(
        color = pers.puddleHighlight.copy(alpha = 0.8f * alpha),
        topLeft = Offset(endX - puddleW * 0.28f, endY - puddleH * 0.3f),
        size = Size(puddleW * 0.44f, puddleH * 0.34f)
    )

    for (ring in 0..1) {
        val rp = (s.animT * 2.1f + ring * 0.5f) % 1f
        val rw = puddleW * (0.7f + rp * 0.95f)
        val rh = puddleH * (0.7f + rp * 0.95f)
        val rAlpha = (1f - rp) * 0.65f * alpha
        drawOval(
            color = pers.streamColor.copy(alpha = rAlpha),
            topLeft = Offset(endX - rw / 2f, endY - rh * 0.52f),
            size = Size(rw, rh),
            style = Stroke(width = 1.6f * d)
        )
    }

    for (sp in 0..4) {
        val spPhase = (s.animT * 3.4f + sp * 0.21f) % 1f
        val spreadSign = if (sp % 2 == 0) 1f else -1f
        val spreadX = spreadSign * (0.22f + (sp % 3) * 0.22f) * r * spPhase
        val arcY = -4f * r * 0.28f * spPhase * (1f - spPhase)
        val spX = endX + spreadX
        val spY = endY - 2f * d + arcY
        val spRad = (2.2f - spPhase * 1.1f) * d
        drawCircle(
            color = kinkColorRim.copy(alpha = (1f - spPhase) * 0.35f * alpha),
            radius = spRad + 0.8f * d,
            center = Offset(spX, spY)
        )
        drawCircle(
            color = pers.streamColor.copy(alpha = (1f - spPhase) * 0.92f * alpha),
            radius = spRad,
            center = Offset(spX, spY)
        )
    }
}

/** [ox]/[oy]: where this canvas' origin sits in overlay coordinates (particles live in overlay coordinates). */
internal fun DrawScope.drawParticles(s: PetSim, a: PetArt, ox: Float, oy: Float) {
    for (i in 0 until MAX_PARTICLES) {
        val life = s.pLife[i]
        if (life <= 0f) continue
        val k = life / s.pMax[i] // 1 -> 0
        val alpha = min(1f, k * 2.5f)
        val type = s.pType[i]
        val grow = when (type) {
            P_HEART -> 0.6f + 0.4f * min(1f, (1f - k) * 4f)
            P_Z -> 0.6f + 0.6f * (1f - k)
            P_FX -> 0.55f + 0.45f * min(1f, (1f - k) * 5f)
            P_CONFETTI -> 0.7f + 0.35f * min(1f, (1f - k) * 5f)
            else -> k
        }
        val sz = s.pSize[i] * grow
        val confettiFlip = if (type == P_CONFETTI) (0.35f + 0.65f * kotlin.math.abs(cos(life * 12f + i))) else 1f
        withTransform({
            translate(s.pX[i] - ox, s.pY[i] - oy)
            rotate(s.pRot[i], Offset.Zero)
            scale(sz, sz * confettiFlip, Offset.Zero)
        }) {
            when (type) {
                P_HEART -> drawPath(a.heart, a.heartColor.copy(alpha = alpha))
                P_Z -> drawPath(a.zPath, a.zColor.copy(alpha = alpha), style = a.zStroke)
                P_FX -> with(a) { drawFx(s.pVar[i], alpha) }
                P_CONFETTI -> {
                    val v = s.pVar[i]
                    val col = ConfettiColors[(v and 7)].copy(alpha = alpha)
                    when ((v ushr 3) % 5) {
                        0 -> drawRect(col, topLeft = Offset(-0.9f, -0.4f), size = Size(1.8f, 0.8f))
                        1 -> drawPath(confettiDiamond, col)
                        2 -> drawPath(a.star, col)
                        3 -> drawCircle(col, radius = 0.62f)
                        else -> drawPath(a.heart, col)
                    }
                }
                P_DROPLET -> {
                    val c = com.example.companion.life.LivingPetPersonalities.forKind(s.petKind).streamColor
                    drawPath(dropPath, c.copy(alpha = alpha * 0.9f))
                }
                P_SWEAT -> {
                    drawPath(dropPath, SweatColor.copy(alpha = alpha * 0.92f))
                    drawCircle(Color.White.copy(alpha = alpha * 0.7f), radius = 0.2f, center = Offset(-0.22f, 0.22f))
                }
                P_FLY -> {
                    drawCircle(Color(0xFF2B2438).copy(alpha = alpha), radius = 0.45f, center = Offset.Zero)
                    drawOval(Color.White.copy(alpha = alpha * 0.85f), topLeft = Offset(-0.85f, -0.65f), size = Size(0.75f, 0.45f))
                    drawOval(Color.White.copy(alpha = alpha * 0.85f), topLeft = Offset(0.1f, -0.65f), size = Size(0.75f, 0.45f))
                }
                P_NOTE -> {
                    val col = NoteColor.copy(alpha = alpha)
                    drawOval(col, topLeft = Offset(-0.65f, 0.1f), size = Size(0.75f, 0.55f))
                    drawLine(col, Offset(0.05f, 0.3f), Offset(0.05f, -0.8f), strokeWidth = 0.22f, cap = StrokeCap.Round)
                    drawLine(col, Offset(0.05f, -0.8f), Offset(0.65f, -0.45f), strokeWidth = 0.22f, cap = StrokeCap.Round)
                }
                P_SUDS -> {
                    drawCircle(SudsColor.copy(alpha = alpha * 0.32f), radius = 0.95f, center = Offset.Zero)
                    drawCircle(Color.White.copy(alpha = alpha * 0.92f), radius = 0.95f, center = Offset.Zero, style = a.unitThin)
                    drawCircle(Color.White.copy(alpha = alpha * 0.95f), radius = 0.26f, center = Offset(-0.34f, -0.34f))
                }
                P_SMOKE -> {
                    drawCircle(SmokeColor.copy(alpha = alpha * 0.52f), radius = 0.85f, center = Offset.Zero)
                    drawCircle(Color.White.copy(alpha = alpha * 0.25f), radius = 0.48f, center = Offset(-0.2f, -0.2f))
                }
                P_DIGITAL -> {
                    drawRect(DigitalColor.copy(alpha = alpha * 0.9f), topLeft = Offset(-0.6f, -0.6f), size = Size(1.2f, 1.2f))
                }
                else -> drawPath(a.sparkle, a.sparkleColor.copy(alpha = alpha))
            }
        }
    }
}

/**
 * Draws an interactive puddle or cute stylized cartoon poop on screen/preview (zero per-frame heap alloc).
 */
internal fun DrawScope.drawActiveMessVisual(
    kind: com.example.companion.life.BathroomKind,
    petKind: com.example.pet.PetKind,
    hasFlies: Boolean,
    animT: Float
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val cy = h * 0.58f
    if (kind == com.example.companion.life.BathroomKind.PEE) {
        val pers = com.example.companion.life.LivingPetPersonalities.forKind(petKind)
        val pulse = 1f + 0.04f * sin(animT * 3.5f)
        val pw = w * 0.78f * pulse
        val ph = h * 0.42f * pulse
        drawOval(
            color = pers.puddleColor.copy(alpha = 0.88f),
            topLeft = Offset(cx - pw / 2f, cy - ph / 2f),
            size = Size(pw, ph)
        )
        drawOval(
            color = pers.puddleHighlight.copy(alpha = 0.75f),
            topLeft = Offset(cx - pw * 0.3f, cy - ph * 0.28f),
            size = Size(pw * 0.42f, ph * 0.28f)
        )
        drawOval(
            color = Color(0xFF2E2A6B).copy(alpha = 0.35f),
            topLeft = Offset(cx - pw / 2f, cy - ph / 2f),
            size = Size(pw, ph),
            style = Stroke(width = max(1.2f, w * 0.03f))
        )
    } else {
        // Cute non-graphic cartoon swirl poop
        val outline = Stroke(width = max(1.3f, w * 0.045f), join = StrokeJoin.Round)
        val bw = w * 0.64f
        val bh = h * 0.30f
        // Base swirl
        drawOval(PoopDark, topLeft = Offset(cx - bw * 0.5f, cy + h * 0.02f), size = Size(bw, bh))
        drawOval(PoopInk, topLeft = Offset(cx - bw * 0.5f, cy + h * 0.02f), size = Size(bw, bh), style = outline)
        // Middle tier
        drawOval(PoopMid, topLeft = Offset(cx - bw * 0.37f, cy - h * 0.14f), size = Size(bw * 0.74f, bh * 0.88f))
        drawOval(PoopInk, topLeft = Offset(cx - bw * 0.37f, cy - h * 0.14f), size = Size(bw * 0.74f, bh * 0.88f), style = outline)
        // Top curl
        drawOval(PoopLight, topLeft = Offset(cx - bw * 0.2f, cy - h * 0.28f), size = Size(bw * 0.4f, bh * 0.72f))
        drawOval(PoopInk, topLeft = Offset(cx - bw * 0.2f, cy - h * 0.28f), size = Size(bw * 0.4f, bh * 0.72f), style = outline)
        // Tiny wavy cartoon stink lines / orbiting fly
        val waveOff = sin(animT * 4f) * w * 0.03f
        for (k in -1..1 step 2) {
            val sx = cx + k * w * 0.18f
            stinkPath.reset()
            stinkPath.moveTo(sx, cy - h * 0.32f)
            stinkPath.quadraticTo(sx + waveOff, cy - h * 0.44f, sx - waveOff, cy - h * 0.54f)
            drawPath(stinkPath, Color(0xFF7CA36E).copy(alpha = 0.65f), style = Stroke(width = max(1.1f, w * 0.035f), cap = StrokeCap.Round))
        }
        if (hasFlies) {
            val fx = cx + cos(animT * 6f) * w * 0.28f
            val fy = cy - h * 0.38f + sin(animT * 8f) * h * 0.08f
            drawCircle(Color(0xFF2B2438), radius = max(1.8f, w * 0.05f), center = Offset(fx, fy))
            drawCircle(Color.White.copy(alpha = 0.85f), radius = max(1.2f, w * 0.035f), center = Offset(fx - w * 0.03f, fy - h * 0.03f))
        }
    }
}

/** Eyes, cheeks and mouth for every mood, placed by [a]'s [FaceSpec]. */
internal fun DrawScope.drawFace(s: PetSim, a: PetArt, mood: Mood) {
    val f = a.face
    val d = a.d
    val r = a.r
    val t = s.animT
    val musicFaceActive = s.musicDancing && !s.musicPaused && !s.held &&
        s.trick != Trick.BATHROOM_PEE && s.trick != Trick.BATHROOM_POOP &&
        (mood == Mood.HAPPY || mood == Mood.NORMAL || mood == Mood.LOVE)
    val faceBobY = if (musicFaceActive) sin(s.musicBeatPhase * 2f * PI_F) * 0.045f * r else 0f
    val faceBobRot = if (musicFaceActive) s.musicHeadBobDeg * 0.55f else 0f

    withTransform({
        if (faceBobY != 0f) translate(0f, faceBobY)
        if (faceBobRot != 0f) rotate(faceBobRot, Offset.Zero)
    }) {
        val eyeY = f.eyeY * r
        val eyeDX = f.eyeDX * r

        val blush = max(
            max(s.blushAmt.coerceIn(0f, 1f) * 0.9f, s.danceHeatLevel * 0.85f),
            when {
                musicFaceActive -> 0.72f + 0.14f * s.musicMouthOpen
                mood == Mood.HAPPY || mood == Mood.LOVE -> 0.75f
                mood == Mood.ANGRY -> 0f
                else -> 0.45f
            }
        )
        if (blush > 0f) {
            for (side in 0..1) {
                val sgn = if (side == 0) -1f else 1f
                drawOval(
                    f.cheek.copy(alpha = blush),
                    topLeft = Offset(sgn * f.cheekDX * r - 0.15f * r, f.cheekY * r), size = Size(0.3f * r, 0.18f * r)
                )
            }
        }

        val arcW = max(f.eyeW * 1.48f, 0.24f) * r
        val winkSide = if (((s.musicBeatPhase * 2f).toInt() + s.musicMouthShape) % 2 == 0) 1 else 0
        for (side in 0..1) {
            val sgn = if (side == 0) -1f else 1f
            val ex = sgn * eyeDX
            when {
                mood == Mood.LOVE -> {
                    val hs = max(f.eyeW, 0.16f) * 0.87f * r * (1f + 0.12f * sin(t * 10f))
                    unit(ex, eyeY, hs) {
                        drawPath(a.heart, a.heartColor)
                        drawPath(a.heart, f.ink, style = a.unitOutline)
                    }
                }
                musicFaceActive && s.musicEyeMode == 3 -> {
                    val ss = max(f.eyeW, 0.17f) * 0.95f * r * (1f + 0.14f * sin(s.musicBeatPhase * 2f * PI_F))
                    unit(ex, eyeY, ss, rot = sin(t * 4f) * 14f) {
                        drawPath(a.star, a.starColor)
                        drawPath(a.star, f.ink, style = a.unitOutline)
                    }
                }
                musicFaceActive && s.musicEyeMode == 4 -> drawArc(
                    f.pupil, startAngle = 15f, sweepAngle = 150f, useCenter = false,
                    topLeft = Offset(ex - arcW * 0.46f, eyeY - 0.1f * r), size = Size(arcW * 0.92f, arcW * 0.62f), style = a.featureStroke
                )
                musicFaceActive && s.musicEyeMode == 2 && side == winkSide -> drawArc(
                    f.pupil, startAngle = 180f, sweepAngle = 180f, useCenter = false,
                    topLeft = Offset(ex - arcW / 2f, eyeY - 0.08f * r), size = Size(arcW, arcW * 0.88f), style = a.featureStroke
                )
                musicFaceActive && (s.musicEyeMode == 1 || (s.musicEyeMode == 2 && side != winkSide)) -> {
                    val open = (1f - s.blink * 0.85f)
                    val ew = f.eyeW * r * 1.06f
                    val eh = f.eyeH * r * 1.04f * open
                    if (f.plainEyes) {
                        val px = ex + s.lookX * ew * 0.38f
                        val py = eyeY + s.lookY * eh * 0.28f
                        drawOval(f.pupil, topLeft = Offset(px - ew, py - eh), size = Size(2f * ew, 2f * eh))
                        drawCircle(Color.White, radius = ew * 0.38f, center = Offset(px - ew * 0.3f, py - eh * 0.4f))
                    } else {
                        drawOval(Color.White, topLeft = Offset(ex - ew, eyeY - eh), size = Size(2f * ew, 2f * eh))
                        val pr = min(0.62f * ew, eh * 0.88f)
                        val px = ex + s.lookX * (ew - pr) * 0.72f
                        val py = eyeY + s.lookY * (eh - pr) * 0.6f
                        drawCircle(f.pupil, radius = pr, center = Offset(px, py))
                        drawCircle(Color.White, radius = pr * 0.4f, center = Offset(px - pr * 0.34f, py - pr * 0.38f))
                        drawOval(f.ink, topLeft = Offset(ex - ew, eyeY - eh), size = Size(2f * ew, 2f * eh), style = a.thinStroke)
                    }
                }
                mood == Mood.HAPPY -> drawArc(
                    f.pupil, startAngle = 180f, sweepAngle = 180f, useCenter = false,
                    topLeft = Offset(ex - arcW / 2f, eyeY - 0.08f * r), size = Size(arcW, arcW * 0.88f), style = a.featureStroke
                )
                mood == Mood.SLEEP -> drawArc(
                    f.pupil, startAngle = 0f, sweepAngle = 180f, useCenter = false,
                    topLeft = Offset(ex - arcW * 0.47f, eyeY - 0.12f * r), size = Size(arcW * 0.94f, arcW * 0.65f), style = a.featureStroke
                )
                mood == Mood.DIZZY -> {
                    val rot = t * 600f
                    val er = max(f.eyeW, 0.17f) * r
                    if (!f.plainEyes) drawCircle(Color.White, radius = er * 1.04f, center = Offset(ex, eyeY))
                    drawArc(
                        f.pupil, startAngle = rot, sweepAngle = 280f, useCenter = false,
                        topLeft = Offset(ex - er * 0.83f, eyeY - er * 0.83f), size = Size(er * 1.66f, er * 1.66f), style = a.thinStroke
                    )
                    drawArc(
                        f.pupil, startAngle = rot + 180f, sweepAngle = 260f, useCenter = false,
                        topLeft = Offset(ex - er * 0.4f, eyeY - er * 0.4f), size = Size(er * 0.8f, er * 0.8f), style = a.thinStroke
                    )
                }
                else -> {
                    val big = mood == Mood.SURPRISED
                    val open = (1f - s.blink) * (1f - s.yawn * 0.6f)
                    val ew = f.eyeW * r * (if (big) 1.17f else 1f)
                    val eh0 = f.eyeH * r * (if (big) 1.12f else 1f)
                    if (open < 0.18f) {
                        drawLine(f.pupil, Offset(ex - ew * 0.8f, eyeY), Offset(ex + ew * 0.8f, eyeY), strokeWidth = 2.2f * d, cap = StrokeCap.Round)
                    } else if (f.plainEyes) {
                        val eh = eh0 * open
                        val px = ex + s.lookX * ew * 0.35f
                        val py = eyeY + s.lookY * eh * 0.25f
                        drawOval(f.pupil, topLeft = Offset(px - ew, py - eh), size = Size(2f * ew, 2f * eh))
                        drawCircle(Color.White, radius = ew * 0.36f, center = Offset(px - ew * 0.32f, py - eh * 0.42f))
                        if (big) drawCircle(Color.White, radius = ew * 0.16f, center = Offset(px + ew * 0.35f, py + eh * 0.3f))
                    } else {
                        val eh = eh0 * open
                        drawOval(Color.White, topLeft = Offset(ex - ew, eyeY - eh), size = Size(2f * ew, 2f * eh))
                        val pr = min(
                            when {
                                big -> 0.43f * ew
                                mood == Mood.ANGRY -> 0.52f * ew
                                else -> 0.65f * ew
                            },
                            eh * 0.9f
                        )
                        val px = ex + s.lookX * (ew - pr) * 0.7f
                        val py = eyeY + s.lookY * (eh - pr) * 0.6f
                        drawCircle(f.pupil, radius = pr, center = Offset(px, py))
                        drawCircle(Color.White, radius = pr * 0.38f, center = Offset(px - pr * 0.35f, py - pr * 0.4f))
                        drawOval(f.ink, topLeft = Offset(ex - ew, eyeY - eh), size = Size(2f * ew, 2f * eh), style = a.thinStroke)
                    }
                    val browH = max(eh0, 0.15f * r)
                    if (mood == Mood.ANGRY) {
                        drawLine(
                            f.ink, Offset(ex + sgn * 0.22f * r, eyeY - browH - 0.13f * r), Offset(ex - sgn * 0.18f * r, eyeY - browH + 0.01f * r),
                            strokeWidth = 2.4f * d, cap = StrokeCap.Round
                        )
                    } else if (mood == Mood.THINKING && side == 1) {
                        drawLine(
                            f.ink, Offset(ex - 0.16f * r, eyeY - browH - 0.17f * r), Offset(ex + 0.18f * r, eyeY - browH - 0.13f * r),
                            strokeWidth = 2.2f * d, cap = StrokeCap.Round
                        )
                    }
                }
            }
        }

        // Mouth
        val my = f.mouthY * r
        val ms = f.mouthScale
        val open = max(s.yawn, s.mouthOpen)
        val sing = if (musicFaceActive && open <= 0.05f) s.musicMouthOpen else 0f
        when {
            open > 0.05f -> {
                val h = (0.1f * r + 0.26f * r * open) * ms
                val w = (0.2f + 0.08f * open) * r * ms
                drawOval(f.pupil, topLeft = Offset(-w / 2f, my - h * 0.4f), size = Size(w, h))
                if (open > 0.4f) drawOval(f.tongue, topLeft = Offset(-w * 0.32f, my + h * 0.25f), size = Size(w * 0.64f, h * 0.3f))
            }
            musicFaceActive && sing > 0.10f -> {
                when (s.musicMouthShape) {
                    1 -> {
                        // Round singing "O" / melodic belt
                        val mw = (0.17f + 0.14f * sing) * r * ms
                        val mh = (0.13f + 0.22f * sing) * r * ms
                        drawOval(f.pupil, topLeft = Offset(-mw / 2f, my - mh * 0.42f), size = Size(mw, mh))
                        if (sing > 0.38f) {
                            drawOval(f.tongue, topLeft = Offset(-mw * 0.34f, my + mh * 0.12f), size = Size(mw * 0.68f, mh * 0.34f))
                        }
                    }
                    3 -> {
                        // Soft whistle / hum circle shifting slightly on phrase
                        val shiftX = sin(s.musicBeatPhase * 2f * PI_F) * 0.04f * r
                        val rad = (0.07f + 0.06f * sing) * r * ms
                        drawCircle(f.pupil, radius = rad, center = Offset(shiftX, my + 0.01f * r))
                    }
                    else -> {
                        // Cheerful lip-synced singing "D" mouth flexing on syllables
                        val mw = (0.36f + 0.14f * sing) * r * ms
                        val mh = (0.18f + 0.26f * sing) * r * ms
                        drawArc(
                            f.pupil, startAngle = 0f, sweepAngle = 180f, useCenter = true,
                            topLeft = Offset(-mw / 2f, my - mh * 0.5f), size = Size(mw, mh)
                        )
                        if (sing > 0.28f) {
                            drawOval(
                                f.tongue,
                                topLeft = Offset(-mw * 0.26f, my + mh * 0.12f),
                                size = Size(mw * 0.52f, mh * 0.28f)
                            )
                        }
                    }
                }
            }
            mood == Mood.HAPPY || mood == Mood.LOVE -> {
                drawArc(
                    f.pupil, startAngle = 0f, sweepAngle = 180f, useCenter = true,
                    topLeft = Offset(-0.22f * r * ms, my - 0.2f * r * ms), size = Size(0.44f * r * ms, 0.4f * r * ms)
                )
                drawOval(f.tongue, topLeft = Offset(-0.1f * r * ms, my + 0.07f * r * ms), size = Size(0.2f * r * ms, 0.1f * r * ms))
            }
            mood == Mood.SURPRISED -> drawOval(f.pupil, topLeft = Offset(-0.08f * r * ms, my - 0.06f * r), size = Size(0.16f * r * ms, 0.2f * r * ms))
            mood == Mood.SLEEP -> {
                val h = (0.07f * r + 0.05f * r * (0.5f + 0.5f * sin(t * 1.3f))) * ms
                drawOval(f.pupil, topLeft = Offset(-0.06f * r * ms, my), size = Size(0.12f * r * ms, h))
            }
            mood == Mood.DIZZY -> {
                drawArc(f.pupil, startAngle = 180f, sweepAngle = 180f, useCenter = false, topLeft = Offset(-0.2f * r * ms, my - 0.06f * r), size = Size(0.2f * r * ms, 0.12f * r * ms), style = a.featureStroke)
                drawArc(f.pupil, startAngle = 0f, sweepAngle = 180f, useCenter = false, topLeft = Offset(0f, my - 0.06f * r), size = Size(0.2f * r * ms, 0.12f * r * ms), style = a.featureStroke)
            }
            mood == Mood.ANGRY -> drawArc(
                f.pupil, startAngle = 200f, sweepAngle = 140f, useCenter = false,
                topLeft = Offset(-0.18f * r * ms, my), size = Size(0.36f * r * ms, 0.24f * r * ms), style = a.featureStroke
            )
            mood == Mood.THINKING -> drawLine(f.pupil, Offset(-0.06f * r * ms, my + 0.04f * r), Offset(0.14f * r * ms, my), strokeWidth = 2.2f * d, cap = StrokeCap.Round)
            f.animalMouth -> {
                // "ω"
                val w = 0.15f * r * ms
                drawArc(f.pupil, startAngle = 0f, sweepAngle = 180f, useCenter = false, topLeft = Offset(-w, my - w * 0.5f), size = Size(w, w * 0.9f), style = a.mouthStroke)
                drawArc(f.pupil, startAngle = 0f, sweepAngle = 180f, useCenter = false, topLeft = Offset(0f, my - w * 0.5f), size = Size(w, w * 0.9f), style = a.mouthStroke)
            }
            else -> drawArc(
                f.pupil, startAngle = 20f, sweepAngle = 140f, useCenter = false,
                topLeft = Offset(-0.2f * r * ms, my - 0.14f * r * ms), size = Size(0.4f * r * ms, 0.28f * r * ms), style = a.featureStroke
            )
        }
    }

    // Dizzy: little stars circling the head.
    if (mood == Mood.DIZZY) {
        for (i in 0..2) {
            val o = t * 4f + i * 2.094f
            unit(cos(o) * 0.95f * r, (f.headTop + 0.05f) * r + sin(o) * 0.22f * r, 0.13f * r) {
                drawPath(a.star, a.starColor)
                drawPath(a.star, f.ink, style = a.unitOutline)
            }
        }
    }

    // Asleep: a small static "z" by the head, so the still (resting) pose still reads as sleeping between snores.
    if (mood == Mood.SLEEP) {
        unit(0.95f * r, (f.headTop - 0.2f) * r, 0.16f * r, rot = -12f) {
            drawPath(a.zPath, a.zColor, style = a.zStroke)
        }
    }
}
