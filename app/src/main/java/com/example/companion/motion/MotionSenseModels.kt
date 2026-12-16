/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.motion

import org.json.JSONObject

enum class MotionPerformanceMode(val id: String, val label: String, val subtitle: String) {
    BATTERY_EFFICIENT("battery", "Battery-efficient", "Lowest sampling (~15 Hz), sleeps when still"),
    BALANCED("balanced", "Balanced", "Smooth response (~35 Hz) with smart power gating"),
    HIGH_RESPONSIVENESS("high", "High responsiveness", "Game-rate sampling (~60 Hz) for crisp stunts"),
    AUTO("auto", "Auto (matches Power preset)", "Adapts to your Battery & Smoothness preset");

    companion object {
        fun of(id: String?): MotionPerformanceMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class MotionFrequency(val id: String, val label: String, val cooldownScale: Float) {
    RARE("rare", "Rare", 1.7f),
    NORMAL("normal", "Normal", 1.0f),
    LIVELY("lively", "Lively", 0.6f);

    companion object {
        fun of(id: String?): MotionFrequency = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class MotionVariation(val id: String, val label: String) {
    CALM("calm", "Calm"),
    PLAYFUL("playful", "Playful"),
    EXPRESSIVE("expressive", "Expressive");

    companion object {
        fun of(id: String?): MotionVariation = entries.firstOrNull { it.id == id } ?: PLAYFUL
    }
}

enum class MotionDirection {
    NONE,
    LEFT,
    RIGHT,
    FORWARD,
    BACKWARD,
    UP,
    DOWN,
    CLOCKWISE,
    COUNTERCLOCKWISE,
    HORIZONTAL,
    VERTICAL,
    IRREGULAR,
    UPSIDE_DOWN
}

enum class MotionEventType(val label: String, val isCompound: Boolean = false) {
    // Shake gestures
    SHAKE_GENTLE("Gentle Shake"),
    SHAKE_SINGLE("Single Shake"),
    SHAKE_DOUBLE("Double Shake"),
    SHAKE_TRIPLE("Triple Shake"),
    SHAKE_STRONG("Strong Shake"),
    SHAKE_CONTINUOUS("Continuous Shake"),
    SHAKE_HORIZONTAL("Horizontal Shake"),
    SHAKE_VERTICAL("Vertical Shake"),
    SHAKE_IRREGULAR("Irregular Shake"),

    // Tilt gestures
    TILT_LEFT("Tilt Left"),
    TILT_RIGHT("Tilt Right"),
    TILT_FORWARD("Tilt Forward"),
    TILT_BACKWARD("Tilt Backward"),
    TILT_GRADUAL("Gradual Tilt"),
    TILT_SUDDEN("Sudden Tilt"),
    TILT_SUSTAINED("Sustained Tilt"),
    TILT_ALTERNATING("Alternating Tilt"),

    // Rotation & Orientation
    ROTATE_CW("Rotate Clockwise"),
    ROTATE_CCW("Rotate Counter-Clockwise"),
    ROTATE_FULL_CIRCLE("Full Circular Turn"),
    ROTATE_HALF_TURN("Half Turn"),
    ROTATE_SLOW("Slow Rotation"),
    ROTATE_FAST("Fast Rotation"),
    UPSIDE_DOWN_ENTER("Upside Down"),
    UPSIDE_DOWN_EXIT("Back Upright"),

    // Short-duration Linear Acceleration Impulses (strictly honest physics, no fake spatial GPS)
    IMPULSE_LEFT("Quick Impulse Left"),
    IMPULSE_RIGHT("Quick Impulse Right"),
    IMPULSE_UP("Quick Lift Up"),
    IMPULSE_DOWN("Quick Drop Down"),
    IMPULSE_FORWARD("Quick Push Forward"),
    IMPULSE_BACKWARD("Quick Pull Back"),
    IMPULSE_SUDDEN_STOP("Sudden Stop"),
    IMPULSE_REPEATED("Repeated Impulse"),

    // Stillness & Pickup
    STILL_SURFACE("Surface Stillness"),
    STILL_HANDHELD("Handheld Stillness"),
    PHONE_PICKED_UP("Phone Picked Up"),

    // Compound Multi-Motion Gestures
    COMPOUND_SHAKE_ROTATE("Shake + Rotate", true),
    COMPOUND_TILT_SHAKE("Tilt + Shake", true),
    COMPOUND_DOUBLE_SHAKE_PAUSE("Double Shake + Pause", true),
    COMPOUND_CIRCLE_STOP("Circular Turn + Sudden Stop", true),
    COMPOUND_TILT_SWING_LRL("Tilt Left-Right-Left", true),
    COMPOUND_TILT_PITCH_FB("Tilt Forward-Back", true),
    COMPOUND_SHAKE_STILL("Shake then Hold Still", true),
    COMPOUND_PICKUP_ROTATE("Pickup + Gentle Rotate", true)
}

data class PetMotionEvent(
    val type: MotionEventType,
    val direction: MotionDirection = MotionDirection.NONE,
    val intensity: Float = 0.5f,
    val durationMs: Long = 0L,
    val confidence: Float = 0.85f,
    val timestampMs: Long = System.currentTimeMillis(),
    val pitchDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val angularSpeedRadS: Float = 0f
)

data class MotionCalibrationData(
    val calibrated: Boolean = false,
    val refPitchDeg: Float = 0f,
    val refRollDeg: Float = 0f,
    val calibratedAtMs: Long = 0L
) {
    fun toJson(): String = JSONObject().apply {
        put("cal", calibrated)
        put("pitch", refPitchDeg.toDouble())
        put("roll", refRollDeg.toDouble())
        put("at", calibratedAtMs)
    }.toString()

    companion object {
        fun fromJson(raw: String?): MotionCalibrationData {
            if (raw.isNullOrBlank()) return MotionCalibrationData()
            return runCatching {
                val o = JSONObject(raw)
                MotionCalibrationData(
                    calibrated = o.optBoolean("cal", false),
                    refPitchDeg = o.optDouble("pitch", 0.0).toFloat().coerceIn(-89f, 89f),
                    refRollDeg = o.optDouble("roll", 0.0).toFloat().coerceIn(-179f, 179f),
                    calibratedAtMs = o.optLong("at", 0L)
                )
            }.getOrDefault(MotionCalibrationData())
        }
    }
}

data class SensorAvailabilityReport(
    val hasRotationVector: Boolean = false,
    val hasGameRotationVector: Boolean = false,
    val hasGyroscope: Boolean = false,
    val hasGravity: Boolean = false,
    val hasLinearAccel: Boolean = false,
    val hasAccelerometer: Boolean = false
) {
    val hasAnyMotionSensor: Boolean
        get() = hasAccelerometer || hasRotationVector || hasGameRotationVector || hasGyroscope || hasGravity
}

/**
 * Strictly real-time hardware telemetry emitted for the Settings Live Motion Test Panel.
 * Zero fake/simulated values: reports actual sensor availability and physical values or false/unavailable.
 */
data class LiveSensorTelemetry(
    val availability: SensorAvailabilityReport = SensorAvailabilityReport(),
    val activeSampling: Boolean = false,
    val calibrating: Boolean = false,
    val calibrated: Boolean = false,
    val pitchDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val tiltDirection: MotionDirection = MotionDirection.NONE,
    val isUpsideDown: Boolean = false,
    val shakeIntensity: Float = 0f,
    val linearAccelMagMs2: Float = 0f,
    val angularSpeedRadS: Float = 0f,
    val stillnessScore: Float = 0f,
    val lastGesture: PetMotionEvent? = null,
    val statusNote: String = "Sensor idle"
)

data class MotionSenseSettings(
    val enabled: Boolean = true,
    val shakeEnabled: Boolean = true,
    val tiltEnabled: Boolean = true,
    val rotationEnabled: Boolean = true,
    val translationEnabled: Boolean = true,
    val stillnessPickupEnabled: Boolean = true,
    val compoundEnabled: Boolean = true,
    val shakeSensitivity: Float = 1.0f,       // 0.4 .. 1.8
    val tiltSensitivity: Float = 1.0f,        // 0.4 .. 1.8
    val rotationSensitivity: Float = 1.0f,    // 0.4 .. 1.8
    val translationSensitivity: Float = 1.0f, // 0.4 .. 1.8
    val stillnessSensitivity: Float = 1.0f,   // 0.4 .. 1.8
    val hapticsEnabled: Boolean = true,
    val particlesEnabled: Boolean = true,
    val musicMotionEnabled: Boolean = true,
    val reactionFrequency: MotionFrequency = MotionFrequency.NORMAL,
    val reactionVariation: MotionVariation = MotionVariation.PLAYFUL,
    val performanceMode: MotionPerformanceMode = MotionPerformanceMode.AUTO,
    val pauseWhenScreenOff: Boolean = true,
    val pauseWhenHidden: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("on", enabled)
        put("shk", shakeEnabled)
        put("tlt", tiltEnabled)
        put("rot", rotationEnabled)
        put("trn", translationEnabled)
        put("stl", stillnessPickupEnabled)
        put("cmp", compoundEnabled)
        put("sShk", shakeSensitivity.toDouble())
        put("sTlt", tiltSensitivity.toDouble())
        put("sRot", rotationSensitivity.toDouble())
        put("sTrn", translationSensitivity.toDouble())
        put("sStl", stillnessSensitivity.toDouble())
        put("hap", hapticsEnabled)
        put("fx", particlesEnabled)
        put("mus", musicMotionEnabled)
        put("freq", reactionFrequency.id)
        put("var", reactionVariation.id)
        put("perf", performanceMode.id)
        put("pOff", pauseWhenScreenOff)
        put("pHid", pauseWhenHidden)
    }

    companion object {
        fun fromJson(o: JSONObject?): MotionSenseSettings {
            if (o == null) return MotionSenseSettings()
            return MotionSenseSettings(
                enabled = o.optBoolean("on", true),
                shakeEnabled = o.optBoolean("shk", true),
                tiltEnabled = o.optBoolean("tlt", true),
                rotationEnabled = o.optBoolean("rot", true),
                translationEnabled = o.optBoolean("trn", true),
                stillnessPickupEnabled = o.optBoolean("stl", true),
                compoundEnabled = o.optBoolean("cmp", true),
                shakeSensitivity = o.optDouble("sShk", 1.0).toFloat().coerceIn(0.4f, 1.8f),
                tiltSensitivity = o.optDouble("sTlt", 1.0).toFloat().coerceIn(0.4f, 1.8f),
                rotationSensitivity = o.optDouble("sRot", 1.0).toFloat().coerceIn(0.4f, 1.8f),
                translationSensitivity = o.optDouble("sTrn", 1.0).toFloat().coerceIn(0.4f, 1.8f),
                stillnessSensitivity = o.optDouble("sStl", 1.0).toFloat().coerceIn(0.4f, 1.8f),
                hapticsEnabled = o.optBoolean("hap", true),
                particlesEnabled = o.optBoolean("fx", true),
                musicMotionEnabled = o.optBoolean("mus", true),
                reactionFrequency = MotionFrequency.of(o.optString("freq", "normal")),
                reactionVariation = MotionVariation.of(o.optString("var", "playful")),
                performanceMode = MotionPerformanceMode.of(o.optString("perf", "auto")),
                pauseWhenScreenOff = o.optBoolean("pOff", true),
                pauseWhenHidden = o.optBoolean("pHid", true)
            )
        }
    }
}
