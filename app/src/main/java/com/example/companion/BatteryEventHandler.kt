/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.example.companion.PetPackAnimationMapper.UtilityAnimKey
import com.example.companion.PetReactionController.ReactionSpec
import com.example.companion.ai.AiTriggerCategory
import com.example.companion.ai.GroqAiService
import com.example.companion.atmosphere.AtmosphereController
import com.example.companion.atmosphere.AtmosphereTriggerEvent
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_FX
import com.example.pet.P_HEART
import com.example.pet.P_SPARKLE
import com.example.pet.Trick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Smart Battery & Charging Companion handler.
 *
 * Uses Android's broadcast intents (`ACTION_BATTERY_CHANGED`, `ACTION_POWER_CONNECTED`,
 * `ACTION_POWER_DISCONNECTED`) and [BatteryManager] — zero continuous polling.
 *
 * Features:
 * 1. Charger plug/unplug + plug type + estimated fast/slow/normal speed (never assuming USB=slow or AC=fast).
 * 2. Smart Full-Charge Protection Reminder (`80/85/90/95/100%`) with 4-stage escalation + repeat interval
 *    and immediate 7-point cancellation when the charger is unplugged.
 * 3. Charging milestones (`25%, 50%, 75%, target, 100%`), once per session.
 * 4. Low & critical battery companion (`30/20/15/10/5%`), once per threshold per discharge cycle,
 *    suppressed while charging, respecting quiet hours/snooze except critical levels.
 * 5. Temperature awareness (`<40°C` normal, `40–44°C` warm THINKING, `45–49°C` DIZZY, `>=50°C` ANGRY).
 */
class BatteryEventHandler(
    private val context: Context,
    private val reactionController: PetReactionController,
    private val priorityResolver: PetPriorityResolver,
    private val atmosphereController: AtmosphereController? = null,
    private val groqAiService: GroqAiService? = null,
    private val onSnapshotChanged: (BatteryStatusSnapshot) -> Unit = {}
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var receiverRegistered = false
    private var receiver: BroadcastReceiver? = null
    private var escalationJob: Job? = null

    private var lastSnapshot = BatteryStatusSnapshot()
    private var lastChargingState: Boolean? = null
    private var lastPlugType: PlugType = PlugType.NONE
    private var lastSpeedEstimate: ChargeSpeedEstimate = ChargeSpeedEstimate.UNKNOWN
    private var fullNotifiedThisSession = false

    // Session-scoped milestone and low-battery deduplication
    private val firedMilestones = mutableSetOf<Int>()
    private val firedLowLevels = mutableSetOf<Int>()

    // 4-stage full-charge escalation tracker
    private var targetReachedAtMs: Long = 0L
    private var currentEscalationStage: Int = 0
    private var lastStage4RepeatAtMs: Long = 0L

    // Temperature band deduplication (0=normal, 1=warm, 2=dizzy, 3=critical)
    private var lastTempBand: Int = 0

    fun start() {
        if (!receiverRegistered) {
            val br = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_BATTERY_CHANGED -> onBatteryIntent(intent)
                        Intent.ACTION_POWER_CONNECTED -> readStickySnapshotOnce()?.let { onBatterySnapshot(it) }
                        Intent.ACTION_POWER_DISCONNECTED -> onPowerDisconnectedIntent()
                    }
                }
            }
            receiver = br
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            }
            ContextCompat.registerReceiver(context, br, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        readStickySnapshotOnce()?.let { onBatterySnapshot(it, triggerInitialReactions = false) }
    }

    fun stop() {
        cancelEscalationTimer()
        if (receiverRegistered) {
            receiver?.let { runCatching { context.unregisterReceiver(it) } }
            receiver = null
            receiverRegistered = false
        }
    }

    fun onSettingsChanged() {
        if (lastSnapshot.hasValidReading) {
            onBatterySnapshot(lastSnapshot, triggerInitialReactions = false)
        }
    }

    fun onSnoozed() {
        cancelEscalationTimer()
        currentEscalationStage = 0
        priorityResolver.setBatteryStates(escalation = 0)
    }

    fun readStickySnapshotOnce(nowMs: Long = System.currentTimeMillis()): BatteryStatusSnapshot? {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return null
        return parseBatteryIntent(intent, nowMs)
    }

    private fun onBatteryIntent(intent: Intent) {
        onBatterySnapshot(parseBatteryIntent(intent, System.currentTimeMillis()))
    }

    private fun onPowerDisconnectedIntent(nowMs: Long = System.currentTimeMillis()) {
        val prev = lastSnapshot
        if (prev.hasValidReading && (prev.isCharging || prev.plugType != PlugType.NONE)) {
            onBatterySnapshot(
                prev.copy(
                    isCharging = false,
                    isFull = false,
                    plugType = PlugType.NONE,
                    speedEstimate = ChargeSpeedEstimate.UNKNOWN,
                    updatedAtMs = nowMs
                )
            )
        } else {
            handleUnplugCleanup(nowMs)
        }
    }

    internal fun parseBatteryIntent(intent: Intent, nowMs: Long = System.currentTimeMillis()): BatteryStatusSnapshot {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else -1
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)

        val plugType = when {
            (plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0 -> PlugType.WIRELESS
            (plugged and BatteryManager.BATTERY_PLUGGED_AC) != 0 -> PlugType.AC
            (plugged and BatteryManager.BATTERY_PLUGGED_USB) != 0 -> PlugType.USB
            (plugged and BatteryManager.BATTERY_PLUGGED_DOCK) != 0 -> PlugType.DOCK
            else -> PlugType.NONE
        }
        val isCharging = plugged != 0 ||
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val isFull = status == BatteryManager.BATTERY_STATUS_FULL || (isCharging && pct >= 100)

        val bm = runCatching { context.getSystemService(BatteryManager::class.java) }.getOrNull()
        val microAmps = runCatching {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        }.getOrNull()?.takeIf { it != Int.MIN_VALUE && it != 0 }

        val speedEstimate = if (isCharging && microAmps != null) {
            val mag = abs(microAmps)
            when {
                mag >= 2_000_000 -> ChargeSpeedEstimate.FAST_ESTIMATE
                mag in 100_000..750_000 -> ChargeSpeedEstimate.SLOW_ESTIMATE
                mag > 750_000 -> ChargeSpeedEstimate.NORMAL
                else -> ChargeSpeedEstimate.UNKNOWN
            }
        } else {
            ChargeSpeedEstimate.UNKNOWN
        }

        return BatteryStatusSnapshot(
            levelPct = pct,
            isCharging = isCharging,
            isFull = isFull,
            plugType = plugType,
            speedEstimate = speedEstimate,
            tempTenthsC = tempTenths,
            currentMicroAmps = microAmps,
            updatedAtMs = nowMs
        )
    }

    /**
     * Core state machine entry point (also directly callable from deterministic Robolectric tests).
     */
    fun onBatterySnapshot(
        snapshot: BatteryStatusSnapshot,
        nowMs: Long = snapshot.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
        triggerInitialReactions: Boolean = true
    ) {
        lastSnapshot = snapshot
        onSnapshotChanged(snapshot)
        if (!snapshot.hasValidReading) return

        val companion = PetPreferences.settings.value.companion
        if (!companion.batteryEnabled) {
            cancelEscalationTimer()
            priorityResolver.clearAllBatteryStates()
            reactionController.syncAmbientToSim()
            lastChargingState = snapshot.isCharging
            lastPlugType = snapshot.plugType
            return
        }

        // 1. Evaluate charging vs discharging transitions (only react when state changes)
        val wasCharging = lastChargingState
        lastChargingState = snapshot.isCharging

        if (wasCharging != null && wasCharging != snapshot.isCharging) {
            if (snapshot.isCharging) {
                onChargerPlugged(snapshot, companion, triggerInitialReactions)
            } else {
                // Immediate 7-point unplug cleanup + reaction
                handleUnplugCleanup(nowMs)
                if (triggerInitialReactions) {
                    reactionController.dispatch(
                        ReactionSpec(
                            eventType = CompanionEventType.CHARGER_DISCONNECTED,
                            mood = Mood.SURPRISED,
                            moodDurationSec = 2.4f,
                            trick = Trick.WAVE,
                            speech = "Already leaving?",
                            hapticLight = true,
                            packAnim = UtilityAnimKey.NORMAL_CHARGING
                        ),
                        nowMs
                    )
                }
            }
        } else if (wasCharging == null) {
            // Initial baseline read: seed already-crossed milestones/low levels without nagging
            if (snapshot.isCharging) {
                listOf(25, 50, 75, companion.chargeTargetPct, 100)
                    .filter { snapshot.levelPct >= it }
                    .forEach { firedMilestones.add(it) }
                priorityResolver.setBatteryStates(charging = true)
            } else {
                listOf(30, 20, 15, 10, 5)
                    .filter { snapshot.levelPct <= it }
                    .forEach { firedLowLevels.add(it) }
                priorityResolver.setBatteryStates(charging = false, escalation = 0)
            }
        } else if (snapshot.isCharging && lastSpeedEstimate != snapshot.speedEstimate && triggerInitialReactions) {
            maybeReactSpeedEstimate(snapshot.speedEstimate, nowMs)
        }
        lastPlugType = snapshot.plugType
        lastSpeedEstimate = snapshot.speedEstimate

        // 2. Temperature awareness (band transition driven, never polls)
        evaluateTemperature(snapshot, companion, nowMs)

        // 3. Charging vs discharging branch
        if (snapshot.isCharging) {
            // Reset discharge low-battery deduplication while charging
            if (firedLowLevels.isNotEmpty()) firedLowLevels.clear()
            priorityResolver.setBatteryStates(critical = false, lowPct = -1, charging = true)

            if (snapshot.isFull && !fullNotifiedThisSession && triggerInitialReactions) {
                fullNotifiedThisSession = true
                reactionController.dispatch(
                    ReactionSpec(
                        eventType = CompanionEventType.CHARGING_COMPLETED,
                        mood = Mood.LOVE,
                        moodDurationSec = 3.5f,
                        trick = Trick.DANCE,
                        particleType = P_HEART,
                        particleCount = 8,
                        confettiCount = 26,
                        speech = "Battery full! Yay!",
                        forceSpeech = true,
                        jumpPower = 260f,
                        hapticLight = true,
                        packAnim = UtilityAnimKey.FULL_CHARGE
                    ),
                    nowMs
                )
                atmosphereController?.triggerEvent(
                    AtmosphereTriggerEvent.FULL_CHARGE_100,
                    reasonOverride = "Battery 100% charged"
                )
                groqAiService?.maybeSpeakContextualReaction(
                    category = AiTriggerCategory.BATTERY_THERMAL,
                    eventSummary = "Battery reached 100% full charge",
                    fallbackLines = listOf("Battery full! Yay!", "100% charged and sparkling!"),
                    durationSec = 3.2f
                )
            }

            evaluateChargingMilestones(snapshot, companion, nowMs, triggerInitialReactions)
            evaluateFullChargeReminder(snapshot, companion, nowMs)
        } else {
            evaluateLowBattery(snapshot, companion, nowMs)
        }

        reactionController.syncAmbientToSim()
    }

    private fun onChargerPlugged(
        snapshot: BatteryStatusSnapshot,
        companion: CompanionSettings,
        triggerReactions: Boolean
    ) {
        firedMilestones.clear()
        // Treat milestones already below plug-in level as crossed so plug-in reaction isn't overwritten
        listOf(25, 50, 75, companion.chargeTargetPct, 100)
            .filter { snapshot.levelPct > it }
            .forEach { firedMilestones.add(it) }
        firedLowLevels.clear()
        fullNotifiedThisSession = false
        targetReachedAtMs = 0L
        currentEscalationStage = 0
        lastStage4RepeatAtMs = 0L
        cancelEscalationTimer()

        priorityResolver.setBatteryStates(critical = false, escalation = 0, lowPct = -1, charging = true)

        if (!triggerReactions) return

        val now = snapshot.updatedAtMs
        val plugLabel = when (snapshot.plugType) {
            PlugType.WIRELESS -> "Wireless charging! "
            PlugType.DOCK -> "Dock connected! "
            else -> ""
        }
        val speedSpeech = when (snapshot.speedEstimate) {
            ChargeSpeedEstimate.FAST_ESTIMATE -> "${plugLabel}Whoa! Fast charging! (Est.)"
            ChargeSpeedEstimate.SLOW_ESTIMATE -> "${plugLabel}Taking our time today! (Est.)"
            else -> "${plugLabel}Yay! Charging time!"
        }
        val (mood, trick, particles) = when (snapshot.speedEstimate) {
            ChargeSpeedEstimate.FAST_ESTIMATE -> Triple(Mood.SURPRISED, Trick.SPECIAL, P_SPARKLE)
            ChargeSpeedEstimate.SLOW_ESTIMATE -> Triple(Mood.THINKING, Trick.LOOK_AROUND, null)
            else -> Triple(Mood.HAPPY, Trick.HOP, P_SPARKLE)
        }
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.CHARGER_CONNECTED,
                mood = mood,
                moodDurationSec = 2.8f,
                trick = trick,
                particleType = particles,
                particleCount = 6,
                speech = speedSpeech,
                jumpPower = if (trick == Trick.HOP) 230f else 0f,
                hapticLight = true,
                packAnim = UtilityAnimKey.NORMAL_CHARGING
            ),
            now
        )
        atmosphereController?.triggerEvent(
            AtmosphereTriggerEvent.CHARGER_CONNECTED,
            reasonOverride = "Charger plugged in (${snapshot.levelPct}%)"
        )
        groqAiService?.maybeSpeakContextualReaction(
            category = AiTriggerCategory.BATTERY_THERMAL,
            eventSummary = "Charger connected (${snapshot.plugType.name.lowercase()}, ${snapshot.levelPct}%)",
            fallbackLines = listOf(speedSpeech),
            durationSec = 2.9f
        )
    }

    private fun maybeReactSpeedEstimate(speed: ChargeSpeedEstimate, nowMs: Long) {
        when (speed) {
            ChargeSpeedEstimate.FAST_ESTIMATE -> reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.CHARGER_FAST_ESTIMATE,
                    mood = Mood.SURPRISED,
                    moodDurationSec = 2.5f,
                    trick = Trick.SPECIAL,
                    particleType = P_SPARKLE,
                    particleCount = 6,
                    speech = "Whoa! Super charging! (Est.)",
                    packAnim = UtilityAnimKey.NORMAL_CHARGING
                ),
                nowMs
            )
            ChargeSpeedEstimate.SLOW_ESTIMATE -> reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.CHARGER_SLOW_ESTIMATE,
                    mood = Mood.THINKING,
                    moodDurationSec = 2.5f,
                    trick = Trick.LOOK_AROUND,
                    speech = "Taking our time today! (Est.)",
                    packAnim = UtilityAnimKey.NORMAL_CHARGING
                ),
                nowMs
            )
            else -> Unit
        }
    }

    /**
     * 7-Point Immediate Unplug Cancellation:
     * 1) Cancel escalation timers
     * 2) Clear escalation stage
     * 3) Clear charging alert priority
     * 4) Clear temporary alert speech/moods
     * 5) Restore calm/ambient state
     * 6) Reset charging session flags
     */
    fun handleUnplugCleanup(nowMs: Long = System.currentTimeMillis()) {
        cancelEscalationTimer() // 1
        currentEscalationStage = 0 // 2
        targetReachedAtMs = 0L
        lastStage4RepeatAtMs = 0L
        fullNotifiedThisSession = false
        firedMilestones.clear()
        priorityResolver.setBatteryStates(escalation = 0, charging = false) // 3
        reactionController.clearAllBatteryAlertsImmediately() // 4 & 5
    }

    private fun evaluateChargingMilestones(
        snapshot: BatteryStatusSnapshot,
        companion: CompanionSettings,
        nowMs: Long,
        triggerReactions: Boolean
    ) {
        if (!companion.chargingMilestones || !triggerReactions) return
        val lvl = snapshot.levelPct
        val candidates = buildList {
            if (companion.milestone25) add(25)
            if (companion.milestone50) add(50)
            if (companion.milestone75) add(75)
            if (companion.milestoneTarget && companion.chargeTargetPct !in listOf(25, 50, 75, 100)) {
                add(companion.chargeTargetPct)
            }
            if (companion.milestone100) add(100)
        }.sorted()

        for (m in candidates) {
            if (lvl >= m && m !in firedMilestones) {
                firedMilestones.add(m)
                // If target milestone coincides with full-charge reminder target, Stage 1 already celebrates it
                if (m == companion.chargeTargetPct && companion.fullChargeReminder) continue
                val msg = when (m) {
                    25 -> "25%! Getting started!"
                    50 -> "Halfway powered! (50%)"
                    75 -> "75%! Almost there!"
                    100 -> "100% full! Unplug when ready!"
                    else -> "$m% target reached!"
                }
                reactionController.dispatch(
                    ReactionSpec(
                        eventType = CompanionEventType.CHARGING_MILESTONE,
                        mood = if (m >= 75) Mood.LOVE else Mood.HAPPY,
                        moodDurationSec = 2.5f,
                        trick = if (m >= 100) Trick.DANCE else Trick.HOP,
                        particleType = if (m >= 75) P_HEART else P_SPARKLE,
                        particleCount = 5,
                        speech = msg,
                        jumpPower = 210f,
                        hapticLight = true,
                        packAnim = if (m >= 100) UtilityAnimKey.FULL_CHARGE else UtilityAnimKey.NORMAL_CHARGING
                    ),
                    nowMs
                )
                break
            }
        }
    }

    private fun evaluateFullChargeReminder(
        snapshot: BatteryStatusSnapshot,
        companion: CompanionSettings,
        nowMs: Long
    ) {
        if (!companion.fullChargeReminder || snapshot.levelPct < companion.chargeTargetPct) {
            if (currentEscalationStage != 0) {
                cancelEscalationTimer()
                currentEscalationStage = 0
                targetReachedAtMs = 0L
                priorityResolver.setBatteryStates(escalation = 0)
            }
            return
        }

        if (targetReachedAtMs == 0L) {
            targetReachedAtMs = nowMs
            triggerEscalationStage(stage = 1, companion = companion, nowMs = nowMs)
        } else {
            advanceEscalationIfDue(companion, nowMs)
        }
    }

    /**
     * Advances the 4-stage full-charge escalation state machine deterministically against [nowMs].
     * Callable directly in tests (`advanceTimeForTest`) without waiting real minutes.
     */
    fun advanceTimeForTest(nowMs: Long) {
        val companion = PetPreferences.settings.value.companion
        if (lastSnapshot.isCharging && companion.batteryEnabled && companion.fullChargeReminder && targetReachedAtMs > 0L) {
            advanceEscalationIfDue(companion, nowMs)
        }
    }

    private fun advanceEscalationIfDue(companion: CompanionSettings, nowMs: Long) {
        if (!companion.chargingEscalation || targetReachedAtMs == 0L) return
        val elapsedMin = ((nowMs - targetReachedAtMs) / 60_000L).toInt()
        when {
            currentEscalationStage < 2 && elapsedMin >= 5 -> {
                triggerEscalationStage(2, companion, nowMs)
            }
            currentEscalationStage < 3 && elapsedMin >= 15 -> {
                triggerEscalationStage(3, companion, nowMs)
            }
            currentEscalationStage < 4 && elapsedMin >= 30 -> {
                triggerEscalationStage(4, companion, nowMs)
            }
            currentEscalationStage >= 4 -> {
                val repeatMs = companion.chargingRepeatMin.coerceAtLeast(15) * 60_000L
                if (nowMs - lastStage4RepeatAtMs >= repeatMs) {
                    triggerEscalationStage(4, companion, nowMs)
                } else {
                    scheduleNextEscalationCheck(companion, nowMs)
                }
            }
            else -> scheduleNextEscalationCheck(companion, nowMs)
        }
    }

    private fun triggerEscalationStage(stage: Int, companion: CompanionSettings, nowMs: Long) {
        currentEscalationStage = stage
        priorityResolver.setBatteryStates(escalation = stage, charging = true)

        val intensity = companion.escalationIntensity
        val spec = when (stage) {
            1 -> ReactionSpec(
                eventType = CompanionEventType.BATTERY_TARGET_REACHED,
                mood = Mood.HAPPY,
                moodDurationSec = 3.2f,
                trick = Trick.HOP,
                particleType = P_SPARKLE,
                particleCount = 6 + intensity * 2,
                confettiCount = 16 + intensity * 6,
                speech = "We're charged enough! Time for a break?",
                forceSpeech = true,
                jumpPower = if (intensity == CompanionSettings.INTENSITY_GENTLE) 150f else 230f,
                hapticLight = true,
                packAnim = UtilityAnimKey.FULL_CHARGE
            )
            2 -> ReactionSpec(
                eventType = CompanionEventType.BATTERY_ESCALATION_STAGE_2,
                mood = Mood.THINKING,
                moodDurationSec = 3.0f,
                trick = Trick.LOOK_AROUND,
                particleType = if (intensity == CompanionSettings.INTENSITY_EXPRESSIVE) P_FX else null,
                particleCount = 3,
                speech = "Psst! We're still plugged in!",
                forceSpeech = true,
                hapticLight = intensity > CompanionSettings.INTENSITY_GENTLE,
                packAnim = UtilityAnimKey.CHARGING_REMINDER
            )
            3 -> ReactionSpec(
                eventType = CompanionEventType.BATTERY_ESCALATION_STAGE_3,
                mood = Mood.ANGRY,
                moodDurationSec = 3.4f,
                trick = if (intensity == CompanionSettings.INTENSITY_GENTLE) Trick.WAVE else Trick.SPIN,
                particleType = if (intensity > CompanionSettings.INTENSITY_GENTLE) P_FX else null,
                particleCount = 5,
                speech = "Hey! Don't forget to unplug me!",
                forceSpeech = true,
                hapticLight = intensity == CompanionSettings.INTENSITY_GENTLE,
                hapticStrong = intensity > CompanionSettings.INTENSITY_GENTLE,
                playBatterySound = intensity > CompanionSettings.INTENSITY_GENTLE,
                packAnim = UtilityAnimKey.CHARGING_REMINDER
            )
            else -> {
                lastStage4RepeatAtMs = nowMs
                ReactionSpec(
                    eventType = CompanionEventType.BATTERY_ESCALATION_STAGE_4,
                    mood = Mood.SURPRISED, // Transitions cleanly into persistentMood = ANGRY after 1.4s
                    moodDurationSec = 1.4f,
                    trick = Trick.SPECIAL,
                    particleType = P_SPARKLE,
                    particleCount = 5 + intensity * 2,
                    speech = "Battery target reached! Unplug when convenient!",
                    forceSpeech = true,
                    jumpPower = if (intensity == CompanionSettings.INTENSITY_EXPRESSIVE) 250f else 0f,
                    hapticStrong = intensity > CompanionSettings.INTENSITY_GENTLE,
                    hapticLight = intensity == CompanionSettings.INTENSITY_GENTLE,
                    playBatterySound = true,
                    packAnim = UtilityAnimKey.CHARGING_REMINDER
                )
            }
        }
        reactionController.dispatch(spec, nowMs)
        if (stage == 1) {
            atmosphereController?.triggerEvent(
                AtmosphereTriggerEvent.CHARGE_TARGET_REACHED,
                reasonOverride = "Charge target ${companion.chargeTargetPct}% reached"
            )
            groqAiService?.maybeSpeakContextualReaction(
                category = AiTriggerCategory.BATTERY_THERMAL,
                eventSummary = "Charge target ${companion.chargeTargetPct}% reached",
                fallbackLines = listOf("We're charged enough! Time for a break?"),
                durationSec = 3.2f
            )
        }
        scheduleNextEscalationCheck(companion, nowMs)
    }

    private fun scheduleNextEscalationCheck(companion: CompanionSettings, nowMs: Long) {
        cancelEscalationTimer()
        if (!companion.chargingEscalation || targetReachedAtMs == 0L) return
        val nextDelayMs = when (currentEscalationStage) {
            1 -> ((targetReachedAtMs + 5 * 60_000L) - nowMs).coerceAtLeast(1_000L)
            2 -> ((targetReachedAtMs + 15 * 60_000L) - nowMs).coerceAtLeast(1_000L)
            3 -> ((targetReachedAtMs + 30 * 60_000L) - nowMs).coerceAtLeast(1_000L)
            else -> ((lastStage4RepeatAtMs + companion.chargingRepeatMin.coerceAtLeast(15) * 60_000L) - nowMs)
                .coerceAtLeast(5_000L)
        }
        escalationJob = scope.launch {
            delay(nextDelayMs)
            val snap = readStickySnapshotOnce() ?: lastSnapshot
            if (snap.isCharging && snap.levelPct >= companion.chargeTargetPct) {
                advanceEscalationIfDue(PetPreferences.settings.value.companion, System.currentTimeMillis())
            }
        }
    }

    private fun cancelEscalationTimer() {
        escalationJob?.cancel()
        escalationJob = null
    }

    private fun evaluateLowBattery(
        snapshot: BatteryStatusSnapshot,
        companion: CompanionSettings,
        nowMs: Long
    ) {
        val lvl = snapshot.levelPct
        val isCritical = lvl <= 10 && companion.criticalBatteryAlerts
        priorityResolver.setBatteryStates(
            critical = isCritical,
            lowPct = if (companion.lowBatteryAlerts && lvl <= companion.lowBatteryLevelPct) lvl else -1
        )

        // Reset fired thresholds if battery rose meaningfully above them (e.g. partial charge earlier)
        firedLowLevels.removeAll { lvl > it + 3 }

        // Evaluate from lowest/most-urgent (5%) upward so sudden drops immediately trigger the right tier
        val thresholds = listOf(5, 10, 15, 20, 30)
        for (t in thresholds) {
            val enabled = if (t <= 10) (companion.criticalBatteryAlerts || (companion.lowBatteryAlerts && t <= companion.lowBatteryLevelPct))
            else (companion.lowBatteryAlerts && t <= companion.lowBatteryLevelPct)
            if (!enabled) continue
            if (lvl <= t && t !in firedLowLevels) {
                thresholds.filter { it >= t }.forEach { firedLowLevels.add(it) }
                val spec = when {
                    t <= 5 -> ReactionSpec(
                        eventType = CompanionEventType.BATTERY_CRITICAL,
                        mood = Mood.SURPRISED,
                        moodDurationSec = 4.0f,
                        trick = Trick.SPECIAL,
                        speech = "Quick! We need power! ($lvl%)",
                        forceSpeech = true,
                        hapticStrong = true,
                        playBatterySound = true,
                        packAnim = UtilityAnimKey.CRITICAL_BATTERY
                    )
                    t <= 10 -> ReactionSpec(
                        eventType = CompanionEventType.BATTERY_CRITICAL,
                        mood = Mood.ANGRY,
                        moodDurationSec = 3.5f,
                        trick = Trick.SPIN,
                        speech = "Battery emergency! ($lvl%)",
                        forceSpeech = true,
                        hapticStrong = true,
                        playBatterySound = true,
                        packAnim = UtilityAnimKey.CRITICAL_BATTERY
                    )
                    t <= 15 -> ReactionSpec(
                        eventType = CompanionEventType.BATTERY_LOW_WARNING,
                        mood = Mood.DIZZY,
                        moodDurationSec = 3.0f,
                        trick = Trick.YAWN,
                        speech = "Please find a charger! ($lvl%)",
                        hapticLight = true,
                        packAnim = UtilityAnimKey.LOW_BATTERY
                    )
                    t <= 20 -> ReactionSpec(
                        eventType = CompanionEventType.BATTERY_LOW_WARNING,
                        mood = Mood.SURPRISED,
                        moodDurationSec = 2.8f,
                        trick = Trick.HOP,
                        jumpPower = 140f,
                        speech = "We're running low! ($lvl%)",
                        hapticLight = true,
                        packAnim = UtilityAnimKey.LOW_BATTERY
                    )
                    else -> ReactionSpec(
                        eventType = CompanionEventType.BATTERY_LOW_WARNING,
                        mood = Mood.THINKING,
                        moodDurationSec = 2.8f,
                        trick = Trick.LOOK_AROUND,
                        speech = "Battery is getting lower! ($lvl%)",
                        hapticLight = true,
                        packAnim = UtilityAnimKey.LOW_BATTERY
                    )
                }
                reactionController.dispatch(spec, nowMs)
                if (t <= 20) {
                    atmosphereController?.triggerEvent(
                        AtmosphereTriggerEvent.LOW_BATTERY,
                        reasonOverride = "Low battery ($lvl%)"
                    )
                    groqAiService?.maybeSpeakContextualReaction(
                        category = AiTriggerCategory.BATTERY_THERMAL,
                        eventSummary = "Low battery warning at $lvl%",
                        fallbackLines = listOf("Please find a charger! ($lvl%)"),
                        durationSec = 3.0f
                    )
                }
                break
            }
        }
    }

    private fun evaluateTemperature(
        snapshot: BatteryStatusSnapshot,
        companion: CompanionSettings,
        nowMs: Long
    ) {
        if (!companion.tempAlerts || snapshot.tempTenthsC <= 0) {
            lastTempBand = 0
            priorityResolver.setBatteryStates(overheat = 0)
            return
        }
        val c = snapshot.tempC
        val warmFloor = companion.tempThresholdC.coerceIn(36, 44).toFloat()
        val dizzyFloor = maxOf(45f, warmFloor + 3f)
        val band = when {
            c >= 50f -> 3
            c >= dizzyFloor -> 2
            c >= warmFloor -> 1
            else -> 0
        }
        priorityResolver.setBatteryStates(overheat = band)
        if (band == lastTempBand) return
        val prevBand = lastTempBand
        lastTempBand = band
        if (band == 0 || band < prevBand) return

        val degText = "${c.toInt()}°C"
        val spec = when (band) {
            3 -> ReactionSpec(
                eventType = CompanionEventType.BATTERY_OVERHEAT_CRITICAL,
                mood = Mood.ANGRY,
                moodDurationSec = 4.0f,
                trick = Trick.SPIN,
                speech = "Your battery is very hot ($degText). Please let your phone cool down!",
                forceSpeech = true,
                hapticStrong = true,
                playBatterySound = true,
                packAnim = UtilityAnimKey.OVERHEATING
            )
            2 -> ReactionSpec(
                eventType = CompanionEventType.BATTERY_OVERHEAT_CRITICAL,
                mood = Mood.DIZZY,
                moodDurationSec = 3.2f,
                trick = Trick.WAVE,
                speech = "Whoa! Let's cool things down! ($degText)",
                forceSpeech = true,
                hapticStrong = true,
                packAnim = UtilityAnimKey.OVERHEATING
            )
            else -> ReactionSpec(
                eventType = CompanionEventType.BATTERY_OVERHEAT_WARM,
                mood = Mood.THINKING,
                moodDurationSec = 2.8f,
                trick = Trick.LOOK_AROUND,
                speech = "It's getting a little hot! ($degText)",
                hapticLight = true,
                packAnim = UtilityAnimKey.OVERHEATING
            )
        }
        reactionController.dispatch(spec, nowMs)
        if (band >= 2) {
            groqAiService?.maybeSpeakContextualReaction(
                category = AiTriggerCategory.BATTERY_THERMAL,
                eventSummary = "Battery temperature rose to $degText (band $band)",
                fallbackLines = listOf("Whoa, feeling warm ($degText)—let's let the phone cool!"),
                durationSec = 3.4f
            )
        }
    }

    fun currentEscalationStageForTest(): Int = currentEscalationStage
    fun firedMilestonesForTest(): Set<Int> = firedMilestones.toSet()
    fun firedLowLevelsForTest(): Set<Int> = firedLowLevels.toSet()
}
