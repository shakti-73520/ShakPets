/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import com.example.data.PetPreferences
import com.example.pet.PetPower
import com.example.pet.PetSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Hardware sensor lifecycle and thread coordinator for Pet Motion Sense 2.0.
 *
 * Uses Android's built-in `SensorManager` on a background [HandlerThread] with zero extra
 * manifest permissions, unregisters immediately when screen-off or hidden (respecting
 * battery settings), and emits strictly real hardware telemetry without fake simulations.
 */
class MotionSensorEngine(
    context: Context,
    private val onProcessedFrame: (
        sample: MotionSignalProcessor.ProcessedSample,
        recognizerOut: MotionGestureRecognizer.Output
    ) -> Unit
) {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val displayManager = runCatching {
        appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    }.getOrNull()
    private val mainHandler = Handler(Looper.getMainLooper())

    val signalProcessor = MotionSignalProcessor()
    val recognizer = MotionGestureRecognizer()

    private val availability: SensorAvailabilityReport
    private val rotVecSensor: Sensor?
    private val gyroSensor: Sensor?
    private val gravSensor: Sensor?
    private val linearSensor: Sensor?
    private val accelSensor: Sensor?

    private var sensorThread: HandlerThread? = null
    private var sensorHandler: Handler? = null
    private var displayListenerRegistered = false

    @Volatile
    private var registered = false
    @Volatile
    private var activeSamplingPeriodUs = SensorManager.SENSOR_DELAY_UI
    @Volatile
    private var overlayActive = false
    @Volatile
    private var screenOn = true
    @Volatile
    private var liveTelemetryListeners = 0
    @Volatile
    private var calibrating = false

    private var calStartMs = 0L
    private var calSumPitch = 0f
    private var calSumRoll = 0f
    private var calSamples = 0
    private var lastTelemetryEmitMs = 0L

    private val _telemetry = MutableStateFlow(LiveSensorTelemetry())
    val telemetry: StateFlow<LiveSensorTelemetry> = _telemetry.asStateFlow()

    init {
        val rot = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val rawRotVec = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val gameRotVec = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        val gyro = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val grav = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val lin = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val acc = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        rotVecSensor = rot
        gyroSensor = gyro
        gravSensor = grav
        linearSensor = lin
        accelSensor = acc

        availability = SensorAvailabilityReport(
            hasRotationVector = rawRotVec != null,
            hasGameRotationVector = gameRotVec != null,
            hasGyroscope = gyro != null,
            hasGravity = grav != null,
            hasLinearAccel = lin != null,
            hasAccelerometer = acc != null
        )

        signalProcessor.configureCapabilities(
            hasRotVec = (rot != null),
            hasGravity = (grav != null),
            hasLinear = (lin != null),
            hasGyro = (gyro != null)
        )
        signalProcessor.setCalibration(PetPreferences.motionCalibration.value)

        _telemetry.value = LiveSensorTelemetry(
            availability = availability,
            calibrated = PetPreferences.motionCalibration.value.calibrated,
            statusNote = if (availability.hasAnyMotionSensor) "Ready" else "No motion sensors available on this device"
        )
    }

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val ts = SystemClock.uptimeMillis()
            val v = event.values
            when (event.sensor.type) {
                Sensor.TYPE_GAME_ROTATION_VECTOR,
                Sensor.TYPE_ROTATION_VECTOR -> signalProcessor.onRotationVector(v, ts)
                Sensor.TYPE_GRAVITY -> if (v.size >= 3) signalProcessor.onGravity(v[0], v[1], v[2], ts)
                Sensor.TYPE_LINEAR_ACCELERATION -> if (v.size >= 3) signalProcessor.onLinearAcceleration(v[0], v[1], v[2], ts)
                Sensor.TYPE_GYROSCOPE -> if (v.size >= 3) signalProcessor.onGyroscope(v[0], v[1], v[2], ts)
                Sensor.TYPE_ACCELEROMETER -> if (v.size >= 3) signalProcessor.onAccelerometer(v[0], v[1], v[2], ts)
                else -> return
            }
            dispatchSampleAfterIngest(ts)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                signalProcessor.setDisplayRotation(currentDisplayRotation(), SystemClock.uptimeMillis())
            }
        }
    }

    private fun currentDisplayRotation(): Int = runCatching {
        val fromDm = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
        if (fromDm != null) return@runCatching fromDm
        @Suppress("DEPRECATION")
        (appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation
    }.getOrNull() ?: Surface.ROTATION_0

    /** Also used by Robolectric unit tests to feed deterministic real sensor vectors cleanly. */
    internal fun ingestSyntheticSensor(sensorType: Int, values: FloatArray, timestampMs: Long) {
        when (sensorType) {
            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR -> signalProcessor.onRotationVector(values, timestampMs)
            Sensor.TYPE_GRAVITY -> if (values.size >= 3) signalProcessor.onGravity(values[0], values[1], values[2], timestampMs)
            Sensor.TYPE_LINEAR_ACCELERATION -> if (values.size >= 3) signalProcessor.onLinearAcceleration(values[0], values[1], values[2], timestampMs)
            Sensor.TYPE_GYROSCOPE -> if (values.size >= 3) signalProcessor.onGyroscope(values[0], values[1], values[2], timestampMs)
            Sensor.TYPE_ACCELEROMETER -> if (values.size >= 3) signalProcessor.onAccelerometer(values[0], values[1], values[2], timestampMs)
        }
        dispatchSampleAfterIngest(timestampMs)
    }

    private fun dispatchSampleAfterIngest(nowMs: Long) {
        val sample = signalProcessor.current
        if (calibrating) {
            stepCalibration(sample, nowMs)
        }
        val settings = PetPreferences.settings.value
        val out = recognizer.process(sample, settings.companion.motion)
        onProcessedFrame(sample, out)

        if (liveTelemetryListeners > 0 && (nowMs - lastTelemetryEmitMs >= 75L || out.count > 0 || calibrating)) {
            lastTelemetryEmitMs = nowMs
            val latestGesture = if (out.count > 0) out.events[out.count - 1] else _telemetry.value.lastGesture
            publishTelemetry(sample, out, latestGesture)
        }
    }

    fun getAvailability(): SensorAvailabilityReport = availability

    fun isRegistered(): Boolean = registered

    fun setOverlayActive(active: Boolean) {
        overlayActive = active
        syncRegistration()
    }

    fun setScreenOn(on: Boolean) {
        screenOn = on
        syncRegistration()
    }

    fun setLiveTelemetrySubscriberDelta(delta: Int) {
        liveTelemetryListeners = (liveTelemetryListeners + delta).coerceAtLeast(0)
        syncRegistration()
        if (liveTelemetryListeners > 0) {
            publishTelemetry(signalProcessor.current, recognizer.output, _telemetry.value.lastGesture)
        }
    }

    fun onDisplayRotationChanged(rotation: Int) {
        signalProcessor.setDisplayRotation(rotation, SystemClock.uptimeMillis())
    }

    fun onSettingsChanged() {
        signalProcessor.setCalibration(PetPreferences.motionCalibration.value)
        syncRegistration()
    }

    fun recordGestureTelemetry(event: PetMotionEvent) {
        _telemetry.value = _telemetry.value.copy(lastGesture = event)
    }

    fun startCalibration() {
        if (!availability.hasAnyMotionSensor) {
            _telemetry.value = _telemetry.value.copy(
                calibrating = false,
                statusNote = "Cannot calibrate: no hardware motion sensor detected"
            )
            return
        }
        calStartMs = SystemClock.uptimeMillis()
        calSumPitch = 0f
        calSumRoll = 0f
        calSamples = 0
        calibrating = true
        syncRegistration()
        _telemetry.value = _telemetry.value.copy(
            calibrating = true,
            statusNote = "Hold your phone naturally for 1 second..."
        )
    }

    fun resetCalibration() {
        val empty = MotionCalibrationData()
        PetPreferences.saveMotionCalibration(empty)
        signalProcessor.setCalibration(empty)
        _telemetry.value = _telemetry.value.copy(
            calibrated = false,
            statusNote = "Calibration reset to factory upright neutral"
        )
    }

    private fun stepCalibration(sample: MotionSignalProcessor.ProcessedSample, nowMs: Long) {
        calSumPitch += sample.pitchDeg
        calSumRoll += sample.rollDeg
        calSamples++
        val elapsed = nowMs - calStartMs
        if (elapsed >= 1050L && calSamples >= 5 || elapsed >= 1800L && calSamples >= 1) {
            calibrating = false
            val avgPitch = (calSumPitch / calSamples.coerceAtLeast(1)).coerceIn(-85f, 85f)
            val avgRoll = (calSumRoll / calSamples.coerceAtLeast(1)).coerceIn(-175f, 175f)
            val data = MotionCalibrationData(
                calibrated = true,
                refPitchDeg = avgPitch,
                refRollDeg = avgRoll,
                calibratedAtMs = System.currentTimeMillis()
            )
            PetPreferences.saveMotionCalibration(data)
            signalProcessor.setCalibration(data)
            syncRegistration()
            _telemetry.value = _telemetry.value.copy(
                calibrating = false,
                calibrated = true,
                statusNote = "Neutral calibrated (${avgPitch.toInt()}° pitch, ${avgRoll.toInt()}° roll)"
            )
        }
    }

    fun syncRegistration() {
        val settings = PetPreferences.settings.value
        val motion = settings.companion.motion
        val wantRun = if (!availability.hasAnyMotionSensor) {
            false
        } else if (calibrating) {
            true
        } else if (!motion.enabled) {
            false
        } else if (liveTelemetryListeners > 0) {
            true
        } else {
            val visibleOk = overlayActive || !motion.pauseWhenHidden
            val screenOk = screenOn || !motion.pauseWhenScreenOff
            visibleOk && screenOk
        }

        val targetUs = resolveSamplingPeriodUs(settings, motion)
        if (!wantRun) {
            if (registered) {
                unregisterAll()
            }
            publishIdleTelemetry(motion)
            return
        }

        if (!registered || abs(targetUs - activeSamplingPeriodUs) > 4000) {
            unregisterAll()
            registerSensors(targetUs)
        }
    }

    private fun resolveSamplingPeriodUs(settings: PetSettings, motion: MotionSenseSettings): Int {
        if (liveTelemetryListeners > 0 || calibrating) return 20_000
        val effectiveMode = if (motion.performanceMode == MotionPerformanceMode.AUTO) {
            when (settings.power) {
                PetPower.SAVER -> MotionPerformanceMode.BATTERY_EFFICIENT
                PetPower.BALANCED, null -> MotionPerformanceMode.BALANCED
                PetPower.LIVELY, PetPower.ALWAYS -> MotionPerformanceMode.HIGH_RESPONSIVENESS
            }
        } else {
            motion.performanceMode
        }
        return when (effectiveMode) {
            MotionPerformanceMode.BATTERY_EFFICIENT -> 66_666 // ~15 Hz
            MotionPerformanceMode.BALANCED, MotionPerformanceMode.AUTO -> 28_571 // ~35 Hz
            MotionPerformanceMode.HIGH_RESPONSIVENESS -> 16_666 // ~60 Hz
        }
    }

    private fun registerSensors(periodUs: Int) {
        val sm = sensorManager ?: return
        val thread = sensorThread ?: HandlerThread("AntiGemMotionThread").apply { start() }.also { sensorThread = it }
        val handler = sensorHandler ?: Handler(thread.looper).also { sensorHandler = it }

        activeSamplingPeriodUs = periodUs
        var count = 0

        rotVecSensor?.let {
            if (sm.registerListener(sensorListener, it, periodUs, handler)) count++
        }
        gyroSensor?.let {
            if (sm.registerListener(sensorListener, it, periodUs, handler)) count++
        }
        gravSensor?.let {
            if (sm.registerListener(sensorListener, it, periodUs, handler)) count++
        }
        linearSensor?.let {
            if (sm.registerListener(sensorListener, it, periodUs, handler)) count++
        }
        // Always register accelerometer when any derived sensor is absent so fallback is 100% seamless
        val needAccelFallback = rotVecSensor == null || gravSensor == null || linearSensor == null || gyroSensor == null
        if (needAccelFallback) {
            accelSensor?.let {
                if (sm.registerListener(sensorListener, it, periodUs, handler)) count++
            }
        }
        signalProcessor.setDisplayRotation(currentDisplayRotation(), SystemClock.uptimeMillis())
        if (!displayListenerRegistered) {
            runCatching {
                displayManager?.registerDisplayListener(displayListener, mainHandler)
                displayListenerRegistered = true
            }
        }
        registered = count > 0
        if (registered) {
            recognizer.reset()
        }
        publishTelemetry(signalProcessor.current, recognizer.output, _telemetry.value.lastGesture)
    }

    private fun unregisterAll() {
        runCatching { sensorManager?.unregisterListener(sensorListener) }
        if (displayListenerRegistered) {
            runCatching { displayManager?.unregisterDisplayListener(displayListener) }
            displayListenerRegistered = false
        }
        registered = false
    }

    fun destroy() {
        calibrating = false
        unregisterAll()
        sensorThread?.quitSafely()
        sensorThread = null
        sensorHandler = null
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun publishIdleTelemetry(motion: MotionSenseSettings) {
        val cal = PetPreferences.motionCalibration.value
        val note = when {
            !availability.hasAnyMotionSensor -> "No hardware motion sensors available"
            !motion.enabled -> "Motion Sense disabled"
            !screenOn && motion.pauseWhenScreenOff -> "Paused while screen is off"
            !overlayActive && motion.pauseWhenHidden -> "Paused while floating pet is hidden"
            else -> "Sensors idle"
        }
        _telemetry.value = _telemetry.value.copy(
            availability = availability,
            activeSampling = false,
            calibrating = false,
            calibrated = cal.calibrated,
            statusNote = note
        )
    }

    private fun publishTelemetry(
        sample: MotionSignalProcessor.ProcessedSample,
        out: MotionGestureRecognizer.Output,
        lastGesture: PetMotionEvent?
    ) {
        val cal = PetPreferences.motionCalibration.value
        val note = when {
            !availability.hasAnyMotionSensor -> "No motion sensors available on this device"
            calibrating -> "Hold your phone naturally for 1 second..."
            registered -> "Live hardware sampling active (${(1_000_000 / activeSamplingPeriodUs.coerceAtLeast(10_000))} Hz)"
            else -> "Ready"
        }
        _telemetry.value = LiveSensorTelemetry(
            availability = availability,
            activeSampling = registered,
            calibrating = calibrating,
            calibrated = cal.calibrated,
            pitchDeg = sample.relPitchDeg,
            rollDeg = sample.relRollDeg,
            tiltDirection = sample.tiltDirection,
            isUpsideDown = sample.isUpsideDown,
            shakeIntensity = out.shakeIntensity,
            linearAccelMagMs2 = sample.linMag,
            angularSpeedRadS = sample.gyroMag,
            stillnessScore = out.stillnessScore,
            lastGesture = lastGesture,
            statusNote = note
        )
    }
}
