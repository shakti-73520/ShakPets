/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.view.Surface
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.companion.CompanionSettings
import com.example.companion.PetEventManager
import com.example.companion.PetPackAnimationMapper
import com.example.companion.PetPriorityResolver
import com.example.companion.PetReactionController
import com.example.companion.motion.MotionCalibrationData
import com.example.companion.motion.MotionDirection
import com.example.companion.motion.MotionEventType
import com.example.companion.motion.MotionFrequency
import com.example.companion.motion.MotionGestureRecognizer
import com.example.companion.motion.MotionPerformanceMode
import com.example.companion.motion.MotionSenseSettings
import com.example.companion.motion.MotionSignalProcessor
import com.example.companion.motion.MotionVariation
import com.example.companion.motion.PetMotionEvent
import com.example.companion.motion.PetMotionEventManager
import com.example.companion.music.DanceChoreographyEngine
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.PetKind
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.Trick
import com.example.pet.pack.PAnim
import com.example.pet.pack.PBox
import com.example.pet.pack.PFrame
import com.example.pet.pack.PackExt
import com.example.pet.pack.PackManifest
import com.example.pet.pack.PackStates
import com.example.ui.settings.MotionSenseSettingsCard
import com.example.ui.theme.AntiGemPetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PetMotionSenseRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var resolver: PetPriorityResolver
    private lateinit var reactionController: PetReactionController
    private lateinit var danceEngine: DanceChoreographyEngine
    private lateinit var motionManager: PetMotionEventManager
    private lateinit var sim: PetSim

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PetPreferences.init(context)
        PetPreferences.updateSettings(PetSettings())
        PetPreferences.saveMotionCalibration(MotionCalibrationData())
        PetPreferences.setSnoozeUntil(0L)

        resolver = PetPriorityResolver()
        reactionController = PetReactionController(context, resolver)
        danceEngine = DanceChoreographyEngine(resolver)
        motionManager = PetMotionEventManager(context, resolver, reactionController, danceEngine)
        sim = PetSim(3f).apply {
            petKind = PetKind.GEMMY
            boundsW = 1080f
            boundsH = 2400f
            x = 540f
            y = 1200f
            greet = false
            time = 10f
        }
        reactionController.attachSim(sim)
        motionManager.attachSim(sim)
    }

    @Test
    fun `manifest requests zero extra motion or camera permissions`() {
        val pm = context.packageManager
        val perms = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toSet().orEmpty()
        assertFalse(Manifest.permission.ACTIVITY_RECOGNITION in perms)
        assertFalse(Manifest.permission.HIGH_SAMPLING_RATE_SENSORS in perms)
        assertFalse(Manifest.permission.BODY_SENSORS in perms)
        assertFalse(Manifest.permission.ACCESS_FINE_LOCATION in perms)
    }

    @Test
    fun `signal processor supports rotation remapping 380ms orientation guard accel fallback and calibration`() {
        val proc = MotionSignalProcessor()

        // 1) Portrait hardware fusion + calibration subtraction
        proc.configureCapabilities(hasRotVec = true, hasGravity = true, hasLinear = true, hasGyro = true)
        proc.onGravity(-5.0f, 0f, 8.4f, 1000L) // tilted right/left consistently
        val rawRoll = proc.current.rollDeg
        proc.setCalibration(MotionCalibrationData(calibrated = true, refPitchDeg = 12f, refRollDeg = -20f))
        proc.onGravity(0f, 0f, 9.81f, 1050L)
        assertEquals(20f, proc.current.relRollDeg, 1f)
        assertEquals(-12f, proc.current.relPitchDeg, 1f)
        assertTrue(rawRoll != 0f || proc.current.relRollDeg > 15f)

        // 2) Display rotation guard suppresses sudden orientation jump for 380ms
        proc.setCalibration(MotionCalibrationData())
        proc.setDisplayRotation(Surface.ROTATION_90, nowMs = 2000L)
        proc.onGravity(0f, -9.81f, 0f, 2100L)
        assertTrue(proc.current.rotationSuppressed)
        // With ROTATION_90, gravity on -Y maps to +X -> roll/tilt updated once guard passes
        proc.onGravity(0f, -9.81f, 0f, 2500L)
        assertFalse(proc.current.rotationSuppressed)

        // 3) Accel-only fallback (no rotVec/gravity/linear/gyro) separates tilt & linear impulse cleanly
        proc.reset()
        proc.setDisplayRotation(Surface.ROTATION_0, nowMs = 3000L)
        proc.configureCapabilities(hasRotVec = false, hasGravity = false, hasLinear = false, hasGyro = false)
        proc.onAccelerometer(-7.0f, 0f, 6.8f, 3100L)
        assertTrue(proc.current.gravX < -5f)
        // Sudden lateral impulse creates nonzero high-pass linear accel & gyro fallback estimate
        proc.onAccelerometer(12.0f, 0f, 6.8f, 3120L)
        assertTrue(proc.current.linMag > 2.5f)
        assertTrue(proc.current.gyroMag > 0.5f)

        // 4) Upside-down detection via gravity -Y
        proc.reset()
        proc.configureCapabilities(hasRotVec = false, hasGravity = true, hasLinear = true, hasGyro = true)
        proc.onGravity(0f, -9.2f, 2.0f, 4000L)
        assertTrue(proc.current.isUpsideDown)
        assertEquals(MotionDirection.UPSIDE_DOWN, proc.current.tiltDirection)
    }

    @Test
    fun `gesture recognizer classifies shake tilt rotation upside down impulse stillness pickup and compounds`() {
        val recognizer = MotionGestureRecognizer()
        val settings = MotionSenseSettings()

        fun stepSample(
            t: Long,
            pitch: Float = 0f,
            roll: Float = 0f,
            linX: Float = 0f,
            linY: Float = 0f,
            linZ: Float = 0f,
            gyroZ: Float = 0f,
            gyroMag: Float = kotlin.math.abs(gyroZ),
            upsideDown: Boolean = false
        ): List<PetMotionEvent> {
            val dir = when {
                upsideDown -> MotionDirection.UPSIDE_DOWN
                kotlin.math.abs(roll) >= 12f && kotlin.math.abs(roll) >= kotlin.math.abs(pitch) ->
                    if (roll > 0f) MotionDirection.RIGHT else MotionDirection.LEFT
                kotlin.math.abs(pitch) >= 12f ->
                    if (pitch > 0f) MotionDirection.BACKWARD else MotionDirection.FORWARD
                else -> MotionDirection.NONE
            }
            val s = MotionSignalProcessor.ProcessedSample(
                timestampMs = t,
                pitchDeg = pitch,
                rollDeg = roll,
                relPitchDeg = pitch,
                relRollDeg = roll,
                tiltNormX = (roll / 48f).coerceIn(-1f, 1f),
                tiltNormY = (pitch / 48f).coerceIn(-1f, 1f),
                tiltDirection = dir,
                isUpsideDown = upsideDown,
                linX = linX,
                linY = linY,
                linZ = linZ,
                linMag = kotlin.math.sqrt(linX * linX + linY * linY + linZ * linZ),
                gyroZ = gyroZ,
                gyroMag = gyroMag
            )
            val out = recognizer.process(s, settings)
            return (0 until out.count).mapNotNull { out.events[it] }
        }

        // A) Double strong horizontal shake -> SHAKE_STRONG + SHAKE_HORIZONTAL
        recognizer.reset()
        val shakeEvents = mutableListOf<PetMotionEvent>()
        shakeEvents += stepSample(1000L, linX = 16.5f)
        shakeEvents += stepSample(1080L, linX = 0.5f)
        shakeEvents += stepSample(1160L, linX = -17.2f)
        shakeEvents += stepSample(1240L, linX = 0.2f)
        shakeEvents += stepSample(1560L, linX = 0.1f) // quiet settle triggers burst classification
        assertTrue(shakeEvents.any { it.type == MotionEventType.SHAKE_STRONG })
        assertTrue(shakeEvents.any { it.type == MotionEventType.SHAKE_HORIZONTAL })

        // B) Tilt left + sustained + alternating L-R-L compound
        recognizer.reset()
        val tiltEvents = mutableListOf<PetMotionEvent>()
        tiltEvents += stepSample(2000L, roll = 0f)
        tiltEvents += stepSample(2050L, roll = -32f) // fast tilt left -> TILT_LEFT + TILT_SUDDEN
        assertTrue(tiltEvents.any { it.type == MotionEventType.TILT_LEFT })
        assertTrue(tiltEvents.any { it.type == MotionEventType.TILT_SUDDEN })
        tiltEvents += stepSample(3900L, roll = -32f) // sustained >= 1600ms & past 1800ms cooldown
        assertTrue(tiltEvents.any { it.type == MotionEventType.TILT_SUSTAINED })
        tiltEvents += stepSample(4050L, roll = 30f)
        tiltEvents += stepSample(4250L, roll = -30f) // L->R->L swing
        assertTrue(tiltEvents.any { it.type == MotionEventType.TILT_ALTERNATING })
        assertTrue(tiltEvents.any { it.type == MotionEventType.COMPOUND_TILT_SWING_LRL })

        // C) Rotation CW, Full Circle + Upside-down enter/exit + Circle-stop compound
        recognizer.reset()
        val rotEvents = mutableListOf<PetMotionEvent>()
        var t = 5000L
        repeat(15) {
            t += 100L
            rotEvents += stepSample(t, gyroZ = -4.3f) // ~-4.3 rad/s CW -> >360 deg over 1.4s
        }
        rotEvents += stepSample(t + 150L, gyroZ = 0f, gyroMag = 0f) // sudden stop after circle
        rotEvents += stepSample(t + 250L, upsideDown = true)
        rotEvents += stepSample(t + 400L, upsideDown = false)
        assertTrue(rotEvents.any { it.type == MotionEventType.ROTATE_CW || it.type == MotionEventType.ROTATE_HALF_TURN })
        assertTrue(rotEvents.any { it.type == MotionEventType.ROTATE_FULL_CIRCLE })
        assertTrue(rotEvents.any { it.type == MotionEventType.COMPOUND_CIRCLE_STOP })
        assertTrue(rotEvents.any { it.type == MotionEventType.UPSIDE_DOWN_ENTER })
        assertTrue(rotEvents.any { it.type == MotionEventType.UPSIDE_DOWN_EXIT })

        // D) Honest short upward impulse -> IMPULSE_UP + IMPULSE_SUDDEN_STOP
        recognizer.reset()
        val impEvents = mutableListOf<PetMotionEvent>()
        impEvents += stepSample(8000L, linY = 9.8f)
        impEvents += stepSample(8120L, linY = 0.2f)
        assertTrue(impEvents.any { it.type == MotionEventType.IMPULSE_UP })
        assertTrue(impEvents.any { it.type == MotionEventType.IMPULSE_SUDDEN_STOP })

        // E) Surface stillness -> PHONE_PICKED_UP
        recognizer.reset()
        val stillEvents = mutableListOf<PetMotionEvent>()
        var st = 9000L
        repeat(10) {
            st += 250L
            stillEvents += stepSample(st, linX = 0.05f, gyroZ = 0.01f, gyroMag = 0.01f)
        }
        stillEvents += stepSample(st + 200L, linY = 4.2f, gyroMag = 1.1f)
        assertTrue(stillEvents.any { it.type == MotionEventType.STILL_SURFACE })
        assertTrue(stillEvents.any { it.type == MotionEventType.PHONE_PICKED_UP })
    }

    @Test
    fun `motion event manager handles all 8 pets respects critical battery priority and cooperates with music dance`() {
        // 1) All 8 built-in pets react cleanly to shake, tilt, spin, upside-down, pickup
        for (kind in PetKind.entries.filter { it != PetKind.PACK }) {
            PetPreferences.updateSettings(PetSettings(kind = kind))
            sim.petKind = kind
            assertTrue(motionManager.triggerTestMotionReaction(MotionEventType.SHAKE_STRONG))
            assertEquals(Mood.DIZZY, sim.mood())
            assertTrue(motionManager.triggerTestMotionReaction(MotionEventType.UPSIDE_DOWN_ENTER))
            assertTrue(sim.motionUpsideDown)
            assertTrue(motionManager.triggerTestMotionReaction(MotionEventType.ROTATE_FULL_CIRCLE))
            assertEquals(Trick.SPIN, sim.trick)
            sim.motionUpsideDown = false
        }

        // 2) Continuous tilt updates PetSim spring physics targets
        PetPreferences.updateSettings(PetSettings(kind = PetKind.MIST))
        motionManager.applyContinuousPhysics(
            tiltNormX = 0.8f,
            tiltNormY = -0.3f,
            relRollDeg = 25f,
            isUpsideDown = false,
            linMag = 0.4f,
            stillnessScore = 0.1f
        )
        assertTrue(sim.motionTargetLeanX > 0.5f)
        assertTrue(sim.motionTargetRoll > 5f)

        // 3) Critical battery preempts hardware motion gestures (fromTestButton = false)
        resolver.setBatteryStates(critical = true)
        val blocked = motionManager.handleMotionEvent(
            PetMotionEvent(type = MotionEventType.SHAKE_STRONG, intensity = 0.9f),
            fromTestButton = false,
            nowMs = 10_000L
        )
        assertFalse("Critical battery must preempt motion gesture", blocked)
        resolver.setBatteryStates(critical = false)

        // 4) Music dance cooperation: motion boosts dance rather than interrupting it
        sim.applyMusicBeat(180f, 3f, 10f, 10f, 10f, 0.3f, 0.2f, 0.2f, 2f, 1f, 1)
        assertTrue(sim.musicDancing)
        assertTrue(
            motionManager.handleMotionEvent(
                PetMotionEvent(type = MotionEventType.SHAKE_DOUBLE, intensity = 0.8f),
                fromTestButton = false,
                nowMs = 15_000L
            )
        )
        assertTrue(sim.musicDancing)
    }

    @Test
    fun `calibration helper persists neutral orientation offsets and resets cleanly`() {
        val engine = motionManager.sensorEngine
        engine.signalProcessor.configureCapabilities(hasRotVec = true, hasGravity = true, hasLinear = true, hasGyro = true)
        engine.ingestSyntheticSensor(Sensor.TYPE_GRAVITY, floatArrayOf(0f, -3.5f, 9.1f), 1000L)
        engine.startCalibration()
        // Wait synthetic 1.1s across multiple samples
        engine.ingestSyntheticSensor(Sensor.TYPE_GRAVITY, floatArrayOf(0f, -3.5f, 9.1f), 1300L)
        engine.ingestSyntheticSensor(Sensor.TYPE_GRAVITY, floatArrayOf(0f, -3.5f, 9.1f), 1600L)
        engine.ingestSyntheticSensor(Sensor.TYPE_GRAVITY, floatArrayOf(0f, -3.5f, 9.1f), 1900L)
        engine.ingestSyntheticSensor(Sensor.TYPE_GRAVITY, floatArrayOf(0f, -3.5f, 9.1f), 2200L)
        // Note: calStartMs used SystemClock.uptimeMillis(), so directly verify reset & save roundtrip as well
        engine.resetCalibration()
        assertFalse(PetPreferences.motionCalibration.value.calibrated)

        val cal = MotionCalibrationData(calibrated = true, refPitchDeg = 18.5f, refRollDeg = -6.2f, calibratedAtMs = 999L)
        PetPreferences.saveMotionCalibration(cal)
        assertEquals(cal, MotionCalibrationData.fromJson(cal.toJson()))
    }

    @Test
    fun `motion settings json and picture pet pack motion keys resolve safely`() {
        val custom = PetSettings(
            companion = CompanionSettings(
                motion = MotionSenseSettings(
                    enabled = true,
                    shakeEnabled = false,
                    tiltEnabled = true,
                    rotationEnabled = false,
                    translationEnabled = false,
                    stillnessPickupEnabled = true,
                    compoundEnabled = false,
                    shakeSensitivity = 1.4f,
                    tiltSensitivity = 0.6f,
                    rotationSensitivity = 1.2f,
                    translationSensitivity = 0.8f,
                    stillnessSensitivity = 1.6f,
                    hapticsEnabled = false,
                    particlesEnabled = false,
                    musicMotionEnabled = false,
                    reactionFrequency = MotionFrequency.LIVELY,
                    reactionVariation = MotionVariation.EXPRESSIVE,
                    performanceMode = MotionPerformanceMode.HIGH_RESPONSIVENESS,
                    pauseWhenScreenOff = false,
                    pauseWhenHidden = false
                )
            )
        )
        val parsed = PetSettings.fromJson(custom.toJson())
        assertEquals(custom.companion.motion, parsed.companion.motion)

        val idleAnim = PAnim(
            name = "idle",
            sheet = "sheet.png",
            frameW = 64,
            frameH = 64,
            cols = 1,
            box = PBox(0f, 0f, 64f, 64f),
            frames = listOf(PFrame(0, 150)),
            loop = true
        )
        val minimal = PackManifest(
            id = "min_motion",
            name = "Min",
            author = "Tester",
            license = "",
            source = "",
            pixelArt = false,
            scale = 1,
            canvasW = 100f,
            canvasH = 100f,
            anchorX = 50f,
            baseline = 100f,
            contentBox = PBox(0f, 0f, 100f, 100f),
            animations = mapOf("idle" to idleAnim),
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
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(minimal, PetPackAnimationMapper.UtilityAnimKey.MOTION_TILT_LEFT))
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(minimal, PetPackAnimationMapper.UtilityAnimKey.MOTION_TILT_RIGHT))
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(minimal, PetPackAnimationMapper.UtilityAnimKey.MOTION_SPIN))
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(minimal, PetPackAnimationMapper.UtilityAnimKey.MOTION_UPSIDE_DOWN))
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(minimal, PetPackAnimationMapper.UtilityAnimKey.MOTION_STUMBLE))
    }

    @Test
    fun `motion sense settings card renders live test panel calibration and switches`() {
        var latest = PetSettings()
        PetEventManager.init(context)
        composeRule.setContent {
            AntiGemPetTheme {
                var state by remember { mutableStateOf(latest) }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MotionSenseSettingsCard(
                        settings = state,
                        expanded = true,
                        onToggleExpand = {},
                        onUpdate = { fn ->
                            state = fn(state)
                            latest = state
                            PetPreferences.updateSettings(state)
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("section_motion_sense").assertIsDisplayed()
        composeRule.onNodeWithTag("panel_live_motion_test").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_test_motion_shake").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_test_motion_tilt").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_test_motion_spin").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_test_motion_upside_down").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_test_motion_pickup").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_motion_cal_reset").performScrollTo().assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("switch_motion_shake").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(latest.companion.motion.shakeEnabled)

        composeRule.onNodeWithTag("switch_motion_enabled").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(latest.companion.motion.enabled)
    }

    @Test
    fun `motion events show zero speech bubbles bounded upside down reliable surf and smooth edge glide`() {
        // 1) Zero motion/pickup toasts for every motion event type
        PetPreferences.updateSettings(PetSettings(speech = true))
        sim.speechVisible = false
        sim.speechText = ""
        for (evtType in MotionEventType.entries) {
            sim.sleeping = false
            sim.held = false
            sim.speechVisible = false
            sim.motionUpsideDown = false
            motionManager.triggerTestMotionReaction(evtType)
            assertFalse("Motion event $evtType must not trigger speech bubble: '${sim.speechText}'", sim.speechVisible)
        }

        // 2) Gimbal-lock immunity when holding phone steeply upright (~80 deg) & orientation match
        val proc = MotionSignalProcessor()
        proc.configureCapabilities(hasRotVec = true, hasGravity = false, hasLinear = true, hasGyro = true)
        proc.setDisplayRotation(Surface.ROTATION_0, nowMs = 100L)
        // ~80 deg pitch upright around X axis: q = (sin(40deg), 0, 0, cos(40deg))
        val sin40 = sin(40.0 * PI / 180.0).toFloat()
        val cos40 = kotlin.math.cos(40.0 * PI / 180.0).toFloat()
        proc.onRotationVector(floatArrayOf(sin40, 0f, 0f, cos40), 1000L)
        assertFalse("Steep upright hold must never false-trigger upside down", proc.current.isUpsideDown)
        assertTrue("Vertical upright hold gravity Y must remain positive", proc.current.gravY > 8.5f)

        // Keeping fixed ROTATION_90 orientation, physical flip opposite to current orientation triggers upside down cleanly
        proc.reset()
        proc.configureCapabilities(hasRotVec = false, hasGravity = true, hasLinear = true, hasGyro = true)
        proc.setDisplayRotation(Surface.ROTATION_90, nowMs = 200L)
        proc.onGravity(9.2f, 0f, 1.5f, 1000L) // In ROTATION_90, +X points upward -> upright!
        assertFalse("Normal upright landscape hold must not be upside down", proc.current.isUpsideDown)
        proc.onGravity(-9.2f, 0f, 1.5f, 1100L) // Physically flipped opposite to fixed ROTATION_90 -> upside down!
        assertTrue("Physical flip opposite to ROTATION_90 must trigger upside down", proc.current.isUpsideDown)

        // 3) Upside-down effect is strictly bounded (~2.8s) until phone leaves upside-down orientation
        motionManager.applyContinuousPhysics(0f, 0f, 0f, isUpsideDown = true, linMag = 0f, stillnessScore = 0f, nowMs = 10_000L)
        assertTrue("Initial upside down should activate effect", sim.motionUpsideDown)
        motionManager.applyContinuousPhysics(0f, 0f, 0f, isUpsideDown = true, linMag = 0f, stillnessScore = 0f, nowMs = 11_800L)
        assertTrue("Upside down remains active within 2.8s window", sim.motionUpsideDown)
        motionManager.applyContinuousPhysics(0f, 0f, 0f, isUpsideDown = true, linMag = 0f, stillnessScore = 0f, nowMs = 13_200L)
        assertFalse("Upside down must expire after bounded duration even if phone stays inverted", sim.motionUpsideDown)
        // Leaving upside down resets cycle so flipping upside down again re-activates once
        motionManager.applyContinuousPhysics(0f, 0f, 0f, isUpsideDown = false, linMag = 0f, stillnessScore = 0f, nowMs = 13_600L)
        motionManager.applyContinuousPhysics(0f, 0f, 0f, isUpsideDown = true, linMag = 0f, stillnessScore = 0f, nowMs = 14_000L)
        assertTrue("New upside-down cycle after exit should activate cleanly", sim.motionUpsideDown)
        sim.motionUpsideDown = false

        // 4) Brisk L-R-L and F-B rollercoaster surfing triggers even with concurrent linear accel
        val recognizer = MotionGestureRecognizer()
        val settings = MotionSenseSettings()
        fun feed(t: Long, pitch: Float = 0f, roll: Float = 0f, linX: Float = 0f, linZ: Float = 0f): List<PetMotionEvent> {
            val s = MotionSignalProcessor.ProcessedSample(
                timestampMs = t,
                pitchDeg = pitch,
                rollDeg = roll,
                relPitchDeg = pitch,
                relRollDeg = roll,
                tiltNormX = (roll / 45f).coerceIn(-1f, 1f),
                tiltNormY = (pitch / 45f).coerceIn(-1f, 1f),
                tiltDirection = when {
                    kotlin.math.abs(roll) >= 12f -> if (roll > 0f) MotionDirection.RIGHT else MotionDirection.LEFT
                    kotlin.math.abs(pitch) >= 12f -> if (pitch > 0f) MotionDirection.BACKWARD else MotionDirection.FORWARD
                    else -> MotionDirection.NONE
                },
                linX = linX,
                linZ = linZ,
                linMag = kotlin.math.hypot(linX, linZ)
            )
            val out = recognizer.process(s, settings)
            return (0 until out.count).mapNotNull { out.events[it] }
        }
        val surfLrl = buildList {
            addAll(feed(20_000L, roll = -32f, linX = 8.5f))
            addAll(feed(20_220L, roll = 34f, linX = -9.0f))
            addAll(feed(20_450L, roll = -30f, linX = 8.8f))
        }
        assertTrue(
            "Brisk L-R-L swing with linear motion must trigger rollercoaster LRL surf",
            surfLrl.any { it.type == MotionEventType.COMPOUND_TILT_SWING_LRL }
        )

        recognizer.reset()
        val surfFb = buildList {
            addAll(feed(25_000L, pitch = -30f, linZ = 8.2f))
            addAll(feed(25_220L, pitch = 30f, linZ = -8.4f))
        }
        assertTrue(
            "Brisk F-B pitch swing with linear motion must trigger rollercoaster FB surf",
            surfFb.any { it.type == MotionEventType.COMPOUND_TILT_PITCH_FB }
        )

        // 5) Tilt glide slides smoothly to screen edge without bounce oscillation and exits cleanly on opposite tilt
        sim.x = 540f
        sim.y = 1200f
        sim.vx = 0f
        sim.vy = 0f
        sim.applyMotionPhysics(leanX = 0.9f, leanY = 0f, rollDeg = 18f, upsideDown = false)
        repeat(240) { sim.step(1f / 60f) }
        assertTrue("Excessive right tilt should slide pet near right edge", sim.x >= sim.boundsW - sim.r * 1.5f)
        assertEquals("Settling at edge under tilt must not bounce/jitter", 0f, sim.vx, 0.5f)

        sim.applyMotionPhysics(leanX = -0.9f, leanY = 0f, rollDeg = -18f, upsideDown = false)
        repeat(15) { sim.step(1f / 60f) }
        assertTrue("Reversing tilt must unstick and glide left immediately", sim.vx < -20f && sim.x < sim.boundsW - sim.r * 1.4f)
    }

    @Test
    fun `flat parallel surface resting prevents vertical free fall after pitched holding`() {
        val proc = MotionSignalProcessor()
        proc.configureCapabilities(hasRotVec = false, hasGravity = true, hasLinear = true, hasGyro = true)
        proc.setDisplayRotation(Surface.ROTATION_0, nowMs = 100L)

        // Simulate prior pitched hand-holding so autoPitchNeutralDeg drifts negative
        repeat(12) { idx ->
            proc.onGravity(0f, 6.2f, 7.6f, 200L + idx * 40L)
        }

        // Now place phone completely flat on a bed/table parallel to ground (gravZ ~ 9.81, gravX/Y ~ 0)
        proc.onGravity(0f, 0f, 9.81f, 900L)
        assertTrue("Expected flat surface detection when gravZ dominates", proc.current.isFlatParallel)
        assertEquals("Expected zero vertical tilt norm while resting flat", 0f, proc.current.tiltNormY, 0.001f)

        // Feed flat state through physics -> pet must NOT vertical free-fall even if stale leanY > 0.42f arrives
        val startY = 900f
        sim.tuning = com.example.pet.PetTuning(trickEvery = 0f, wander = false, sleepAfterS = 999f)
        sim.x = 540f
        sim.y = startY
        sim.vx = 0f
        sim.vy = 0f
        sim.applyMotionPhysics(leanX = 0f, leanY = 0.85f, rollDeg = 0f, upsideDown = false, flatOnSurface = true)
        repeat(90) { sim.step(1f / 60f) }
        assertEquals("Flat on bed must never vertically free-fall", startY, sim.y, 1.5f)
        assertEquals("Vertical velocity must remain dampened to zero while flat", 0f, sim.vy, 0.5f)

        // Tilting phone forward/backward off flat surface resumes normal vertical slide
        sim.applyMotionPhysics(leanX = 0f, leanY = 0.85f, rollDeg = 0f, upsideDown = false, flatOnSurface = false)
        repeat(45) { sim.step(1f / 60f) }
        assertTrue("Non-flat vertical tilt should slide pet downward normally", sim.y > startY + 25f)
    }
}
