/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.life

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.companion.CompanionEventType
import com.example.companion.EventPriority
import com.example.companion.HabitEventHandler
import com.example.companion.PetPackAnimationMapper
import com.example.companion.PetPriorityResolver
import com.example.companion.PetReactionController
import com.example.companion.ai.AiTriggerCategory
import com.example.companion.ai.GroqAiService
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_DROPLET
import com.example.pet.P_FLY
import com.example.pet.P_HEART
import com.example.pet.P_SMOKE
import com.example.pet.P_SPARKLE
import com.example.pet.P_SUDS
import com.example.pet.P_SWEAT
import com.example.pet.PetKind
import com.example.pet.PetPower
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.Trick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.random.Random

/**
 * Coordinates the Living Pet life cycle: occasional & unpredictable bathroom behaviours
 * (urination + defecation per pet), interactive screen puddles/poops & tap-to-clean,
 * optional hunger/feeding moods, cleanliness reaction, sleep/wake stretches, user-return
 * greetings, and daily-life quirks without duplicating the [PetSim] animation engine.
 */
class LivingPetController(
    private val context: Context,
    private val reactionController: PetReactionController,
    private val priorityResolver: PetPriorityResolver,
    private val habitHandler: HabitEventHandler?,
    private val groqAiService: GroqAiService? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var simRef: PetSim? = null
    @Volatile
    private var previewSimRef: PetSim? = null
    private val activeSim: PetSim? get() = simRef ?: previewSimRef
    @Volatile
    private var running = false
    @Volatile
    private var lastScreenOffAtMs = 0L

    private var loopJob: Job? = null
    private var nextDailyHabitAtMs = 0L
    private var lastMessComplaintAtMs = 0L

    private val _runtimeState = MutableStateFlow(LivingPetRuntimeState())
    val runtimeState: StateFlow<LivingPetRuntimeState> = _runtimeState.asStateFlow()

    val activeMesses: List<ActiveMessItem> get() = _runtimeState.value.activeMesses

    internal fun attachSim(sim: PetSim?) {
        simRef = sim
        if (sim != null) {
            sim.onMessDropped = { kind, fx, fy ->
                recordMessDropped(kind, fx, fy)
            }
        }
        syncStateFromPrefs()
    }

    internal fun attachPreviewSim(sim: PetSim?) {
        previewSimRef = sim
        if (sim != null) {
            sim.onMessDropped = { kind, fx, fy ->
                recordMessDropped(kind, fx, fy)
            }
        }
        syncStateFromPrefs()
    }

    internal fun detachPreviewSim(sim: PetSim?) {
        if (previewSimRef === sim) previewSimRef = null
    }

    fun start() {
        if (running) return
        running = true
        syncStateFromPrefs()
        pruneExpiredMesses()
        scheduleNextDailyHabit()

        loopJob?.cancel()
        loopJob = scope.launch {
            while (isActive && running) {
                delay(18_000L)
                tickLifecycle()
            }
        }
    }

    fun stop() {
        running = false
        loopJob?.cancel()
        loopJob = null
    }

    fun onSettingsChanged() {
        if (running) {
            pruneExpiredMesses()
        }
    }

    fun onScreenStateChanged(screenOn: Boolean, nowMs: Long = System.currentTimeMillis()) {
        if (!screenOn) {
            lastScreenOffAtMs = nowMs
        } else if (lastScreenOffAtMs > 0L && nowMs - lastScreenOffAtMs >= 180_000L) {
            lastScreenOffAtMs = 0L
            onUserReturned()
        }
    }

    private fun syncStateFromPrefs() {
        _runtimeState.value = PetPreferences.livingState.value
    }

    private fun persistState(updated: LivingPetRuntimeState) {
        _runtimeState.value = updated
        PetPreferences.saveLivingState(updated)
    }

    private fun scheduleNextDailyHabit(nowMs: Long = SystemClock.uptimeMillis()) {
        nextDailyHabitAtMs = nowMs + Random.nextLong(38_000L, 95_000L)
    }

    internal fun tickLifecycle(
        nowMs: Long = System.currentTimeMillis(),
        uptimeMs: Long = SystemClock.uptimeMillis()
    ) {
        pruneExpiredMesses(nowMs)

        val settings = PetPreferences.settings.value
        val living = settings.companion.living
        if (!living.enabled) return

        // Respect Battery Saver and high-priority companion states.
        if (settings.power == PetPower.SAVER) return
        val ambient = priorityResolver.resolveAmbientState()
        if (ambient.priority <= EventPriority.LOW_BATTERY) return
        if (priorityResolver.currentAlertPriority(nowMs) < EventPriority.LIVING_BEHAVIOUR) return

        val sim = simRef ?: return
        if (sim.held || sim.sleeping || sim.musicDancing || sim.trick != Trick.NONE) return

        // Gently decay hunger over real hours (never harsh or punitive).
        val cur = _runtimeState.value
        if (living.feedingNeedsEnabled && cur.lastFedMs > 0L && nowMs - cur.lastFedMs > 3_600_000L) {
            val hours = ((nowMs - cur.lastFedMs) / 3_600_000L).toInt().coerceAtLeast(1)
            val decayed = (100 - hours * 12).coerceIn(25, cur.hungerPct)
            if (decayed != cur.hungerPct) {
                persistState(cur.copy(hungerPct = decayed))
            }
        }

        // Check bathroom schedule (unpredictable randomized intervals + cooldowns).
        if (living.bathroomEnabled && cur.activeMesses.size < MAX_ACTIVE_MESSES) {
            val mult = living.bathroomFrequency.multiplier
            if (mult > 0f) {
                val peeCooldownMs = (BASE_PEE_INTERVAL_MS * mult).toLong()
                val poopCooldownMs = (BASE_POOP_INTERVAL_MS * mult).toLong()

                val lastPee = if (cur.lastUrinateMs == 0L) nowMs - peeCooldownMs / 2 else cur.lastUrinateMs
                val lastPoop = if (cur.lastPoopMs == 0L) nowMs - poopCooldownMs / 2 else cur.lastPoopMs

                val canPee = living.urinationEnabled && (nowMs - lastPee) >= peeCooldownMs
                val canPoop = living.defecationEnabled && (nowMs - lastPoop) >= poopCooldownMs

                if (canPee && Random.nextFloat() < 0.35f) {
                    if (triggerBathroom(BathroomKind.PEE, forceTest = false, nowMs = nowMs)) return
                } else if (canPoop && Random.nextFloat() < 0.28f) {
                    if (triggerBathroom(BathroomKind.POOP, forceTest = false, nowMs = nowMs)) return
                }
            }
        }

        // Occasional uncleaned mess reminder (funny/cute, never punitive)
        if (living.cleanlinessEnabled && cur.activeMesses.isNotEmpty() && nowMs - lastMessComplaintAtMs > 240_000L) {
            lastMessComplaintAtMs = nowMs
            val line = LivingPetPersonalities.pick(LivingPetPersonalities.forKind(settings.kind).messyLines)
            sim.setMood(Mood.THINKING, 2.2f)
            sim.say(line, 2.5f)
            return
        }

        // Occasional daily-life habit quirk
        if (living.dailyLifeEnabled && uptimeMs >= nextDailyHabitAtMs) {
            scheduleNextDailyHabit(uptimeMs)
            triggerRandomDailyHabit(settings)
        }
    }

    /** Triggers a full cartoon urination or defecation sequence on the active pet. */
    fun triggerBathroom(
        kind: BathroomKind,
        forceTest: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val settings = PetPreferences.settings.value
        val living = settings.companion.living
        if (!forceTest && (!living.enabled || !living.bathroomEnabled)) return false
        if (!forceTest && kind == BathroomKind.PEE && !living.urinationEnabled) return false
        if (!forceTest && kind == BathroomKind.POOP && !living.defecationEnabled) return false

        val ambient = priorityResolver.resolveAmbientState()
        if (!forceTest && ambient.priority <= EventPriority.LOW_BATTERY) return false

        val sim = activeSim ?: return false
        if (!forceTest && (sim.held || sim.sleeping || sim.musicDancing)) return false

        if (forceTest) {
            sim.wakeForCompanion()
            sim.menuOpen = false
        }

        val p = LivingPetPersonalities.forKind(settings.kind)
        val trick = if (kind == BathroomKind.PEE) Trick.BATHROOM_PEE else Trick.BATHROOM_POOP
        sim.startTrick(trick)

        val seekLine = if (kind == BathroomKind.PEE) {
            LivingPetPersonalities.pick(p.peeSpotSeekLines)
        } else {
            LivingPetPersonalities.pick(p.poopSeekLines)
        }
        sim.say(seekLine, 2.2f, force = forceTest)

        // Picture pet pack fallback or dedicated animation if provided
        PetPackAnimationMapper.applyToSim(
            sim,
            if (kind == BathroomKind.PEE) PetPackAnimationMapper.UtilityAnimKey.BATHROOM_PEE
            else PetPackAnimationMapper.UtilityAnimKey.BATHROOM_POOP,
            durationMs = 5200L
        )

        val updated = if (kind == BathroomKind.PEE) {
            _runtimeState.value.copy(lastUrinateMs = nowMs)
        } else {
            _runtimeState.value.copy(lastPoopMs = nowMs)
        }
        persistState(updated)
        return true
    }

    /** Triggers an occasional celebratory potty break caused by sustained heavy dancing. */
    fun triggerBathroomFromDance(nowMs: Long = System.currentTimeMillis()): Boolean {
        val settings = PetPreferences.settings.value
        val living = settings.companion.living
        if (!living.enabled || !living.bathroomEnabled || !living.urinationEnabled) return false

        val ambient = priorityResolver.resolveAmbientState()
        if (ambient.priority <= EventPriority.LOW_BATTERY) return false

        val sim = activeSim ?: return false
        if (sim.held || sim.sleeping || sim.trick == Trick.BATHROOM_PEE || sim.trick == Trick.BATHROOM_POOP) {
            return false
        }

        sim.wakeForCompanion()
        sim.startTrick(Trick.BATHROOM_PEE)
        sim.say("Whoa, danced too hard—potty break! 😅💧", 2.4f, force = true)
        PetPackAnimationMapper.applyToSim(
            sim,
            PetPackAnimationMapper.UtilityAnimKey.BATHROOM_PEE,
            durationMs = 5200L
        )
        persistState(_runtimeState.value.copy(lastUrinateMs = nowMs))
        return true
    }

    /** Called by [PetSim] at the exact relieving moment so the puddle/poop appears right beneath the pet. */
    internal fun recordMessDropped(
        kind: BathroomKind,
        fx: Float,
        fy: Float,
        nowMs: Long = System.currentTimeMillis()
    ): ActiveMessItem {
        val settings = PetPreferences.settings.value
        val autoSec = settings.companion.living.autoCleanSec
        val expiresAt = if (autoSec > 0) nowMs + autoSec * 1000L else Long.MAX_VALUE
        val item = ActiveMessItem(
            id = "${kind.name}_${nowMs}_${Random.nextInt(1000, 9999)}",
            kind = kind,
            petKind = settings.kind,
            fx = fx.coerceIn(0.08f, 0.92f),
            fy = fy.coerceIn(0.16f, 0.90f),
            createdAtMs = nowMs,
            expiresAtMs = expiresAt,
            hasFlies = kind == BathroomKind.POOP && Random.nextFloat() < 0.75f
        )
        val cur = _runtimeState.value
        val trimmed = (cur.activeMesses + item).takeLast(MAX_ACTIVE_MESSES)
        val newClean = if (settings.companion.living.cleanlinessEnabled) {
            (cur.cleanlinessPct - if (kind == BathroomKind.POOP) 18 else 10).coerceIn(15, 100)
        } else {
            cur.cleanlinessPct
        }
        persistState(cur.copy(activeMesses = trimmed, cleanlinessPct = newClean))
        return item
    }

    /** Cleans a specific puddle or poop tapped by the user, triggering cleaning sparkles & joy. */
    fun cleanMess(id: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val cur = _runtimeState.value
        val target = cur.activeMesses.firstOrNull { it.id == id } ?: return false
        val remaining = cur.activeMesses.filterNot { it.id == id }
        val boost = if (target.kind == BathroomKind.POOP) 22 else 14
        val newClean = if (remaining.isEmpty()) 100 else (cur.cleanlinessPct + boost).coerceIn(0, 100)
        persistState(cur.copy(activeMesses = remaining, cleanlinessPct = newClean))

        val settings = PetPreferences.settings.value
        val p = LivingPetPersonalities.forKind(settings.kind)
        val sim = activeSim
        if (sim != null) {
            sim.wakeForCompanion()
            sim.startTrick(Trick.CLEAN_REACT)
            sim.setMood(Mood.LOVE, 2.4f)
            sim.jump(240f)
            sim.burst(P_SUDS, 10)
            sim.burst(P_SPARKLE, 6)
            sim.burst(P_HEART, 4)
            sim.say(LivingPetPersonalities.pick(p.cleanLines), 2.4f, force = true)
            sim.light()
            PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.CLEAN_REACT, 2600L)
        }
        habitHandler?.recordIntentionalCare()
        priorityResolver.markAlertDispatched(EventPriority.USER_INTERACTION, 2200L, nowMs)
        groqAiService?.maybeSpeakContextualReaction(
            category = AiTriggerCategory.LIVING_INTERACTION,
            eventSummary = "User tapped to clean up pet's ${target.kind.name.lowercase()} mess",
            fallbackLines = p.cleanLines,
            durationSec = 2.8f
        )
        return true
    }

    fun cleanAllMesses(): Int {
        val cur = _runtimeState.value
        val count = cur.activeMesses.size
        if (count == 0) return 0
        persistState(cur.copy(activeMesses = emptyList(), cleanlinessPct = 100))
        val settings = PetPreferences.settings.value
        val p = LivingPetPersonalities.forKind(settings.kind)
        activeSim?.let { sim ->
            sim.wakeForCompanion()
            sim.startTrick(Trick.CLEAN_REACT)
            sim.setMood(Mood.LOVE, 2.4f)
            sim.jump(250f)
            sim.burst(P_SUDS, 12)
            sim.burst(P_SPARKLE, 8)
            sim.say(LivingPetPersonalities.pick(p.cleanLines), 2.4f, force = true)
        }
        habitHandler?.recordIntentionalCare()
        return count
    }

    fun pruneExpiredMesses(nowMs: Long = System.currentTimeMillis()) {
        val cur = _runtimeState.value
        if (cur.activeMesses.isEmpty()) return
        val kept = cur.activeMesses.filter { it.expiresAtMs > nowMs }
        if (kept.size != cur.activeMesses.size) {
            val clean = if (kept.isEmpty()) max(cur.cleanlinessPct, 90) else cur.cleanlinessPct
            persistState(cur.copy(activeMesses = kept, cleanlinessPct = clean))
        }
    }

    /**
     * Handles treat feeding with optional satiety & playful rejection when over-fed repeatedly,
     * while preserving instant delicious treat behavior by default.
     */
    internal fun tryFeedTreat(targetSim: PetSim? = activeSim, nowMs: Long = System.currentTimeMillis()): Boolean {
        val settings = PetPreferences.settings.value
        val living = settings.companion.living
        val sim = targetSim ?: activeSim ?: return false
        val cur = _runtimeState.value

        if (living.enabled && living.feedingNeedsEnabled) {
            val sameWindow = cur.treatWindowStartMs > 0L && (nowMs - cur.treatWindowStartMs) < 90_000L
            val count = if (sameWindow) cur.treatsInWindow else 0
            if (count >= 3 && cur.hungerPct >= 98) {
                val line = LivingPetPersonalities.pick(LivingPetPersonalities.forKind(settings.kind).pickyFullLines)
                sim.wakeForCompanion()
                sim.setMood(Mood.HAPPY, 2.0f)
                sim.startTrick(Trick.LOOK_AROUND)
                sim.say(line, 2.3f, force = true)
                return false
            }
            val newWindowStart = if (sameWindow) cur.treatWindowStartMs else nowMs
            persistState(
                cur.copy(
                    hungerPct = (cur.hungerPct + 18).coerceIn(0, 100),
                    lastFedMs = nowMs,
                    treatsInWindow = count + 1,
                    treatWindowStartMs = newWindowStart
                )
            )
        }

        sim.treat()
        habitHandler?.recordIntentionalCare()
        groqAiService?.maybeSpeakContextualReaction(
            category = AiTriggerCategory.LIVING_INTERACTION,
            eventSummary = "User fed pet a treat (hunger=${_runtimeState.value.hungerPct}%)",
            fallbackLines = LivingPetPersonalities.forKind(settings.kind).headPatLines,
            durationSec = 2.8f
        )
        return true
    }

    fun triggerDailyHabit(
        habit: LivingDailyHabit? = null,
        forceTest: Boolean = false
    ): LivingDailyHabit? {
        val settings = PetPreferences.settings.value
        val living = settings.companion.living
        if (!forceTest && (!living.enabled || !living.dailyLifeEnabled)) return null

        val sim = activeSim ?: return null
        if (!forceTest && (sim.held || sim.sleeping || sim.musicDancing || sim.trick != Trick.NONE)) return null
        if (forceTest) sim.wakeForCompanion()

        val chosen = habit ?: pickHabitForPet(settings.kind)
        val p = LivingPetPersonalities.forKind(settings.kind)

        when (chosen) {
            LivingDailyHabit.STRETCH -> {
                sim.startTrick(Trick.STRETCH)
                sim.say(p.wakeupStretchLine, 2.2f, force = forceTest)
            }
            LivingDailyHabit.GROOM -> {
                sim.startTrick(Trick.GROOM)
                sim.say(p.groomLine, 2.1f, force = forceTest)
            }
            LivingDailyHabit.HICCUP -> {
                sim.startTrick(Trick.HICCUP)
                sim.say(p.hiccupLine, 1.9f, force = forceTest)
            }
            LivingDailyHabit.SNEEZE -> {
                sim.startTrick(Trick.SNEEZE)
                sim.say(p.sneezeLine, 2.1f, force = forceTest)
                if (settings.kind == PetKind.CINDER) sim.burst(P_SMOKE, 5)
            }
            LivingDailyHabit.SHIVER -> {
                sim.startTrick(Trick.SHIVER)
                sim.say(p.shiverLine, 2.2f, force = forceTest)
            }
            LivingDailyHabit.SIT_REST -> {
                sim.setMood(Mood.NORMAL, 2.5f)
                sim.squash.vel += 4.5f
                sim.say("Just resting my paws… 🐾", 2.0f, force = forceTest)
            }
            LivingDailyHabit.PEEK_EDGE -> {
                sim.startTrick(Trick.LOOK_AROUND)
                sim.say("*peeks around curiously* 👀", 2.0f, force = forceTest)
            }
            LivingDailyHabit.STUMBLE_RECOVER -> {
                sim.startTrick(Trick.STUMBLE)
                sim.say(p.stumbleLine, 2.3f, force = forceTest)
            }
        }
        return chosen
    }

    private fun triggerRandomDailyHabit(settings: PetSettings) {
        val picked = pickHabitForPet(settings.kind)
        triggerDailyHabit(picked, forceTest = false)
    }

    private fun pickHabitForPet(kind: PetKind): LivingDailyHabit {
        return when (kind) {
            PetKind.FROST -> if (Random.nextFloat() < 0.35f) LivingDailyHabit.SHIVER else LivingDailyHabit.entries.random()
            PetKind.CINDER -> if (Random.nextFloat() < 0.35f) LivingDailyHabit.SNEEZE else LivingDailyHabit.entries.random()
            PetKind.MOCHI -> if (Random.nextFloat() < 0.35f) LivingDailyHabit.GROOM else LivingDailyHabit.entries.random()
            else -> LivingDailyHabit.entries.random()
        }
    }

    fun onUserReturned() {
        val settings = PetPreferences.settings.value
        if (!settings.companion.living.enabled || !settings.companion.living.dailyLifeEnabled) return
        val ambient = priorityResolver.resolveAmbientState()
        if (ambient.priority <= EventPriority.LOW_BATTERY) return
        val sim = simRef ?: return
        if (sim.held || sim.musicDancing) return
        sim.wakeForCompanion()
        sim.setMood(Mood.LOVE, 2.2f)
        sim.jump(240f)
        sim.burst(P_HEART, 4)
        sim.startTrick(Trick.WAVE)
        sim.say("Welcome back! Missed you! 💖", 2.3f)
        groqAiService?.maybeSpeakContextualReaction(
            category = AiTriggerCategory.LIVING_INTERACTION,
            eventSummary = "User returned to phone screen after being away",
            fallbackLines = listOf("Welcome back! Missed you!"),
            durationSec = 3.0f
        )
    }

    private companion object {
        const val MAX_ACTIVE_MESSES = 4
        const val BASE_PEE_INTERVAL_MS = 10 * 60_000L // 10 min base (scaled by Rare/Normal/Often)
        const val BASE_POOP_INTERVAL_MS = 18 * 60_000L // 18 min base
    }
}
