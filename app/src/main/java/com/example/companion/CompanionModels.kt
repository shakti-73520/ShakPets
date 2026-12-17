/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import android.app.PendingIntent
import org.json.JSONArray
import org.json.JSONObject

/**
 * Companion utility & smart-awareness preferences nested inside [com.example.pet.PetSettings].
 * Persisted cleanly via DataStore + sync SharedPreferences mirror.
 */
data class CompanionSettings(
    // ---- Part 1: Smart Battery Companion ----
    val batteryEnabled: Boolean = true,
    val fullChargeReminder: Boolean = true,
    val chargeTargetPct: Int = 85, // 80, 85, 90, 95, 100
    val chargingMilestones: Boolean = true,
    val milestone25: Boolean = true,
    val milestone50: Boolean = true,
    val milestone75: Boolean = true,
    val milestoneTarget: Boolean = true,
    val milestone100: Boolean = true,
    val lowBatteryAlerts: Boolean = true,
    val lowBatteryLevelPct: Int = 20, // 15, 20, 25, 30
    val criticalBatteryAlerts: Boolean = true,
    val tempAlerts: Boolean = true,
    val tempThresholdC: Int = 40, // °C warning start (default 40-44°C window / configurable)
    val chargingEscalation: Boolean = true,
    val escalationIntensity: Int = INTENSITY_PLAYFUL, // 0=Gentle, 1=Playful, 2=Expressive
    val chargingRepeatMin: Int = 30, // 15, 30, 60
    val batterySound: Boolean = false,
    val batteryVibration: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietStartHour: Int = 23,
    val quietEndHour: Int = 7,

    // ---- Part 2: Focus, Countdown Timer & Pomodoro Companion ----
    val focusEnabled: Boolean = true,
    val focusWorkMin: Int = 25,
    val focusShortBreakMin: Int = 5,
    val focusLongBreakMin: Int = 15,
    val focusShowBadge: Boolean = true,
    val timerSound: Boolean = true,
    val countdownDurationSec: Int = 300,

    // ---- Part 2: Eye Rest & Screen Break Companion ----
    val eyeRestEnabled: Boolean = false,
    val eyeRestIntervalMin: Int = 20,
    val eyeRule202020: Boolean = true,
    val useUsageStatsForEyeRest: Boolean = false,

    // ---- Part 2: Hydration Reminder Companion ----
    val hydrationEnabled: Boolean = false,
    val hydrationIntervalMin: Int = 60,
    val hydrationDailyGoal: Int = 8,

    // ---- Part 2: Music & Real-Time Dance Companion ----
    val mediaDanceEnabled: Boolean = false,
    val mediaReactiveFx: Boolean = true,
    val mediaAutoBeatSync: Boolean = true,
    val danceStyle: com.example.companion.music.DanceStyle = com.example.companion.music.DanceStyle.AUTOMATIC,
    val beatSensitivity: com.example.companion.music.BeatSensitivity = com.example.companion.music.BeatSensitivity.MEDIUM,
    val danceIntensity: com.example.companion.music.DanceIntensity = com.example.companion.music.DanceIntensity.NORMAL,
    val bassReactiveMovement: Boolean = true,
    val beatParticleEffects: Boolean = true,
    val specialOnDrops: Boolean = true,
    val danceWhenScreenOff: Boolean = false,
    val danceHeatEnabled: Boolean = true,
    val dancePeeEnabled: Boolean = true,
    val audioAnalysisMode: com.example.companion.music.AudioAnalysisMode = com.example.companion.music.AudioAnalysisMode.AUTO,

    // ---- Part 2: Notification & Attention Companion (app-specific) ----
    val notifAttentionEnabled: Boolean = false,
    val notifQuietMode: Boolean = false,
    val notifShowCountBadge: Boolean = true,
    val notifAllowedPackages: Set<String> = emptySet(),

    // ---- Part 2: Lightweight Habit & Streak Companion ----
    val habitsEnabled: Boolean = true,

    // ---- Part 2: Floating Quick Tools ----
    val quickToolsEnabled: Boolean = true,

    // ---- Part 3: Living Pet Life, Bathroom & Interactive Behaviours ----
    val living: com.example.companion.life.LivingPetSettings = com.example.companion.life.LivingPetSettings(),

    // ---- Part 4: Pet Motion Sense 2.0 ----
    val motion: com.example.companion.motion.MotionSenseSettings = com.example.companion.motion.MotionSenseSettings(),

    // ---- Part 5: Groq AI Companion ----
    val groq: com.example.companion.ai.GroqAiSettings = com.example.companion.ai.GroqAiSettings(),

    // ---- Part 6: Full-Screen Atmosphere & Dynamic Visual Effects Engine ----
    val atmosphere: com.example.companion.atmosphere.AtmosphereConfig = com.example.companion.atmosphere.AtmosphereConfig(),

    // ---- Part 7: App-Context Pet Personalities ----
    val appContext: com.example.companion.context.AppContextSettings = com.example.companion.context.AppContextSettings(),

    // ---- Part 8: Multi-Pet Buddy Ecosystem ----
    val buddy: com.example.companion.buddy.BuddySettings = com.example.companion.buddy.BuddySettings(),

    // ---- Part 9: Dedicated Pet Sound Ecosystem ----
    val petSoundsEnabled: Boolean = false,
    val petSoundVolume: Float = 0.75f,

    // ---- Part 10: Chaos, Parkour, Arcade & Superpowers ----
    val chaos: com.example.companion.chaos.ChaosSettings = com.example.companion.chaos.ChaosSettings(),

    // ---- Part 11: Smart Floating Clipboard Basket ----
    val smartClipboardEnabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("batOn", batteryEnabled)
        put("fullRem", fullChargeReminder)
        put("chgTarget", chargeTargetPct)
        put("milestones", chargingMilestones)
        put("m25", milestone25)
        put("m50", milestone50)
        put("m75", milestone75)
        put("mTgt", milestoneTarget)
        put("m100", milestone100)
        put("lowBat", lowBatteryAlerts)
        put("lowPct", lowBatteryLevelPct)
        put("critBat", criticalBatteryAlerts)
        put("tempOn", tempAlerts)
        put("tempC", tempThresholdC)
        put("escOn", chargingEscalation)
        put("escInt", escalationIntensity)
        put("repMin", chargingRepeatMin)
        put("batSnd", batterySound)
        put("batVib", batteryVibration)
        put("quietOn", quietHoursEnabled)
        put("quietStart", quietStartHour)
        put("quietEnd", quietEndHour)

        put("focOn", focusEnabled)
        put("focWork", focusWorkMin)
        put("focShort", focusShortBreakMin)
        put("focLong", focusLongBreakMin)
        put("focBadge", focusShowBadge)
        put("tmrSnd", timerSound)
        put("cdSec", countdownDurationSec)

        put("eyeOn", eyeRestEnabled)
        put("eyeMin", eyeRestIntervalMin)
        put("eye20", eyeRule202020)
        put("eyeUsage", useUsageStatsForEyeRest)

        put("hydOn", hydrationEnabled)
        put("hydMin", hydrationIntervalMin)
        put("hydGoal", hydrationDailyGoal)

        put("medOn", mediaDanceEnabled)
        put("medFx", mediaReactiveFx)
        put("medAutoBeat", mediaAutoBeatSync)
        put("medStyle", danceStyle.id)
        put("medSens", beatSensitivity.id)
        put("medInt", danceIntensity.id)
        put("medBass", bassReactiveMovement)
        put("medBeatFx", beatParticleEffects)
        put("medDrops", specialOnDrops)
        put("medScrOff", danceWhenScreenOff)
        put("medHeat", danceHeatEnabled)
        put("medPee", dancePeeEnabled)
        put("medMode", audioAnalysisMode.id)

        put("notOn", notifAttentionEnabled)
        put("notQuiet", notifQuietMode)
        put("notBadge", notifShowCountBadge)
        put("notPkgs", JSONArray(notifAllowedPackages.sorted()))

        put("habOn", habitsEnabled)
        put("toolsOn", quickToolsEnabled)
        put("living", living.toJson())
        put("motion", motion.toJson())
        put("groq", groq.toJson())
        put("atmosphere", atmosphere.toJson())
        put("appCtx", appContext.toJson())
        put("buddy", buddy.toJson())
        put("sndOn", petSoundsEnabled)
        put("sndVol", petSoundVolume.toDouble())
        put("chaos", chaos.toJson())
        put("clip", smartClipboardEnabled)
    }

    companion object {
        const val INTENSITY_GENTLE = 0
        const val INTENSITY_PLAYFUL = 1
        const val INTENSITY_EXPRESSIVE = 2

        val CHARGE_TARGETS = listOf(80, 85, 90, 95, 100)
        val LOW_LEVELS = listOf(15, 20, 25, 30)
        val REPEAT_INTERVALS = listOf(15, 30, 60)
        val SNOOZE_DURATIONS = listOf(15, 30, 60)
        val TEMP_THRESHOLDS = listOf(38, 40, 42, 45, 48)
        val EYE_INTERVALS = listOf(15, 20, 30, 45)
        val HYDRATION_INTERVALS = listOf(30, 45, 60, 90, 120)

        fun fromJson(o: JSONObject?): CompanionSettings {
            if (o == null) return CompanionSettings()
            val pkgs = LinkedHashSet<String>()
            o.optJSONArray("notPkgs")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i)?.takeIf { it.isNotBlank() }?.let { pkgs.add(it) }
                }
            }
            return CompanionSettings(
                batteryEnabled = o.optBoolean("batOn", true),
                fullChargeReminder = o.optBoolean("fullRem", true),
                chargeTargetPct = o.optInt("chgTarget", 85).coerceIn(70, 100),
                chargingMilestones = o.optBoolean("milestones", true),
                milestone25 = o.optBoolean("m25", true),
                milestone50 = o.optBoolean("m50", true),
                milestone75 = o.optBoolean("m75", true),
                milestoneTarget = o.optBoolean("mTgt", true),
                milestone100 = o.optBoolean("m100", true),
                lowBatteryAlerts = o.optBoolean("lowBat", true),
                lowBatteryLevelPct = o.optInt("lowPct", 20).coerceIn(10, 35),
                criticalBatteryAlerts = o.optBoolean("critBat", true),
                tempAlerts = o.optBoolean("tempOn", true),
                tempThresholdC = o.optInt("tempC", 40).coerceIn(36, 55),
                chargingEscalation = o.optBoolean("escOn", true),
                escalationIntensity = o.optInt("escInt", INTENSITY_PLAYFUL).coerceIn(0, 2),
                chargingRepeatMin = o.optInt("repMin", 30).coerceIn(15, 120),
                batterySound = o.optBoolean("batSnd", false),
                batteryVibration = o.optBoolean("batVib", true),
                quietHoursEnabled = o.optBoolean("quietOn", false),
                quietStartHour = o.optInt("quietStart", 23).coerceIn(0, 23),
                quietEndHour = o.optInt("quietEnd", 7).coerceIn(0, 23),
                focusEnabled = o.optBoolean("focOn", true),
                focusWorkMin = o.optInt("focWork", 25).coerceIn(5, 90),
                focusShortBreakMin = o.optInt("focShort", 5).coerceIn(1, 30),
                focusLongBreakMin = o.optInt("focLong", 15).coerceIn(5, 45),
                focusShowBadge = o.optBoolean("focBadge", true),
                timerSound = o.optBoolean("tmrSnd", true),
                countdownDurationSec = o.optInt("cdSec", 300).coerceIn(5, 10_800),
                eyeRestEnabled = o.optBoolean("eyeOn", false),
                eyeRestIntervalMin = o.optInt("eyeMin", 20).coerceIn(10, 90),
                eyeRule202020 = o.optBoolean("eye20", true),
                useUsageStatsForEyeRest = o.optBoolean("eyeUsage", false),
                hydrationEnabled = o.optBoolean("hydOn", false),
                hydrationIntervalMin = o.optInt("hydMin", 60).coerceIn(15, 180),
                hydrationDailyGoal = o.optInt("hydGoal", 8).coerceIn(2, 16),
                mediaDanceEnabled = o.optBoolean("medOn", false),
                mediaReactiveFx = o.optBoolean("medFx", true),
                mediaAutoBeatSync = o.optBoolean("medAutoBeat", true),
                danceStyle = com.example.companion.music.DanceStyle.of(o.optString("medStyle", "auto")),
                beatSensitivity = com.example.companion.music.BeatSensitivity.of(o.optString("medSens", "medium")),
                danceIntensity = com.example.companion.music.DanceIntensity.of(o.optString("medInt", "normal")),
                bassReactiveMovement = o.optBoolean("medBass", true),
                beatParticleEffects = o.optBoolean("medBeatFx", true),
                specialOnDrops = o.optBoolean("medDrops", true),
                danceWhenScreenOff = o.optBoolean("medScrOff", false),
                danceHeatEnabled = o.optBoolean("medHeat", true),
                dancePeeEnabled = o.optBoolean("medPee", true),
                audioAnalysisMode = com.example.companion.music.AudioAnalysisMode.of(o.optString("medMode", "auto")),
                notifAttentionEnabled = o.optBoolean("notOn", false),
                notifQuietMode = o.optBoolean("notQuiet", false),
                notifShowCountBadge = o.optBoolean("notBadge", true),
                notifAllowedPackages = pkgs,
                habitsEnabled = o.optBoolean("habOn", true),
                quickToolsEnabled = o.optBoolean("toolsOn", true),
                living = com.example.companion.life.LivingPetSettings.fromJson(o.optJSONObject("living")),
                motion = com.example.companion.motion.MotionSenseSettings.fromJson(o.optJSONObject("motion")),
                groq = com.example.companion.ai.GroqAiSettings.fromJson(o.optJSONObject("groq")),
                atmosphere = com.example.companion.atmosphere.AtmosphereConfig.fromJson(o.optJSONObject("atmosphere")),
                appContext = com.example.companion.context.AppContextSettings.fromJson(o.optJSONObject("appCtx")),
                buddy = com.example.companion.buddy.BuddySettings.fromJson(o.optJSONObject("buddy")),
                petSoundsEnabled = o.optBoolean("sndOn", false),
                petSoundVolume = o.optDouble("sndVol", 0.75).toFloat().coerceIn(0.1f, 1.0f),
                chaos = com.example.companion.chaos.ChaosSettings.fromJson(o.optJSONObject("chaos")),
                smartClipboardEnabled = o.optBoolean("clip", true)
            )
        }
    }
}

enum class PlugType { NONE, AC, USB, WIRELESS, DOCK }

enum class ChargeSpeedEstimate { UNKNOWN, NORMAL, FAST_ESTIMATE, SLOW_ESTIMATE }

data class BatteryStatusSnapshot(
    val levelPct: Int = -1,
    val isCharging: Boolean = false,
    val isFull: Boolean = false,
    val plugType: PlugType = PlugType.NONE,
    val speedEstimate: ChargeSpeedEstimate = ChargeSpeedEstimate.UNKNOWN,
    val tempTenthsC: Int = 0,
    val currentMicroAmps: Int? = null,
    val updatedAtMs: Long = 0L
) {
    val tempC: Float get() = tempTenthsC / 10f
    val hasValidReading: Boolean get() = levelPct in 0..100
}

enum class FocusPhase { IDLE, WORK, SHORT_BREAK, LONG_BREAK }

data class FocusRuntimeState(
    val phase: FocusPhase = FocusPhase.IDLE,
    val paused: Boolean = false,
    val targetEndMs: Long = 0L,
    val remainingMs: Long = 0L,
    val completedToday: Int = 0,
    val dateKey: String = ""
) {
    val isActive: Boolean get() = phase != FocusPhase.IDLE
}

data class HabitProgress(
    val dateKey: String = "",
    val streakDays: Int = 0,
    val lastQualifiedDateKey: String = "",
    val focusDoneToday: Int = 0,
    val hydrationDoneToday: Int = 0,
    val eyeBreaksDoneToday: Int = 0,
    val careActionsToday: Int = 0,
    val weeklyPoints: List<Int> = List(7) { 0 } // Sun..Sat or rolling 7 days, index 6 = today
) {
    val totalToday: Int get() = focusDoneToday + hydrationDoneToday + eyeBreaksDoneToday
}

data class PendingAppNotification(
    val packageName: String,
    val appLabel: String,
    val count: Int,
    val postedAtMs: Long,
    val contentIntent: PendingIntent? = null,
    val otpCode: String? = null
)

/**
 * Unified event priority ordering (1 = highest priority, 10 = lowest).
 */
object EventPriority {
    const val CRITICAL_BATTERY = 1
    const val BATTERY_OVERHEAT = 2
    const val FULL_CHARGE_ESCALATION = 3
    const val LOW_BATTERY = 4
    const val USER_INTERACTION = 5
    const val MOTION_GESTURE = 6
    const val FOCUS_COMPLETION = 6
    const val IMPORTANT_REMINDERS = 7
    const val CHARGING_MILESTONES = 7
    const val LIVING_BEHAVIOUR = 8
    const val MEDIA_DANCE = 9
    const val HABIT_ACHIEVEMENTS = 9
    const val NORMAL_IDLE = 10
}

enum class CompanionEventType(val priority: Int) {
    // Battery (Phase 1)
    BATTERY_CRITICAL(EventPriority.CRITICAL_BATTERY),
    BATTERY_OVERHEAT_CRITICAL(EventPriority.BATTERY_OVERHEAT),
    BATTERY_OVERHEAT_WARM(EventPriority.BATTERY_OVERHEAT),
    BATTERY_TARGET_REACHED(EventPriority.FULL_CHARGE_ESCALATION),
    BATTERY_ESCALATION_STAGE_2(EventPriority.FULL_CHARGE_ESCALATION),
    BATTERY_ESCALATION_STAGE_3(EventPriority.FULL_CHARGE_ESCALATION),
    BATTERY_ESCALATION_STAGE_4(EventPriority.FULL_CHARGE_ESCALATION),
    BATTERY_LOW_WARNING(EventPriority.LOW_BATTERY),
    CHARGING_MILESTONE(EventPriority.CHARGING_MILESTONES),
    CHARGER_CONNECTED(EventPriority.CHARGING_MILESTONES),
    CHARGER_FAST_ESTIMATE(EventPriority.CHARGING_MILESTONES),
    CHARGER_SLOW_ESTIMATE(EventPriority.CHARGING_MILESTONES),
    CHARGER_DISCONNECTED(EventPriority.CHARGING_MILESTONES),
    CHARGING_COMPLETED(EventPriority.CHARGING_MILESTONES),

    // Focus & Wellness & Media & Notif & Habits (Phase 2)
    FOCUS_STARTED(EventPriority.CHARGING_MILESTONES),
    FOCUS_COMPLETED(EventPriority.FOCUS_COMPLETION),
    FOCUS_BREAK_STARTED(EventPriority.IMPORTANT_REMINDERS),
    FOCUS_BREAK_ENDED(EventPriority.FOCUS_COMPLETION),
    EYE_REST_DUE(EventPriority.IMPORTANT_REMINDERS),
    HYDRATION_DUE(EventPriority.IMPORTANT_REMINDERS),
    HYDRATION_LOGGED(EventPriority.HABIT_ACHIEVEMENTS),
    NOTIFICATION_ATTENTION(EventPriority.IMPORTANT_REMINDERS),
    MEDIA_PLAYING_CHANGED(EventPriority.MEDIA_DANCE),
    HABIT_ACHIEVED(EventPriority.HABIT_ACHIEVEMENTS),

    // Living Pet & Bathroom & Motion Sense (Phase 3 & 4)
    LIVING_BATHROOM(EventPriority.LIVING_BEHAVIOUR),
    LIVING_MESS_CLEANED(EventPriority.USER_INTERACTION),
    LIVING_DAILY_HABIT(EventPriority.LIVING_BEHAVIOUR),
    MOTION_HIGH_CONFIDENCE(EventPriority.MOTION_GESTURE),
    CLEAR_ALERT_RESTORE(EventPriority.NORMAL_IDLE)
}
