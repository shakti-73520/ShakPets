/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import com.example.pet.Mood
import com.example.pet.pack.PackStates

/**
 * Coordinates competing pet reactions & ambient states using the unified 1..10 priority model
 * so higher-priority warnings (e.g. battery critical / overheat / escalation) cleanly supersede
 * lower-priority activity (e.g. music dance or idle) and restore legitimate background state afterward.
 */
class PetPriorityResolver {

    data class AmbientState(
        val priority: Int,
        val mood: Mood?,
        val agentWorking: Boolean = false,
        val packState: String? = null,
        val packAnim: PetPackAnimationMapper.UtilityAnimKey? = null
    )

    private var activeAlertPriority: Int = EventPriority.NORMAL_IDLE
    private var activeAlertUntilMs: Long = 0L

    // Ongoing ambient conditions keyed by logical source
    private var batteryCriticalActive = false
    private var overheatLevel = 0 // 0=normal, 1=warm(40-44C), 2=dizzy(45-49C), 3=critical(>=50C)
    private var escalationStage = 0 // 0=none, 1..4
    private var lowBatteryPct = -1 // -1=ok, else active low level
    private var focusWorking = false
    private var chargingNormal = false
    private var mediaDancing = false

    fun canDispatchAlert(priority: Int, nowMs: Long): Boolean {
        if (nowMs >= activeAlertUntilMs) {
            activeAlertPriority = EventPriority.NORMAL_IDLE
            activeAlertUntilMs = 0L
        }
        return priority <= activeAlertPriority
    }

    fun markAlertDispatched(priority: Int, durationMs: Long, nowMs: Long) {
        if (priority <= activeAlertPriority || nowMs >= activeAlertUntilMs) {
            activeAlertPriority = priority
            activeAlertUntilMs = nowMs + durationMs.coerceAtLeast(1000L)
        }
    }

    fun clearPriorityAlerts(minPriorityInclusive: Int = EventPriority.NORMAL_IDLE) {
        if (activeAlertPriority <= minPriorityInclusive) {
            activeAlertPriority = EventPriority.NORMAL_IDLE
            activeAlertUntilMs = 0L
        }
    }

    fun setBatteryStates(
        critical: Boolean = batteryCriticalActive,
        overheat: Int = overheatLevel,
        escalation: Int = escalationStage,
        lowPct: Int = lowBatteryPct,
        charging: Boolean = chargingNormal
    ) {
        batteryCriticalActive = critical
        overheatLevel = overheat
        escalationStage = escalation
        lowBatteryPct = lowPct
        chargingNormal = charging
    }

    fun setFocusWorking(working: Boolean) {
        focusWorking = working
    }

    fun setMediaDancing(dancing: Boolean) {
        mediaDancing = dancing
    }

    fun clearAllBatteryStates() {
        batteryCriticalActive = false
        overheatLevel = 0
        escalationStage = 0
        lowBatteryPct = -1
        chargingNormal = false
        clearPriorityAlerts(EventPriority.LOW_BATTERY)
    }

    fun clearChargingSessionStates() {
        escalationStage = 0
        chargingNormal = false
        if (activeAlertPriority == EventPriority.FULL_CHARGE_ESCALATION ||
            activeAlertPriority == EventPriority.CHARGING_MILESTONES
        ) {
            activeAlertPriority = EventPriority.NORMAL_IDLE
            activeAlertUntilMs = 0L
        }
    }

    /**
     * Resolves which underlying ambient state should remain active right now in priority order (1..10)
     * whenever no temporary alert trick/mood is overriding the pet.
     */
    fun resolveAmbientState(): AmbientState = when {
        batteryCriticalActive -> AmbientState(
            priority = EventPriority.CRITICAL_BATTERY,
            mood = Mood.SURPRISED,
            packState = PackStates.ERROR,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.CRITICAL_BATTERY
        )
        overheatLevel >= 3 -> AmbientState(
            priority = EventPriority.BATTERY_OVERHEAT,
            mood = Mood.ANGRY,
            packState = PackStates.ERROR,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.OVERHEATING
        )
        overheatLevel == 2 -> AmbientState(
            priority = EventPriority.BATTERY_OVERHEAT,
            mood = Mood.DIZZY,
            packState = PackStates.ERROR,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.OVERHEATING
        )
        overheatLevel == 1 -> AmbientState(
            priority = EventPriority.BATTERY_OVERHEAT,
            mood = Mood.THINKING,
            packState = PackStates.THINKING,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.OVERHEATING
        )
        escalationStage >= 3 -> AmbientState(
            priority = EventPriority.FULL_CHARGE_ESCALATION,
            mood = Mood.ANGRY,
            packState = PackStates.ATTENTION,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.CHARGING_REMINDER
        )
        escalationStage in 1..2 -> AmbientState(
            priority = EventPriority.FULL_CHARGE_ESCALATION,
            mood = if (escalationStage == 1) Mood.HAPPY else Mood.THINKING,
            packState = PackStates.ATTENTION,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.CHARGING_REMINDER
        )
        lowBatteryPct in 1..10 -> AmbientState(
            priority = EventPriority.LOW_BATTERY,
            mood = Mood.ANGRY,
            packState = PackStates.ERROR,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.CRITICAL_BATTERY
        )
        lowBatteryPct in 11..20 -> AmbientState(
            priority = EventPriority.LOW_BATTERY,
            mood = Mood.DIZZY,
            packState = PackStates.THINKING,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.LOW_BATTERY
        )
        lowBatteryPct in 21..30 -> AmbientState(
            priority = EventPriority.LOW_BATTERY,
            mood = Mood.THINKING,
            packState = PackStates.THINKING,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.LOW_BATTERY
        )
        focusWorking -> AmbientState(
            priority = EventPriority.CHARGING_MILESTONES,
            mood = Mood.THINKING,
            agentWorking = true,
            packState = PackStates.WORKING,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.FOCUS_SESSION
        )
        mediaDancing -> AmbientState(
            priority = EventPriority.MEDIA_DANCE,
            mood = Mood.HAPPY,
            packState = null,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.MUSIC
        )
        chargingNormal -> AmbientState(
            priority = EventPriority.CHARGING_MILESTONES,
            mood = Mood.NORMAL,
            packState = PackStates.IDLE,
            packAnim = PetPackAnimationMapper.UtilityAnimKey.NORMAL_CHARGING
        )
        else -> AmbientState(
            priority = EventPriority.NORMAL_IDLE,
            mood = null,
            agentWorking = false,
            packState = null,
            packAnim = null
        )
    }

    fun currentAlertPriority(nowMs: Long): Int {
        if (nowMs >= activeAlertUntilMs) {
            activeAlertPriority = EventPriority.NORMAL_IDLE
            activeAlertUntilMs = 0L
        }
        return activeAlertPriority
    }
}
