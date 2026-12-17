/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.motion

import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Pure-Kotlin, zero-allocation sensor fusion & coordinate normalizer.
 *
 * Supports full hardware fusion (`ROTATION_VECTOR` + `GYROSCOPE` + `LINEAR_ACCELERATION` + `GRAVITY`)
 * as well as graceful accelerometer-only fallback using complementary low-pass/high-pass separation.
 */
class MotionSignalProcessor {

    data class ProcessedSample(
        var timestampMs: Long = 0L,
        var pitchDeg: Float = 0f,
        var rollDeg: Float = 0f,
        var yawDeg: Float = 0f,
        var relPitchDeg: Float = 0f,
        var relRollDeg: Float = 0f,
        var tiltNormX: Float = 0f, // -1 (left) .. +1 (right)
        var tiltNormY: Float = 0f, // -1 (forward/down) .. +1 (back/up)
        var tiltDirection: MotionDirection = MotionDirection.NONE,
        var isUpsideDown: Boolean = false,
        var gravX: Float = 0f,
        var gravY: Float = 0f,
        var gravZ: Float = 9.81f,
        var linX: Float = 0f,
        var linY: Float = 0f,
        var linZ: Float = 0f,
        var linMag: Float = 0f,
        var gyroX: Float = 0f,
        var gyroY: Float = 0f,
        var gyroZ: Float = 0f,
        var gyroMag: Float = 0f,
        var rotationSuppressed: Boolean = false,
        var isFlatParallel: Boolean = false
    )

    val current = ProcessedSample()

    private var displayRotation: Int = Surface.ROTATION_0
    private var rotationSuppressUntilMs: Long = 0L
    private var calibration = MotionCalibrationData()

    // Pre-allocated matrices for rotation vector conversion (zero per-event alloc)
    private val rotMatrix = FloatArray(9)
    private val remapMatrix = FloatArray(9)
    private val orientRad = FloatArray(3)

    // Pre-allocated low-pass gravity estimate for devices missing TYPE_GRAVITY / TYPE_LINEAR_ACCELERATION
    private var lpGx = 0f
    private var lpGy = 0f
    private var lpGz = 9.81f
    private var hasGravInit = false

    private var hasHardwareRotationVec = false
    private var hasHardwareGravity = false
    private var hasHardwareLinear = false
    private var hasHardwareGyro = false

    private var prevRollForGyroFallback = 0f
    private var prevPitchForGyroFallback = 0f
    private var prevAngleTimestampMs = 0L
    private var autoPitchNeutralDeg = 0f
    private var hasAutoPitchNeutral = false

    fun configureCapabilities(
        hasRotVec: Boolean,
        hasGravity: Boolean,
        hasLinear: Boolean,
        hasGyro: Boolean
    ) {
        hasHardwareRotationVec = hasRotVec
        hasHardwareGravity = hasGravity
        hasHardwareLinear = hasLinear
        hasHardwareGyro = hasGyro
    }

    fun setDisplayRotation(rotation: Int, nowMs: Long = System.currentTimeMillis()) {
        if (rotation != displayRotation) {
            displayRotation = rotation
            rotationSuppressUntilMs = nowMs + ORIENTATION_GUARD_MS
            autoPitchNeutralDeg = 0f
            hasAutoPitchNeutral = false
        }
    }

    fun setCalibration(data: MotionCalibrationData) {
        calibration = data
        if (data.calibrated) {
            autoPitchNeutralDeg = 0f
            hasAutoPitchNeutral = false
        }
    }

    fun reset() {
        hasGravInit = false
        lpGx = 0f
        lpGy = 0f
        lpGz = 9.81f
        prevRollForGyroFallback = 0f
        prevPitchForGyroFallback = 0f
        prevAngleTimestampMs = 0L
        autoPitchNeutralDeg = 0f
        hasAutoPitchNeutral = false
        current.apply {
            timestampMs = 0L
            pitchDeg = 0f
            rollDeg = 0f
            yawDeg = 0f
            relPitchDeg = 0f
            relRollDeg = 0f
            tiltNormX = 0f
            tiltNormY = 0f
            tiltDirection = MotionDirection.NONE
            isUpsideDown = false
            gravX = 0f
            gravY = 0f
            gravZ = 9.81f
            linX = 0f
            linY = 0f
            linZ = 0f
            linMag = 0f
            gyroX = 0f
            gyroY = 0f
            gyroZ = 0f
            gyroMag = 0f
            rotationSuppressed = false
            isFlatParallel = false
        }
    }

    fun onRotationVector(values: FloatArray, timestampMs: Long) {
        if (values.size < 3) return
        SensorManager.getRotationMatrixFromVector(rotMatrix, values)
        val (axisX, axisY) = when (displayRotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        SensorManager.remapCoordinateSystem(rotMatrix, axisX, axisY, remapMatrix)
        SensorManager.getOrientation(remapMatrix, orientRad)

        // Row 2 of remapMatrix is world +Z ("up") in current screen coordinates: gimbal-lock-free roll & pitch
        val gx = remapMatrix[6] * 9.81f
        val gy = remapMatrix[7] * 9.81f
        val gz = remapMatrix[8] * 9.81f
        if (!hasHardwareGravity) {
            current.gravX = gx
            current.gravY = gy
            current.gravZ = gz
            lpGx = gx
            lpGy = gy
            lpGz = gz
            hasGravInit = true
        }
        current.yawDeg = (orientRad[0] * RAD_TO_DEG)
        deriveAnglesFromGravity(gx, gy, gz, timestampMs)
        updateNormalizedTilt(timestampMs)
    }

    fun onGravity(gx: Float, gy: Float, gz: Float, timestampMs: Long) {
        val rx = remapX(gx, gy)
        val ry = remapY(gx, gy)
        current.gravX = rx
        current.gravY = ry
        current.gravZ = gz
        lpGx = rx
        lpGy = ry
        lpGz = gz
        hasGravInit = true
        if (!hasHardwareRotationVec) {
            deriveAnglesFromGravity(rx, ry, gz, timestampMs)
        }
        updateNormalizedTilt(timestampMs)
    }

    fun onLinearAcceleration(lx: Float, ly: Float, lz: Float, timestampMs: Long) {
        val rx = remapX(lx, ly)
        val ry = remapY(lx, ly)
        current.linX = rx
        current.linY = ry
        current.linZ = lz
        current.linMag = sqrt(rx * rx + ry * ry + lz * lz)
        current.timestampMs = timestampMs
        current.rotationSuppressed = timestampMs < rotationSuppressUntilMs
    }

    fun onGyroscope(gx: Float, gy: Float, gz: Float, timestampMs: Long) {
        val rx = remapX(gx, gy)
        val ry = remapY(gx, gy)
        current.gyroX = rx
        current.gyroY = ry
        current.gyroZ = gz
        current.gyroMag = sqrt(rx * rx + ry * ry + gz * gz)
        current.timestampMs = timestampMs
        current.rotationSuppressed = timestampMs < rotationSuppressUntilMs
    }

    /** Raw accelerometer entry point — handles full accel-only fallback cleanly when needed. */
    fun onAccelerometer(ax: Float, ay: Float, az: Float, timestampMs: Long) {
        val rx = remapX(ax, ay)
        val ry = remapY(ax, ay)
        if (!hasGravInit) {
            lpGx = rx
            lpGy = ry
            lpGz = az
            hasGravInit = true
        } else if (!hasHardwareGravity) {
            lpGx = GRAV_ALPHA * lpGx + (1f - GRAV_ALPHA) * rx
            lpGy = GRAV_ALPHA * lpGy + (1f - GRAV_ALPHA) * ry
            lpGz = GRAV_ALPHA * lpGz + (1f - GRAV_ALPHA) * az
        }

        if (!hasHardwareGravity) {
            current.gravX = lpGx
            current.gravY = lpGy
            current.gravZ = lpGz
        }
        if (!hasHardwareLinear) {
            val lx = rx - lpGx
            val ly = ry - lpGy
            val lz = az - lpGz
            current.linX = lx
            current.linY = ly
            current.linZ = lz
            current.linMag = sqrt(lx * lx + ly * ly + lz * lz)
        }
        if (!hasHardwareRotationVec && !hasHardwareGravity) {
            deriveAnglesFromGravity(lpGx, lpGy, lpGz, timestampMs)
        }
        if (!hasHardwareGyro) {
            estimateGyroFromTiltDelta(timestampMs)
        }
        updateNormalizedTilt(timestampMs)
    }

    private fun deriveAnglesFromGravity(gx: Float, gy: Float, gz: Float, timestampMs: Long) {
        val norm = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(0.01f)
        val nx = gx / norm
        val ny = gy / norm
        val nz = gz / norm
        // Positive roll = screen tilted right (gx < 0 because accelerometer/world+Z points left-up when tilted right)
        current.rollDeg = (atan2(-nx, sqrt(ny * ny + nz * nz)) * RAD_TO_DEG).coerceIn(-179f, 179f)
        current.pitchDeg = (atan2(ny, sqrt(nx * nx + nz * nz)) * RAD_TO_DEG).coerceIn(-89f, 89f)
        current.timestampMs = timestampMs
    }

    private fun estimateGyroFromTiltDelta(timestampMs: Long) {
        if (prevAngleTimestampMs > 0L && timestampMs > prevAngleTimestampMs) {
            val dt = ((timestampMs - prevAngleTimestampMs) / 1000f).coerceIn(0.004f, 0.2f)
            val dRoll = ((current.rollDeg - prevRollForGyroFallback) * DEG_TO_RAD) / dt
            val dPitch = ((current.pitchDeg - prevPitchForGyroFallback) * DEG_TO_RAD) / dt
            current.gyroY = dRoll
            current.gyroX = dPitch
            current.gyroZ = (dRoll * 0.4f)
            current.gyroMag = sqrt(dRoll * dRoll + dPitch * dPitch)
        }
        prevRollForGyroFallback = current.rollDeg
        prevPitchForGyroFallback = current.pitchDeg
        prevAngleTimestampMs = timestampMs
    }

    private fun updateNormalizedTilt(timestampMs: Long) {
        current.timestampMs = timestampMs
        current.rotationSuppressed = timestampMs < rotationSuppressUntilMs

        val upsideByGravity = current.gravY < -6.8f
        current.isUpsideDown = upsideByGravity

        val gravHoriz = sqrt(current.gravX * current.gravX + current.gravY * current.gravY)
        val flatOnGround = abs(current.gravZ) >= 7.8f &&
            gravHoriz <= 4.5f &&
            !upsideByGravity
        current.isFlatParallel = flatOnGround

        if (calibration.calibrated) {
            autoPitchNeutralDeg = 0f
            hasAutoPitchNeutral = false
        } else if (flatOnGround && current.gyroMag < 0.35f && current.linMag < 0.6f) {
            autoPitchNeutralDeg *= 0.85f
            if (abs(autoPitchNeutralDeg) < 1.0f) {
                autoPitchNeutralDeg = 0f
                hasAutoPitchNeutral = false
            }
        } else if (!flatOnGround &&
            !current.rotationSuppressed &&
            current.gravY > -5.0f
        ) {
            // Snap immediately on first upright/angled sample so pet never falls to bottom edge while held facing user.
            if (!hasAutoPitchNeutral) {
                autoPitchNeutralDeg = current.pitchDeg.coerceIn(-75f, 85f)
                hasAutoPitchNeutral = true
            } else if (current.gyroMag < 0.30f && current.linMag < 0.55f) {
                autoPitchNeutralDeg = (autoPitchNeutralDeg + (current.pitchDeg - autoPitchNeutralDeg) * 0.04f)
                    .coerceIn(-75f, 85f)
            }
        }

        val refRoll = if (calibration.calibrated) calibration.refRollDeg else 0f
        val refPitch = if (calibration.calibrated) calibration.refPitchDeg else autoPitchNeutralDeg
        val relRoll = wrapDeg(current.rollDeg - refRoll)
        val relPitch = (current.pitchDeg - refPitch).coerceIn(-90f, 90f)
        current.relRollDeg = relRoll
        current.relPitchDeg = relPitch

        // Deadzone of ~4 deg to kill resting sensor jitter
        val effRoll = if (abs(relRoll) < DEADZONE_DEG) 0f else relRoll
        val effPitch = if (flatOnGround || abs(relPitch) < DEADZONE_DEG) 0f else relPitch

        // Clamp tilt physics to +-48 degrees for responsive natural lean; never free-fall vertically while flat
        val nx = (effRoll / 48f).coerceIn(-1f, 1f)
        val ny = if (flatOnGround) 0f else (effPitch / 48f).coerceIn(-1f, 1f)
        current.tiltNormX = nx
        current.tiltNormY = ny

        current.tiltDirection = when {
            upsideByGravity -> MotionDirection.UPSIDE_DOWN
            abs(effRoll) < 10f && abs(effPitch) < 10f -> MotionDirection.NONE
            abs(effRoll) >= abs(effPitch) -> if (effRoll > 0f) MotionDirection.RIGHT else MotionDirection.LEFT
            else -> if (effPitch > 0f) MotionDirection.BACKWARD else MotionDirection.FORWARD
        }
    }

    private fun remapX(x: Float, y: Float): Float = when (displayRotation) {
        Surface.ROTATION_90 -> y
        Surface.ROTATION_180 -> -x
        Surface.ROTATION_270 -> -y
        else -> x
    }

    private fun remapY(x: Float, y: Float): Float = when (displayRotation) {
        Surface.ROTATION_90 -> -x
        Surface.ROTATION_180 -> -y
        Surface.ROTATION_270 -> x
        else -> y
    }

    private fun wrapDeg(d: Float): Float {
        var x = d
        while (x > 180f) x -= 360f
        while (x < -180f) x += 360f
        return x
    }

    private companion object {
        const val RAD_TO_DEG = (180.0 / PI).toFloat()
        const val DEG_TO_RAD = (PI / 180.0).toFloat()
        const val GRAV_ALPHA = 0.82f
        const val DEADZONE_DEG = 4.0f
        const val ORIENTATION_GUARD_MS = 380L
    }
}
