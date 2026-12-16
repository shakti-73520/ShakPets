/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import com.example.companion.PetPackAnimationMapper.UtilityAnimKey
import com.example.companion.PetReactionController.ReactionSpec
import com.example.companion.ai.AiTriggerCategory
import com.example.companion.ai.GroqAiService
import com.example.companion.atmosphere.AtmosphereController
import com.example.companion.atmosphere.AtmosphereTriggerEvent
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_HEART
import com.example.pet.P_SPARKLE
import com.example.pet.Trick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Eye Rest & Screen Break + Hydration Reminder handler.
 *
 * - Pauses Eye Rest timer automatically when the screen turns off (`onScreenStateChanged(false)`)
 *   and resumes on `SCREEN_ON`, optionally reading recent continuous screen-on duration from
 *   [UsageStatsManager] when `PACKAGE_USAGE_STATS` is granted and enabled.
 * - Schedules single wakeup coroutine delays (zero continuous polling) and persists checkpoints in
 *   [PetPreferences].
 */
class ReminderEventHandler(
    private val context: Context,
    private val reactionController: PetReactionController,
    private val priorityResolver: PetPriorityResolver,
    private val habitHandler: HabitEventHandler,
    private val atmosphereController: AtmosphereController? = null,
    private val groqAiService: GroqAiService? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var eyeJob: Job? = null
    private var hydrationJob: Job? = null
    private var screenOn = true
    private var started = false

    fun start() {
        started = true
        screenOn = true
        val now = System.currentTimeMillis()
        val cp = PetPreferences.reminderCheckpoint.value
        val next = cp.copy(
            eyeLastTickMs = if (cp.eyeLastTickMs == 0L) now else cp.eyeLastTickMs,
            hydrationLastPromptMs = if (cp.hydrationLastPromptMs == 0L) now else cp.hydrationLastPromptMs
        )
        PetPreferences.saveReminderCheckpoint(next)
        scheduleNextEyeCheck(now)
        scheduleNextHydrationCheck(now)
    }

    fun stop() {
        started = false
        eyeJob?.cancel()
        eyeJob = null
        hydrationJob?.cancel()
        hydrationJob = null
    }

    fun onSettingsChanged() {
        if (!started) return
        val now = System.currentTimeMillis()
        scheduleNextEyeCheck(now)
        scheduleNextHydrationCheck(now)
    }

    fun onScreenStateChanged(isScreenOn: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val prev = screenOn
        screenOn = isScreenOn
        val cp = PetPreferences.reminderCheckpoint.value
        if (!isScreenOn && prev) {
            // Pause Eye Rest accumulation cleanly when screen goes off
            eyeJob?.cancel()
            eyeJob = null
            val delta = if (cp.eyeLastTickMs > 0L) (nowMs - cp.eyeLastTickMs).coerceAtLeast(0L) else 0L
            PetPreferences.saveReminderCheckpoint(
                cp.copy(eyeActiveAccumMs = cp.eyeActiveAccumMs + delta, eyeLastTickMs = 0L)
            )
        } else if (isScreenOn && !prev) {
            // Resume Eye Rest timer when screen turns back on
            val resetIfRested = if (cp.eyeActiveAccumMs > 0L && cp.eyeLastTickMs == 0L) cp.eyeActiveAccumMs else 0L
            PetPreferences.saveReminderCheckpoint(
                cp.copy(eyeActiveAccumMs = resetIfRested, eyeLastTickMs = nowMs)
            )
            if (started) {
                scheduleNextEyeCheck(nowMs)
                scheduleNextHydrationCheck(nowMs)
            }
        }
    }

    fun snoozeAll(untilMs: Long) {
        val cp = PetPreferences.reminderCheckpoint.value
        PetPreferences.saveReminderCheckpoint(
            cp.copy(eyeSnoozeUntilMs = untilMs, hydrationSnoozeUntilMs = untilMs)
        )
        if (started) {
            scheduleNextEyeCheck(System.currentTimeMillis())
            scheduleNextHydrationCheck(System.currentTimeMillis())
        }
    }

    fun snoozeEyeRest(minutes: Int = 10, nowMs: Long = System.currentTimeMillis()) {
        val cp = PetPreferences.reminderCheckpoint.value
        PetPreferences.saveReminderCheckpoint(
            cp.copy(eyeSnoozeUntilMs = nowMs + minutes * 60_000L, eyeActiveAccumMs = 0L, eyeLastTickMs = nowMs)
        )
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.EYE_REST_DUE,
                mood = Mood.THINKING,
                moodDurationSec = 2.2f,
                trick = Trick.WAVE,
                speech = "Okay! Eye rest snoozed ${minutes}m",
                forceSpeech = true,
                closeMenu = true,
                hapticLight = true,
                bypassQuietHours = true,
                forcePreempt = true
            ),
            nowMs
        )
        if (started) scheduleNextEyeCheck(nowMs)
    }

    fun completeEyeRest(nowMs: Long = System.currentTimeMillis()) {
        val cp = PetPreferences.reminderCheckpoint.value
        PetPreferences.saveReminderCheckpoint(
            cp.copy(eyeActiveAccumMs = 0L, eyeLastTickMs = nowMs, eyeSnoozeUntilMs = 0L)
        )
        habitHandler.recordEyeBreakCompleted(nowMs)
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.HABIT_ACHIEVED,
                mood = Mood.LOVE,
                moodDurationSec = 2.8f,
                trick = Trick.HOP,
                particleType = P_HEART,
                particleCount = 6,
                confettiCount = 16,
                speech = "Fresh eyes! Great self-care!",
                forceSpeech = true,
                closeMenu = true,
                jumpPower = 230f,
                hapticLight = true,
                bypassQuietHours = true,
                forcePreempt = true,
                packAnim = UtilityAnimKey.FULL_CHARGE
            ),
            nowMs
        )
        if (started) scheduleNextEyeCheck(nowMs)
        groqAiService?.maybeSpeakContextualReaction(
            category = AiTriggerCategory.FOCUS_WELLNESS,
            eventSummary = "Completed an eye rest break",
            fallbackLines = listOf("Fresh eyes! Great self-care!"),
            durationSec = 3.0f
        )
    }

    fun logHydrationDrink(nowMs: Long = System.currentTimeMillis()) {
        val cp = PetPreferences.reminderCheckpoint.value
        PetPreferences.saveReminderCheckpoint(
            cp.copy(hydrationLastPromptMs = nowMs, hydrationSnoozeUntilMs = 0L)
        )
        habitHandler.recordHydrationLogged(nowMs)
        val count = PetPreferences.habitProgress.value.hydrationDoneToday
        val goal = PetPreferences.settings.value.companion.hydrationDailyGoal
        val goalReached = count >= goal
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.HYDRATION_LOGGED,
                mood = if (goalReached) Mood.LOVE else Mood.HAPPY,
                moodDurationSec = if (goalReached) 3.6f else 2.6f,
                trick = if (goalReached) Trick.DANCE else Trick.EAT,
                particleType = P_HEART,
                particleCount = if (goalReached) 8 else 5,
                confettiCount = if (goalReached) 32 else 10,
                speech = if (goalReached) "Hydration goal reached! ($count/$goal)" else "Water break! Refreshed! ($count/$goal today)",
                forceSpeech = true,
                closeMenu = true,
                jumpPower = if (goalReached) 290f else 190f,
                hapticLight = !goalReached,
                hapticStrong = goalReached,
                playAlertChime = goalReached,
                bypassQuietHours = true,
                forcePreempt = true,
                packAnim = UtilityAnimKey.HYDRATION
            ),
            nowMs
        )
        if (started) scheduleNextHydrationCheck(nowMs)
        if (goalReached) {
            atmosphereController?.triggerEvent(
                AtmosphereTriggerEvent.MILESTONE_CELEBRATION,
                reasonOverride = "Hydration goal reached ($count/$goal)"
            )
        }
        groqAiService?.maybeSpeakContextualReaction(
            category = AiTriggerCategory.FOCUS_WELLNESS,
            eventSummary = if (goalReached) "Reached daily hydration goal ($count/$goal)" else "Logged hydration drink ($count/$goal)",
            fallbackLines = listOf("Water break! Refreshed! ($count/$goal today)"),
            forceIgnoreCooldown = goalReached,
            durationSec = 3.2f
        )
    }

    fun snoozeHydration(minutes: Int = 15, nowMs: Long = System.currentTimeMillis()) {
        val cp = PetPreferences.reminderCheckpoint.value
        PetPreferences.saveReminderCheckpoint(
            cp.copy(hydrationSnoozeUntilMs = nowMs + minutes * 60_000L)
        )
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.HYDRATION_DUE,
                mood = Mood.THINKING,
                moodDurationSec = 2.2f,
                trick = Trick.WAVE,
                speech = "Got it! Water reminder in ${minutes}m",
                forceSpeech = true,
                closeMenu = true,
                hapticLight = true,
                bypassQuietHours = true,
                forcePreempt = true
            ),
            nowMs
        )
        if (started) scheduleNextHydrationCheck(nowMs)
    }

    private fun scheduleNextEyeCheck(nowMs: Long) {
        eyeJob?.cancel()
        val settings = PetPreferences.settings.value.companion
        if (!started || !settings.eyeRestEnabled || !screenOn) return

        val intervalMs = settings.eyeRestIntervalMin.coerceIn(5, 120) * 60_000L
        val cp = PetPreferences.reminderCheckpoint.value
        val snoozeRem = (cp.eyeSnoozeUntilMs - nowMs).coerceAtLeast(0L)
        val accumulated = cp.eyeActiveAccumMs +
            (if (cp.eyeLastTickMs > 0L) (nowMs - cp.eyeLastTickMs).coerceAtLeast(0L) else 0L)
        val usageBonusMs = if (settings.useUsageStatsForEyeRest && hasUsageStatsPermission(context)) {
            queryRecentContinuousUsageMs(nowMs, intervalMs)
        } else 0L

        val effectiveElapsed = maxOf(accumulated, usageBonusMs)
        val dueInMs = maxOf(snoozeRem, (intervalMs - effectiveElapsed).coerceAtLeast(1_000L))

        eyeJob = scope.launch {
            delay(dueInMs)
            val fireNow = System.currentTimeMillis()
            val curSettings = PetPreferences.settings.value.companion
            if (started && curSettings.eyeRestEnabled && screenOn) {
                triggerEyeRestReminder(curSettings, fireNow)
            }
        }
    }

    private fun triggerEyeRestReminder(companion: CompanionSettings, nowMs: Long) {
        val msg = if (companion.eyeRule202020) {
            "Time to look away for a little while! (20-20-20)"
        } else {
            "Time to look away for a little while!"
        }
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.EYE_REST_DUE,
                mood = Mood.LOVE,
                moodDurationSec = 3.2f,
                trick = Trick.YAWN,
                particleType = P_SPARKLE,
                particleCount = 4,
                speech = msg,
                forceSpeech = true,
                hapticLight = true,
                packAnim = UtilityAnimKey.EYE_BREAK
            ),
            nowMs
        )
        val cp = PetPreferences.reminderCheckpoint.value
        PetPreferences.saveReminderCheckpoint(cp.copy(eyeActiveAccumMs = 0L, eyeLastTickMs = nowMs))
        scheduleNextEyeCheck(nowMs)
    }

    private fun scheduleNextHydrationCheck(nowMs: Long) {
        hydrationJob?.cancel()
        val settings = PetPreferences.settings.value.companion
        if (!started || !settings.hydrationEnabled) return

        val intervalMs = settings.hydrationIntervalMin.coerceIn(15, 240) * 60_000L
        val cp = PetPreferences.reminderCheckpoint.value
        val snoozeRem = (cp.hydrationSnoozeUntilMs - nowMs).coerceAtLeast(0L)
        val sinceLast = if (cp.hydrationLastPromptMs > 0L) (nowMs - cp.hydrationLastPromptMs).coerceAtLeast(0L) else 0L
        val dueInMs = maxOf(snoozeRem, (intervalMs - sinceLast).coerceAtLeast(1_000L))

        hydrationJob = scope.launch {
            delay(dueInMs)
            val fireNow = System.currentTimeMillis()
            val cur = PetPreferences.settings.value.companion
            if (started && cur.hydrationEnabled) {
                triggerHydrationReminder(fireNow)
            }
        }
    }

    private fun triggerHydrationReminder(nowMs: Long) {
        val count = habitHandler.refreshDay(nowMs).hydrationDoneToday
        val goal = PetPreferences.settings.value.companion.hydrationDailyGoal
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.HYDRATION_DUE,
                mood = Mood.HAPPY,
                moodDurationSec = 3.0f,
                trick = Trick.WAVE,
                particleType = P_HEART,
                particleCount = 4,
                speech = "Water break! Let's get refreshed! ($count/$goal today)",
                hapticLight = true,
                packAnim = UtilityAnimKey.HYDRATION
            ),
            nowMs
        )
        val cp = PetPreferences.reminderCheckpoint.value
        PetPreferences.saveReminderCheckpoint(cp.copy(hydrationLastPromptMs = nowMs))
        scheduleNextHydrationCheck(nowMs)
    }

    /** Optional helper using [UsageStatsManager] ONLY when user granted Usage Access and enabled it. */
    private fun queryRecentContinuousUsageMs(nowMs: Long, windowMs: Long): Long {
        return runCatching {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return@runCatching 0L
            val events = usm.queryEvents(nowMs - windowMs, nowMs)
            val evt = UsageEvents.Event()
            var lastInteractiveMs = 0L
            var hasScreenOff = false
            while (events.hasNextEvent()) {
                events.getNextEvent(evt)
                if (evt.eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE) {
                    lastInteractiveMs = evt.timeStamp
                    hasScreenOff = true
                }
            }
            if (hasScreenOff) (nowMs - lastInteractiveMs).coerceAtLeast(0L) else 0L
        }.getOrDefault(0L)
    }

    companion object {
        fun hasUsageStatsPermission(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }
    }
}
