/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import com.example.data.PetPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Tracks genuine daily companion actions (Focus sessions completed, Hydration logs, Eye breaks)
 * into a lightweight streak & 7-day summary persisted in [PetPreferences].
 * Never rewards arbitrary tapping or fake actions.
 */
class HabitEventHandler(
    private val reactionController: PetReactionController
) {
    fun currentDateKey(nowMs: Long = System.currentTimeMillis()): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
    }

    private fun rolledState(nowMs: Long): HabitProgress {
        val today = currentDateKey(nowMs)
        val cur = PetPreferences.habitProgress.value
        if (cur.dateKey == today) return cur
        if (cur.dateKey.isBlank()) {
            val init = cur.copy(dateKey = today)
            PetPreferences.saveHabitProgress(init)
            return init
        }

        val daysMissed = daysBetween(cur.dateKey, today)
        val shiftedWeek = if (daysMissed >= 7) {
            List(7) { 0 }
        } else {
            val keep = cur.weeklyPoints.drop(daysMissed)
            keep + List(daysMissed) { 0 }
        }
        val yesterdayKey = offsetDateKey(today, -1)
        val streakBroken = cur.lastQualifiedDateKey != yesterdayKey && cur.lastQualifiedDateKey != today
        val rolled = cur.copy(
            dateKey = today,
            streakDays = if (streakBroken) 0 else cur.streakDays,
            focusDoneToday = 0,
            hydrationDoneToday = 0,
            eyeBreaksDoneToday = 0,
            careActionsToday = 0,
            weeklyPoints = shiftedWeek
        )
        PetPreferences.saveHabitProgress(rolled)
        return rolled
    }

    fun refreshDay(nowMs: Long = System.currentTimeMillis()): HabitProgress = rolledState(nowMs)

    fun recordFocusCompleted(nowMs: Long = System.currentTimeMillis()) {
        val base = rolledState(nowMs)
        val updated = incrementDaily(base, focus = 1)
        maybeCelebrate(updated, "Focus streak! Day ${updated.streakDays}!")
    }

    fun recordHydrationLogged(nowMs: Long = System.currentTimeMillis()) {
        val base = rolledState(nowMs)
        val updated = incrementDaily(base, hydration = 1)
        val goal = PetPreferences.settings.value.companion.hydrationDailyGoal
        if (updated.hydrationDoneToday == goal) {
            maybeCelebrate(updated, "Hydration goal reached! Yay!", forceCheer = true)
        } else {
            maybeCelebrate(updated, "Hydration +1! Keep going!")
        }
    }

    fun recordEyeBreakCompleted(nowMs: Long = System.currentTimeMillis()) {
        val base = rolledState(nowMs)
        val updated = incrementDaily(base, eye = 1)
        maybeCelebrate(updated, "Fresh eyes! Great care!")
    }

    fun recordIntentionalCare(nowMs: Long = System.currentTimeMillis()) {
        val base = rolledState(nowMs)
        val updated = incrementDaily(base, care = 1)
        if (updated.careActionsToday == 1 && updated.totalToday == 1) {
            maybeCelebrate(updated, "Daily care streak: ${updated.streakDays}d!")
        }
    }

    private fun incrementDaily(
        cur: HabitProgress,
        focus: Int = 0,
        hydration: Int = 0,
        eye: Int = 0,
        care: Int = 0
    ): HabitProgress {
        val today = cur.dateKey.ifBlank { currentDateKey() }
        val newTotal = cur.totalToday + focus + hydration + eye + care
        val firstQualToday = cur.lastQualifiedDateKey != today && newTotal > 0
        val newStreak = if (firstQualToday) (cur.streakDays + 1).coerceAtLeast(1) else cur.streakDays
        val newWeek = cur.weeklyPoints.toMutableList().apply {
            if (isNotEmpty()) this[lastIndex] = (this[lastIndex] + focus + hydration + eye + care).coerceAtLeast(1)
        }
        val next = cur.copy(
            dateKey = today,
            streakDays = newStreak,
            lastQualifiedDateKey = if (newTotal > 0) today else cur.lastQualifiedDateKey,
            focusDoneToday = cur.focusDoneToday + focus,
            hydrationDoneToday = cur.hydrationDoneToday + hydration,
            eyeBreaksDoneToday = cur.eyeBreaksDoneToday + eye,
            careActionsToday = cur.careActionsToday + care,
            weeklyPoints = newWeek
        )
        PetPreferences.saveHabitProgress(next)
        return next
    }

    private fun maybeCelebrate(progress: HabitProgress, message: String, forceCheer: Boolean = false) {
        if (!PetPreferences.settings.value.companion.habitsEnabled) return
        val isStreakMilestone = progress.streakDays in setOf(3, 7, 14, 30, 60, 100) &&
            progress.totalToday == 1
        if (forceCheer || isStreakMilestone || progress.totalToday % 4 == 0) {
            val cheerMsg = if (isStreakMilestone) "${progress.streakDays}-day streak! Amazing!" else message
            reactionController.triggerHabitCheer(cheerMsg, isMilestone = isStreakMilestone || forceCheer)
        }
    }

    private fun offsetDateKey(dateKey: String, deltaDays: Int): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val parsed = runCatching { fmt.parse(dateKey) }.getOrNull() ?: return dateKey
        val cal = Calendar.getInstance().apply {
            time = parsed
            add(Calendar.DAY_OF_YEAR, deltaDays)
        }
        return fmt.format(cal.time)
    }

    private fun daysBetween(olderKey: String, newerKey: String): Int {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val d1 = runCatching { fmt.parse(olderKey) }.getOrNull() ?: return 1
        val d2 = runCatching { fmt.parse(newerKey) }.getOrNull() ?: return 1
        val diff = ((d2.time - d1.time) / 86_400_000L).toInt()
        return diff.coerceAtLeast(1)
    }
}
