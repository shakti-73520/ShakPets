/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import android.content.Context
import android.os.SystemClock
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Pomodoro Focus timer + Quick Tools Stopwatch & Countdown Timer handler.
 *
 * Uses monotonic [SystemClock.elapsedRealtime] timestamps and schedules single coroutine wakeup
 * milestones instead of continuous background polling. Every start, pause, resume, halfway check,
 * final countdown cue, stop, and completion delivers full expressive pet reactions, speech
 * bubbles, multi-color confetti/graffiti bursts, haptics, and fallback notifications when off-screen.
 */
class FocusEventHandler(
    private val context: Context,
    private val reactionController: PetReactionController,
    private val priorityResolver: PetPriorityResolver,
    private val habitHandler: HabitEventHandler,
    private val atmosphereController: AtmosphereController? = null,
    private val groqAiService: GroqAiService? = null
) {
    data class QuickTimerState(
        val stopwatchRunning: Boolean = false,
        val stopwatchAccumMs: Long = 0L,
        val stopwatchStartElapsedMs: Long = 0L,
        val stopwatchLapsMs: List<Long> = emptyList(),
        val countdownRunning: Boolean = false,
        val countdownDurationMs: Long = 5 * 60_000L,
        val countdownEndElapsedMs: Long = 0L,
        val countdownPausedRemMs: Long = 0L,
        val lastFinishedLabel: String? = null
    ) {
        fun stopwatchElapsedNow(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
            return if (stopwatchRunning) stopwatchAccumMs + (nowElapsedMs - stopwatchStartElapsedMs).coerceAtLeast(0L)
            else stopwatchAccumMs
        }

        fun countdownRemainingNow(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
            return when {
                countdownRunning -> (countdownEndElapsedMs - nowElapsedMs).coerceAtLeast(0L)
                countdownPausedRemMs > 0L -> countdownPausedRemMs
                else -> countdownDurationMs
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var completionJob: Job? = null
    private var focusNudgeJob: Job? = null
    private var countdownJob: Job? = null
    private var countdownCueJob: Job? = null

    private val _quickTimer = MutableStateFlow(
        QuickTimerState(
            countdownDurationMs = (PetPreferences.settings.value.companion.countdownDurationSec.coerceIn(5, 10_800)) * 1000L
        )
    )
    val quickTimer: StateFlow<QuickTimerState> = _quickTimer.asStateFlow()

    fun start() {
        syncConfiguredCountdownDefault()
        reconcileSavedSession()
    }

    fun stop() {
        completionJob?.cancel()
        completionJob = null
        focusNudgeJob?.cancel()
        focusNudgeJob = null
        countdownJob?.cancel()
        countdownJob = null
        countdownCueJob?.cancel()
        countdownCueJob = null
    }

    fun onSettingsChanged() {
        val state = PetPreferences.focusState.value
        priorityResolver.setFocusWorking(state.phase == FocusPhase.WORK && !state.paused)
        syncConfiguredCountdownDefault()
    }

    private fun syncConfiguredCountdownDefault() {
        val cur = _quickTimer.value
        if (!cur.countdownRunning && cur.countdownPausedRemMs == 0L) {
            val sec = PetPreferences.settings.value.companion.countdownDurationSec.coerceIn(5, 10_800)
            if (cur.countdownDurationMs != sec * 1000L) {
                _quickTimer.value = cur.copy(countdownDurationMs = sec * 1000L)
            }
        }
    }

    private fun reconcileSavedSession() {
        val today = habitHandler.currentDateKey()
        val saved = PetPreferences.focusState.value
        val cur = if (saved.dateKey.isNotBlank() && saved.dateKey != today) {
            saved.copy(completedToday = 0, dateKey = today).also { PetPreferences.saveFocusState(it) }
        } else saved

        if (!cur.isActive) {
            priorityResolver.setFocusWorking(false)
            return
        }

        if (cur.paused) {
            priorityResolver.setFocusWorking(false)
            return
        }

        val remaining = cur.targetEndMs - SystemClock.elapsedRealtime()
        if (remaining <= 0L) {
            onPhaseCompleted(cur.phase)
        } else {
            priorityResolver.setFocusWorking(cur.phase == FocusPhase.WORK)
            scheduleFocusCompletion(remaining, cur.phase)
        }
    }

    fun startFocus(workMinutes: Int = PetPreferences.settings.value.companion.focusWorkMin) {
        val settings = PetPreferences.settings.value.companion
        if (!settings.focusEnabled) return
        val today = habitHandler.currentDateKey()
        val prev = PetPreferences.focusState.value
        val doneToday = if (prev.dateKey == today) prev.completedToday else 0
        val durMs = workMinutes.coerceIn(1, 120) * 60_000L
        val next = FocusRuntimeState(
            phase = FocusPhase.WORK,
            paused = false,
            targetEndMs = SystemClock.elapsedRealtime() + durMs,
            remainingMs = durMs,
            completedToday = doneToday,
            dateKey = today
        )
        PetPreferences.saveFocusState(next)
        priorityResolver.setFocusWorking(true)
        scheduleFocusCompletion(durMs, FocusPhase.WORK)

        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.FOCUS_STARTED,
                mood = Mood.THINKING,
                moodDurationSec = 2.8f,
                trick = Trick.LOOK_AROUND,
                particleType = P_SPARKLE,
                particleCount = 5,
                speech = "Focus locked in! (${workMinutes}m) Let's go!",
                forceSpeech = true,
                closeMenu = true,
                jumpPower = 180f,
                hapticLight = true,
                bypassQuietHours = true,
                systemToastFallback = true,
                packAnim = UtilityAnimKey.FOCUS_SESSION
            )
        )
        groqAiService?.maybeSpeakContextualReaction(
            category = AiTriggerCategory.FOCUS_WELLNESS,
            eventSummary = "Started a ${workMinutes}m focus session",
            fallbackLines = listOf("Focus locked in! (${workMinutes}m) Let's go!"),
            durationSec = 3.0f
        )
    }

    fun startBreak(longBreak: Boolean = false) {
        val c = PetPreferences.settings.value.companion
        val mins = if (longBreak) c.focusLongBreakMin else c.focusShortBreakMin
        val durMs = mins.coerceIn(1, 60) * 60_000L
        val cur = PetPreferences.focusState.value
        val phase = if (longBreak) FocusPhase.LONG_BREAK else FocusPhase.SHORT_BREAK
        val next = cur.copy(
            phase = phase,
            paused = false,
            targetEndMs = SystemClock.elapsedRealtime() + durMs,
            remainingMs = durMs,
            dateKey = habitHandler.currentDateKey()
        )
        PetPreferences.saveFocusState(next)
        priorityResolver.setFocusWorking(false)
        scheduleFocusCompletion(durMs, phase)

        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.FOCUS_BREAK_STARTED,
                mood = Mood.LOVE,
                moodDurationSec = 3.0f,
                trick = Trick.YAWN,
                particleType = P_HEART,
                particleCount = 6,
                speech = "Break time! Relax & stretch (${mins}m)",
                forceSpeech = true,
                closeMenu = true,
                jumpPower = 150f,
                hapticLight = true,
                bypassQuietHours = true,
                systemToastFallback = true,
                packAnim = UtilityAnimKey.EYE_BREAK
            )
        )
    }

    fun togglePauseResume() {
        val cur = PetPreferences.focusState.value
        if (!cur.isActive) return
        val now = SystemClock.elapsedRealtime()
        if (cur.paused) {
            val rem = cur.remainingMs.coerceAtLeast(1_000L)
            val next = cur.copy(paused = false, targetEndMs = now + rem)
            PetPreferences.saveFocusState(next)
            priorityResolver.setFocusWorking(cur.phase == FocusPhase.WORK)
            scheduleFocusCompletion(rem, cur.phase)
            val minsLeft = ((rem + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
            reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.FOCUS_STARTED,
                    mood = Mood.HAPPY,
                    moodDurationSec = 2.4f,
                    trick = Trick.HOP,
                    particleType = P_SPARKLE,
                    particleCount = 5,
                    speech = "Back in focus! (${minsLeft}m left)",
                    forceSpeech = true,
                    closeMenu = true,
                    jumpPower = 200f,
                    hapticLight = true,
                    bypassQuietHours = true,
                    forcePreempt = true
                )
            )
        } else {
            completionJob?.cancel()
            completionJob = null
            focusNudgeJob?.cancel()
            focusNudgeJob = null
            val rem = (cur.targetEndMs - now).coerceAtLeast(0L)
            val next = cur.copy(paused = true, remainingMs = rem)
            PetPreferences.saveFocusState(next)
            priorityResolver.setFocusWorking(false)
            reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.FOCUS_STARTED,
                    mood = Mood.LOVE,
                    moodDurationSec = 2.4f,
                    trick = Trick.WAVE,
                    speech = "Focus paused — take a breather!",
                    forceSpeech = true,
                    closeMenu = true,
                    hapticLight = true,
                    bypassQuietHours = true,
                    forcePreempt = true
                )
            )
        }
        reactionController.syncAmbientToSim()
    }

    fun stopFocus() {
        completionJob?.cancel()
        completionJob = null
        focusNudgeJob?.cancel()
        focusNudgeJob = null
        val cur = PetPreferences.focusState.value
        val today = habitHandler.currentDateKey()
        val done = if (cur.dateKey == today) cur.completedToday else 0
        PetPreferences.saveFocusState(FocusRuntimeState(completedToday = done, dateKey = today))
        priorityResolver.setFocusWorking(false)
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.FOCUS_STARTED,
                mood = Mood.SURPRISED,
                moodDurationSec = 2.4f,
                trick = Trick.WAVE,
                particleType = P_SPARKLE,
                particleCount = 4,
                speech = "Focus stopped! Good effort today!",
                forceSpeech = true,
                closeMenu = true,
                hapticLight = true,
                bypassQuietHours = true,
                forcePreempt = true
            )
        )
        reactionController.syncAmbientToSim()
    }

    fun remainingMsNow(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        val cur = PetPreferences.focusState.value
        return when {
            !cur.isActive -> 0L
            cur.paused -> cur.remainingMs
            else -> (cur.targetEndMs - nowElapsedMs).coerceAtLeast(0L)
        }
    }

    private fun scheduleFocusCompletion(delayMs: Long, phase: FocusPhase) {
        completionJob?.cancel()
        focusNudgeJob?.cancel()

        // Halfway milestone encouragement & final 10s sprint hype for active WORK sessions
        if (phase == FocusPhase.WORK && delayMs >= 40_000L) {
            focusNudgeJob = scope.launch {
                val halfDelay = delayMs / 2L
                delay(halfDelay)
                val midState = PetPreferences.focusState.value
                if (midState.isActive && !midState.paused && midState.phase == FocusPhase.WORK) {
                    reactionController.dispatch(
                        ReactionSpec(
                            eventType = CompanionEventType.HABIT_ACHIEVED,
                            mood = Mood.HAPPY,
                            moodDurationSec = 2.6f,
                            trick = Trick.HOP,
                            particleType = P_SPARKLE,
                            particleCount = 6,
                            speech = "Halfway through focus! Keep shining!",
                            forceSpeech = true,
                            jumpPower = 170f,
                            hapticLight = true,
                            bypassQuietHours = true
                        )
                    )
                }
                val remAfterHalf = (delayMs - halfDelay - 10_000L).coerceAtLeast(0L)
                if (remAfterHalf > 5_000L) {
                    delay(remAfterHalf)
                    val endState = PetPreferences.focusState.value
                    if (endState.isActive && !endState.paused && endState.phase == FocusPhase.WORK) {
                        reactionController.dispatch(
                            ReactionSpec(
                                eventType = CompanionEventType.HABIT_ACHIEVED,
                                mood = Mood.SURPRISED,
                                moodDurationSec = 2.4f,
                                trick = Trick.HOP,
                                particleType = P_SPARKLE,
                                particleCount = 6,
                                speech = "10 seconds left! Final push!",
                                forceSpeech = true,
                                jumpPower = 200f,
                                hapticLight = true,
                                bypassQuietHours = true
                            )
                        )
                    }
                }
            }
        }

        completionJob = scope.launch {
            delay(delayMs.coerceAtLeast(250L))
            val cur = PetPreferences.focusState.value
            if (cur.isActive && !cur.paused) {
                onPhaseCompleted(cur.phase)
            }
        }
    }

    internal fun onPhaseCompleted(phase: FocusPhase) {
        completionJob?.cancel()
        completionJob = null
        focusNudgeJob?.cancel()
        focusNudgeJob = null
        priorityResolver.setFocusWorking(false)

        val today = habitHandler.currentDateKey()
        val cur = PetPreferences.focusState.value
        val prevDone = if (cur.dateKey == today) cur.completedToday else 0

        if (phase == FocusPhase.WORK) {
            val newDone = prevDone + 1
            PetPreferences.saveFocusState(
                FocusRuntimeState(
                    phase = FocusPhase.IDLE,
                    completedToday = newDone,
                    dateKey = today
                )
            )
            habitHandler.recordFocusCompleted()
            reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.FOCUS_COMPLETED,
                    mood = Mood.LOVE,
                    moodDurationSec = 4.0f,
                    trick = Trick.DANCE,
                    particleType = P_SPARKLE,
                    particleCount = 12,
                    confettiCount = 38,
                    speech = "Focus complete! (#$newDone today) Woohoo!",
                    speechDurationSec = 4.0f,
                    forceSpeech = true,
                    closeMenu = true,
                    jumpPower = 300f,
                    hapticStrong = true,
                    playAlertChime = true,
                    bypassQuietHours = true,
                    forcePreempt = true,
                    systemToastFallback = true,
                    packAnim = UtilityAnimKey.FOCUS_COMPLETION
                )
            )
            atmosphereController?.triggerEvent(
                AtmosphereTriggerEvent.MILESTONE_CELEBRATION,
                reasonOverride = "Focus session #$newDone complete!"
            )
            groqAiService?.maybeSpeakContextualReaction(
                category = AiTriggerCategory.FOCUS_WELLNESS,
                eventSummary = "Completed focus session #$newDone today",
                fallbackLines = listOf("Focus complete! (#$newDone today) Woohoo!"),
                forceIgnoreCooldown = true,
                durationSec = 3.6f
            )
        } else {
            PetPreferences.saveFocusState(
                FocusRuntimeState(
                    phase = FocusPhase.IDLE,
                    completedToday = prevDone,
                    dateKey = today
                )
            )
            reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.FOCUS_BREAK_ENDED,
                    mood = Mood.SURPRISED,
                    moodDurationSec = 3.5f,
                    trick = Trick.HOP,
                    particleType = P_FX,
                    particleCount = 8,
                    confettiCount = 22,
                    speech = "Break's over! Ready for round ${prevDone + 1}?",
                    speechDurationSec = 3.5f,
                    forceSpeech = true,
                    closeMenu = true,
                    jumpPower = 250f,
                    hapticStrong = true,
                    playAlertChime = true,
                    bypassQuietHours = true,
                    forcePreempt = true,
                    systemToastFallback = true,
                    packAnim = UtilityAnimKey.FOCUS_COMPLETION
                )
            )
        }
    }

    // ---- Quick Tools: Lightweight Stopwatch & Countdown Timer ----

    fun toggleStopwatch() {
        val now = SystemClock.elapsedRealtime()
        val cur = _quickTimer.value
        if (cur.stopwatchRunning) {
            val elapsed = cur.stopwatchElapsedNow(now)
            _quickTimer.value = cur.copy(
                stopwatchRunning = false,
                stopwatchAccumMs = elapsed
            )
            reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.HABIT_ACHIEVED,
                    mood = Mood.SURPRISED,
                    moodDurationSec = 2.6f,
                    trick = Trick.WAVE,
                    particleType = P_SPARKLE,
                    particleCount = 5,
                    speech = "Stopwatch stopped at ${formatClockMmSs(elapsed)}!",
                    forceSpeech = true,
                    closeMenu = true,
                    jumpPower = 160f,
                    hapticLight = true,
                    bypassQuietHours = true,
                    forcePreempt = true
                )
            )
        } else {
            val resuming = cur.stopwatchAccumMs > 0L
            _quickTimer.value = cur.copy(
                stopwatchRunning = true,
                stopwatchStartElapsedMs = now
            )
            reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.HABIT_ACHIEVED,
                    mood = Mood.HAPPY,
                    moodDurationSec = 2.4f,
                    trick = Trick.HOP,
                    particleType = P_SPARKLE,
                    particleCount = 4,
                    speech = if (resuming) "Stopwatch resumed!" else "Stopwatch rolling!",
                    forceSpeech = true,
                    closeMenu = true,
                    jumpPower = 180f,
                    hapticLight = true,
                    bypassQuietHours = true,
                    forcePreempt = true
                )
            )
        }
    }

    fun lapStopwatch() {
        val now = SystemClock.elapsedRealtime()
        val cur = _quickTimer.value
        val elapsed = cur.stopwatchElapsedNow(now)
        if (!cur.stopwatchRunning && elapsed <= 0L) return
        val nextLaps = (listOf(elapsed) + cur.stopwatchLapsMs).take(5)
        _quickTimer.value = cur.copy(stopwatchLapsMs = nextLaps)
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.HABIT_ACHIEVED,
                mood = Mood.HAPPY,
                moodDurationSec = 2.2f,
                trick = Trick.HOP,
                particleType = P_SPARKLE,
                particleCount = 4,
                speech = "Lap #${nextLaps.size}: ${formatClockMmSs(elapsed)}",
                forceSpeech = true,
                jumpPower = 150f,
                hapticLight = true,
                bypassQuietHours = true,
                forcePreempt = true
            )
        )
    }

    fun resetStopwatch() {
        _quickTimer.value = _quickTimer.value.copy(
            stopwatchRunning = false,
            stopwatchAccumMs = 0L,
            stopwatchStartElapsedMs = 0L,
            stopwatchLapsMs = emptyList()
        )
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.HABIT_ACHIEVED,
                mood = Mood.NORMAL,
                moodDurationSec = 2.0f,
                trick = Trick.LOOK_AROUND,
                speech = "Stopwatch reset!",
                forceSpeech = true,
                closeMenu = true,
                hapticLight = true,
                bypassQuietHours = true,
                forcePreempt = true
            )
        )
    }

    /** Starts or updates the Countdown Timer using exact seconds (supports 10s, 30s, 1m, 5m, custom...). */
    fun startCountdownSeconds(seconds: Int) {
        val clampedSec = seconds.coerceIn(5, 10_800)
        val durMs = clampedSec * 1000L
        val now = SystemClock.elapsedRealtime()
        val cur = _quickTimer.value
        _quickTimer.value = cur.copy(
            countdownRunning = true,
            countdownDurationMs = durMs,
            countdownEndElapsedMs = now + durMs,
            countdownPausedRemMs = 0L,
            lastFinishedLabel = null
        )
        scheduleQuickCountdown(durMs, durMs)
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.FOCUS_STARTED,
                mood = Mood.HAPPY,
                moodDurationSec = 2.6f,
                trick = Trick.HOP,
                particleType = P_SPARKLE,
                particleCount = 5,
                speech = "Timer set for ${formatDurText(durMs)}! Counting down!",
                forceSpeech = true,
                closeMenu = true,
                jumpPower = 190f,
                hapticLight = true,
                bypassQuietHours = true,
                forcePreempt = true,
                systemToastFallback = true
            )
        )
    }

    fun startOrToggleCountdown(minutes: Int? = null) {
        if (minutes != null) {
            startCountdownSeconds(minutes * 60)
            return
        }
        val now = SystemClock.elapsedRealtime()
        val cur = _quickTimer.value
        if (cur.countdownRunning) {
            countdownJob?.cancel()
            countdownJob = null
            countdownCueJob?.cancel()
            countdownCueJob = null
            val rem = cur.countdownRemainingNow(now)
            _quickTimer.value = cur.copy(
                countdownRunning = false,
                countdownPausedRemMs = rem
            )
            reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.FOCUS_STARTED,
                    mood = Mood.THINKING,
                    moodDurationSec = 2.4f,
                    trick = Trick.WAVE,
                    speech = "Timer paused (${formatClockMmSs(rem)} left)",
                    forceSpeech = true,
                    closeMenu = true,
                    hapticLight = true,
                    bypassQuietHours = true,
                    forcePreempt = true
                )
            )
        } else if (cur.countdownPausedRemMs > 0L) {
            val rem = cur.countdownPausedRemMs
            _quickTimer.value = cur.copy(
                countdownRunning = true,
                countdownEndElapsedMs = now + rem,
                countdownPausedRemMs = 0L,
                lastFinishedLabel = null
            )
            scheduleQuickCountdown(rem, cur.countdownDurationMs)
            reactionController.dispatch(
                ReactionSpec(
                    eventType = CompanionEventType.FOCUS_STARTED,
                    mood = Mood.HAPPY,
                    moodDurationSec = 2.4f,
                    trick = Trick.HOP,
                    particleType = P_SPARKLE,
                    particleCount = 4,
                    speech = "Timer resumed! (${formatClockMmSs(rem)} left)",
                    forceSpeech = true,
                    closeMenu = true,
                    jumpPower = 180f,
                    hapticLight = true,
                    bypassQuietHours = true,
                    forcePreempt = true
                )
            )
        } else {
            val defaultSec = PetPreferences.settings.value.companion.countdownDurationSec.coerceIn(5, 10_800)
            startCountdownSeconds(defaultSec)
        }
    }

    fun resetCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        countdownCueJob?.cancel()
        countdownCueJob = null
        val cur = _quickTimer.value
        val defaultMs = PetPreferences.settings.value.companion.countdownDurationSec.coerceIn(5, 10_800) * 1000L
        _quickTimer.value = cur.copy(
            countdownRunning = false,
            countdownDurationMs = defaultMs,
            countdownEndElapsedMs = 0L,
            countdownPausedRemMs = 0L
        )
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.FOCUS_STARTED,
                mood = Mood.NORMAL,
                moodDurationSec = 2.0f,
                trick = Trick.WAVE,
                speech = "Timer cleared!",
                forceSpeech = true,
                closeMenu = true,
                hapticLight = true,
                bypassQuietHours = true,
                forcePreempt = true
            )
        )
    }

    private fun scheduleQuickCountdown(delayMs: Long, totalDurationMs: Long) {
        countdownJob?.cancel()
        countdownCueJob?.cancel()

        // Final 5-second excitement pulse if the countdown is at least 15 seconds long
        if (delayMs >= 15_000L) {
            countdownCueJob = scope.launch {
                delay(delayMs - 5_000L)
                if (_quickTimer.value.countdownRunning) {
                    reactionController.dispatch(
                        ReactionSpec(
                            eventType = CompanionEventType.HABIT_ACHIEVED,
                            mood = Mood.SURPRISED,
                            moodDurationSec = 2.2f,
                            trick = Trick.HOP,
                            particleType = P_SPARKLE,
                            particleCount = 5,
                            speech = "5 seconds left!",
                            forceSpeech = true,
                            jumpPower = 180f,
                            hapticLight = true,
                            bypassQuietHours = true
                        )
                    )
                }
            }
        }

        countdownJob = scope.launch {
            delay(delayMs.coerceAtLeast(250L))
            onQuickCountdownFinished(totalDurationMs)
        }
    }

    internal fun onQuickCountdownFinished(totalDurationMs: Long = _quickTimer.value.countdownDurationMs) {
        countdownJob?.cancel()
        countdownJob = null
        countdownCueJob?.cancel()
        countdownCueJob = null
        val cur = _quickTimer.value
        val durLabel = formatDurText(totalDurationMs)
        _quickTimer.value = cur.copy(
            countdownRunning = false,
            countdownEndElapsedMs = 0L,
            countdownPausedRemMs = 0L,
            lastFinishedLabel = "Time's up! ($durLabel)"
        )
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.FOCUS_BREAK_ENDED,
                mood = Mood.LOVE,
                moodDurationSec = 4.2f,
                trick = Trick.DANCE,
                particleType = P_SPARKLE,
                particleCount = 12,
                confettiCount = 42,
                speech = "Time's up! ($durLabel) Ta-da!",
                speechDurationSec = 4.2f,
                forceSpeech = true,
                closeMenu = true,
                jumpPower = 310f,
                hapticStrong = true,
                playAlertChime = true,
                bypassQuietHours = true,
                forcePreempt = true,
                systemToastFallback = true,
                packAnim = UtilityAnimKey.FOCUS_COMPLETION
            )
        )
        atmosphereController?.triggerEvent(
            AtmosphereTriggerEvent.MILESTONE_CELEBRATION,
            reasonOverride = "Countdown finished ($durLabel)"
        )
        groqAiService?.maybeSpeakContextualReaction(
            category = AiTriggerCategory.FOCUS_WELLNESS,
            eventSummary = "Quick countdown timer ($durLabel) just finished",
            fallbackLines = listOf("Time's up! ($durLabel) Ta-da!"),
            forceIgnoreCooldown = true,
            durationSec = 3.8f
        )
    }

    private fun formatClockMmSs(ms: Long): String {
        val totalSec = ((ms + 500L) / 1000L).toInt().coerceAtLeast(0)
        return "%02d:%02d".format(totalSec / 60, totalSec % 60)
    }

    private fun formatDurText(ms: Long): String {
        val sec = (ms / 1000L).toInt().coerceAtLeast(1)
        return if (sec < 60) "${sec}s" else if (sec % 60 == 0) "${sec / 60}m" else "${sec / 60}m ${sec % 60}s"
    }
}
