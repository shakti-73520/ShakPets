/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.atmosphere

import android.content.Context
import android.os.SystemClock
import com.example.companion.BatteryStatusSnapshot
import com.example.companion.CompanionEventType
import com.example.companion.PetPackAnimationMapper
import com.example.companion.PetReactionController
import com.example.companion.ai.AiTriggerCategory
import com.example.companion.ai.GroqAiService
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_HEART
import com.example.pet.P_SPARKLE
import com.example.pet.PetKind
import com.example.pet.PetPower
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
import kotlin.random.Random

/**
 * Priority-driven coordinator for the Full-Screen Atmosphere & Dynamic Visual Effects Engine.
 *
 * Strictly event-triggered: never runs randomly or continuously by default. Manages priority
 * arbitration, per-effect cooldowns, fade-in/out envelopes, compatible effect blending,
 * battery thermal hysteresis & cooling recovery, optional ambient rotation, and pet reactions.
 */
class AtmosphereController(
    private val context: Context,
    private val reactionController: PetReactionController,
    private val groqAiService: GroqAiService? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var simRef: PetSim? = null
    @Volatile
    private var screenOn = true
    @Volatile
    private var running = false

    private var envelopeJob: Job? = null
    private var ambientRotationJob: Job? = null

    private var activeStartMs = 0L
    private var activeEndMs = 0L
    private var fadeInMs = 900L
    private var fadeOutMs = 1200L
    private var currentPrimary: AtmosphereEffectType? = null
    private var currentSecondary: AtmosphereEffectType? = null
    private var currentEvent: AtmosphereTriggerEvent? = null
    private var currentPriority = 99
    private var currentIsPreview = false
    private var currentIntensityMult = 1f
    private var currentReason = ""

    private val lastTriggerAtMs = HashMap<AtmosphereEffectType, Long>()
    private var lastAmbientEffect: AtmosphereEffectType? = null

    // Battery temperature hysteresis state
    private var currentThermalBand = 0 // 0=normal, 1=warm, 2=hot, 3=critical
    private var peakThermalBandInEpisode = 0
    private var lastTempBandChangeMs = 0L

    private val _state = MutableStateFlow(ActiveAtmosphereState())
    val state: StateFlow<ActiveAtmosphereState> = _state.asStateFlow()

    val renderer = AtmosphereRenderer()

    internal fun attachSim(sim: PetSim?) {
        simRef = sim
    }

    fun start() {
        if (running) return
        running = true
        scheduleAmbientRotationIfEnabled()
    }

    fun stop() {
        running = false
        ambientRotationJob?.cancel()
        ambientRotationJob = null
        stopImmediately()
    }

    fun onSettingsChanged() {
        val cfg = PetPreferences.settings.value.companion.atmosphere
        if (!cfg.globalEnabled) {
            stopImmediately()
            return
        }
        scheduleAmbientRotationIfEnabled()
    }

    fun onScreenStateChanged(isScreenOn: Boolean) {
        screenOn = isScreenOn
        if (!isScreenOn) {
            // Zero overhead & clean slate when display is off
            stopImmediately()
            ambientRotationJob?.cancel()
            ambientRotationJob = null
        } else if (running) {
            scheduleAmbientRotationIfEnabled()
        }
    }

    /**
     * Global Instant Disable: halts every active atmosphere layer and restores normal pet ambient look.
     */
    fun stopImmediately() {
        envelopeJob?.cancel()
        envelopeJob = null
        currentPrimary = null
        currentSecondary = null
        currentEvent = null
        currentPriority = 99
        currentIsPreview = false
        currentIntensityMult = 1f
        currentReason = ""
        renderer.reset()
        groqAiService?.updateActiveAtmosphere(null)
        _state.value = ActiveAtmosphereState(
            active = false,
            thermalBand = currentThermalBand
        )
    }

    /**
     * Evaluates thermal hysteresis bands (`Normal` -> `Warm` -> `Hot` -> `Critical` and recovery)
     * from [BatteryEventHandler] snapshots without polling.
     */
    fun onBatterySnapshot(snapshot: BatteryStatusSnapshot, nowMs: Long = SystemClock.uptimeMillis()) {
        val cfg = PetPreferences.settings.value.companion.atmosphere
        if (!cfg.globalEnabled || snapshot.tempTenthsC <= 0) return

        val tempC = snapshot.tempC
        val warm = cfg.warmTempC.toFloat()
        val hot = maxOf(warm + 2f, cfg.hotTempC.toFloat())
        val crit = maxOf(hot + 2f, cfg.criticalTempC.toFloat())
        val hys = cfg.hysteresisC.coerceIn(1, 5).toFloat()

        val nextBand = computeNextThermalBand(
            prevBand = currentThermalBand,
            tempC = tempC,
            warmC = warm,
            hotC = hot,
            critC = crit,
            hysteresisC = hys
        )

        if (nextBand == currentThermalBand) return
        val prevBand = currentThermalBand
        currentThermalBand = nextBand
        lastTempBandChangeMs = nowMs

        if (nextBand > prevBand) {
            if (nextBand > peakThermalBandInEpisode) peakThermalBandInEpisode = nextBand
            when (nextBand) {
                3 -> triggerEvent(
                    event = AtmosphereTriggerEvent.BATTERY_TEMP_CRITICAL,
                    reasonOverride = "Battery critical heat (${tempC.toInt()}°C)",
                    intensityOverride = 1.35f,
                    durationOverrideSec = 22,
                    nowMs = nowMs
                )
                2 -> triggerEvent(
                    event = AtmosphereTriggerEvent.BATTERY_TEMP_HOT,
                    reasonOverride = "Battery warm/hot (${tempC.toInt()}°C)",
                    intensityOverride = 1.15f,
                    durationOverrideSec = 20,
                    nowMs = nowMs
                )
                1 -> triggerEvent(
                    event = AtmosphereTriggerEvent.BATTERY_TEMP_WARM,
                    reasonOverride = "Warm battery (${tempC.toInt()}°C)",
                    intensityOverride = 0.72f,
                    durationOverrideSec = 15,
                    nowMs = nowMs
                )
            }
        } else {
            // Temperature stepped down meaningfully past hysteresis margin
            if (nextBand == 0 && peakThermalBandInEpisode >= 1) {
                val cooledFromBand = peakThermalBandInEpisode
                peakThermalBandInEpisode = 0
                if (cfg.isTriggerEnabled(AtmosphereTriggerEvent.BATTERY_COOLING_RECOVERY)) {
                    if (currentEvent in THERMAL_EVENTS) {
                        currentPriority = 99
                    }
                    triggerEvent(
                        event = AtmosphereTriggerEvent.BATTERY_COOLING_RECOVERY,
                        reasonOverride = "Battery cooled down (${tempC.toInt()}°C)",
                        intensityOverride = if (cooledFromBand >= 2) 1.0f else 0.78f,
                        durationOverrideSec = 10,
                        nowMs = nowMs
                    )
                    reactionController.dispatch(
                        PetReactionController.ReactionSpec(
                            eventType = CompanionEventType.CLEAR_ALERT_RESTORE,
                            mood = Mood.LOVE,
                            moodDurationSec = 2.8f,
                            trick = Trick.WAVE,
                            particleType = P_SPARKLE,
                            particleCount = 6,
                            speech = "Ah, cooled back down (${tempC.toInt()}°C)!",
                            jumpPower = 180f,
                            hapticLight = true,
                            packAnim = PetPackAnimationMapper.UtilityAnimKey.ATMOSPHERE_WOW
                        )
                    )
                } else if (currentEvent in THERMAL_EVENTS) {
                    // Gently transition out instead of cutting abruptly
                    fadeOutCurrentSoon()
                }
            } else if (currentEvent in THERMAL_EVENTS) {
                // Step down intensity from Critical -> Heavy -> Gentle smoothly
                val scaledMult = when (nextBand) {
                    2 -> 1.05f
                    1 -> 0.70f
                    else -> 0.55f
                }
                currentIntensityMult = scaledMult
                _state.value = _state.value.copy(
                    intensityMultiplier = scaledMult,
                    thermalBand = nextBand,
                    isCriticalBatteryHeat = nextBand >= 3,
                    reasonLabel = "Battery cooling (${tempC.toInt()}°C)"
                )
            }
        }
    }

    /**
     * Triggers an atmosphere effect for [event] strictly obeying priority rank, enable toggles,
     * per-effect cooldowns, quiet hours, and Battery Saver protection.
     */
    fun triggerEvent(
        event: AtmosphereTriggerEvent,
        petKind: PetKind = PetPreferences.settings.value.kind,
        reasonOverride: String? = null,
        intensityOverride: Float? = null,
        durationOverrideSec: Int? = null,
        nowMs: Long = SystemClock.uptimeMillis()
    ): Boolean {
        val settings = PetPreferences.settings.value
        val cfg = settings.companion.atmosphere
        if (!cfg.globalEnabled || !screenOn) return false
        if (!cfg.isTriggerEnabled(event)) return false

        val effect = cfg.effectForEvent(event, petKind)
        val custom = cfg.customFor(effect)
        if (!custom.enabled) return false

        // Critical battery heat (rank 1..2) bypasses Battery Saver & quiet hours; other events respect them.
        val isSafetyThermal = event.priorityRank <= 2
        if (!isSafetyThermal) {
            if (settings.power == PetPower.SAVER && event != AtmosphereTriggerEvent.POWER_SAVER) return false
            if (reactionController.isQuietHoursNow(settings.companion) || reactionController.isSnoozed()) return false
        }

        // Priority arbitration: lower numerical priorityRank = higher importance (1 beats 5).
        val stateNow = _state.value
        if (stateNow.active && event.priorityRank > currentPriority) {
            return false
        }

        // Enforce per-effect cooldown unless overriding a lower-priority effect
        val cdMs = custom.cooldownSec.coerceAtLeast(0) * 1000L
        val lastAt = lastTriggerAtMs[effect] ?: 0L
        if (!isSafetyThermal && lastAt > 0L && nowMs - lastAt < cdMs && !stateNow.active) {
            return false
        }

        val durSec = durationOverrideSec ?: if (effect == AtmosphereEffectType.RAINFALL) {
            cfg.rain.durationSec
        } else {
            custom.durationSec
        }
        val intensity = intensityOverride ?: when {
            isSafetyThermal -> 1.25f
            event == AtmosphereTriggerEvent.CHARGER_CONNECTED -> 0.85f
            else -> 1.0f
        }
        activateEffect(
            primary = effect,
            secondary = compatibleSecondary(effect, cfg),
            event = event,
            priorityRank = event.priorityRank,
            isPreview = false,
            durationSec = durSec,
            intensityMult = intensity,
            reason = reasonOverride ?: event.label,
            custom = custom,
            nowMs = nowMs
        )
        maybeReactPetToAtmosphere(effect, event, isSafetyThermal)
        return true
    }

    /**
     * Triggers an immediate manual preview of [effect] (Priority Rank 3: overrides normal/idle
     * effects, still yields to Critical Battery Temperature rank 1..2).
     */
    fun startPreview(
        effect: AtmosphereEffectType,
        durationSec: Int = 12,
        nowMs: Long = SystemClock.uptimeMillis()
    ): Boolean {
        val settings = PetPreferences.settings.value
        val cfg = settings.companion.atmosphere
        val stateNow = _state.value
        if (stateNow.active && currentPriority <= 2) {
            return false
        }
        val custom = cfg.customFor(effect)
        activateEffect(
            primary = effect,
            secondary = compatibleSecondary(effect, cfg),
            event = null,
            priorityRank = 3,
            isPreview = true,
            durationSec = durationSec.coerceIn(4, 30),
            intensityMult = 1.0f,
            reason = "Preview · ${effect.label}",
            custom = custom,
            nowMs = nowMs
        )
        maybeReactPetToAtmosphere(effect, null, isSafetyThermal = false)
        return true
    }

    fun thermalThrottleFactor(): Float = when (currentThermalBand) {
        3 -> 0.58f
        2 -> 0.78f
        else -> 1.0f
    }

    private fun activateEffect(
        primary: AtmosphereEffectType,
        secondary: AtmosphereEffectType?,
        event: AtmosphereTriggerEvent?,
        priorityRank: Int,
        isPreview: Boolean,
        durationSec: Int,
        intensityMult: Float,
        reason: String,
        custom: EffectCustomization,
        nowMs: Long
    ) {
        envelopeJob?.cancel()
        if (!isPreview) lastTriggerAtMs[primary] = nowMs

        currentPrimary = primary
        currentSecondary = secondary
        currentEvent = event
        currentPriority = priorityRank
        currentIsPreview = isPreview
        currentIntensityMult = intensityMult
        currentReason = reason

        fadeInMs = (custom.fadeInSec * 1000f).toLong().coerceIn(200L, 2500L)
        fadeOutMs = (custom.fadeOutSec * 1000f).toLong().coerceIn(300L, 3500L)
        val totalMs = (durationSec.coerceIn(4, 90) * 1000L).coerceAtLeast(fadeInMs + fadeOutMs + 800L)
        activeStartMs = nowMs
        activeEndMs = nowMs + totalMs

        groqAiService?.updateActiveAtmosphere(primary.label)

        _state.value = ActiveAtmosphereState(
            active = true,
            primaryEffect = primary,
            secondaryEffect = secondary,
            triggerEvent = event,
            priorityRank = priorityRank,
            isPreview = isPreview,
            isCriticalBatteryHeat = currentThermalBand >= 3,
            thermalBand = currentThermalBand,
            intensityMultiplier = intensityMult,
            alpha = 0.08f,
            reasonLabel = reason,
            remainingSec = ((totalMs + 500L) / 1000L).toInt()
        )

        envelopeJob = scope.launch {
            while (isActive) {
                val now = SystemClock.uptimeMillis()
                val elapsed = (now - activeStartMs).coerceAtLeast(0L)
                val rem = (activeEndMs - now).coerceAtLeast(0L)
                if (rem <= 0L) {
                    stopImmediately()
                    break
                }
                val inAlpha = if (elapsed < fadeInMs) elapsed.toFloat() / fadeInMs.toFloat() else 1f
                val outAlpha = if (rem < fadeOutMs) rem.toFloat() / fadeOutMs.toFloat() else 1f
                val envAlpha = minOf(inAlpha, outAlpha).coerceIn(0f, 1f)
                _state.value = _state.value.copy(
                    alpha = envAlpha,
                    remainingSec = ((rem + 500L) / 1000L).toInt(),
                    intensityMultiplier = currentIntensityMult,
                    thermalBand = currentThermalBand
                )
                delay(80L)
            }
        }
    }

    private fun fadeOutCurrentSoon() {
        val now = SystemClock.uptimeMillis()
        if (activeEndMs > now + fadeOutMs) {
            activeEndMs = now + fadeOutMs
        }
    }

    private fun compatibleSecondary(
        primary: AtmosphereEffectType,
        cfg: AtmosphereConfig
    ): AtmosphereEffectType? {
        if (!cfg.blendingEnabled || currentThermalBand >= 3) return null
        return when (primary) {
            AtmosphereEffectType.RAINFALL,
            AtmosphereEffectType.THUNDERSTORM,
            AtmosphereEffectType.AUTUMN -> AtmosphereEffectType.WIND
            AtmosphereEffectType.COSMIC_SPACE -> AtmosphereEffectType.METEOR_SHOWER
            else -> null
        }
    }

    private fun maybeReactPetToAtmosphere(
        effect: AtmosphereEffectType,
        event: AtmosphereTriggerEvent?,
        isSafetyThermal: Boolean
    ) {
        val sim = simRef
        val fallbackLines = when (effect) {
            AtmosphereEffectType.RAINFALL, AtmosphereEffectType.THUNDERSTORM -> listOf(
                "Ooh, cozy rain across the screen!",
                "Watch those raindrops splash!"
            )
            AtmosphereEffectType.SNOWFALL -> listOf("Brrr~ fluffy snow everywhere!", "Let's catch a snowflake!")
            AtmosphereEffectType.SAKURA -> listOf("Cherry blossoms floating by!", "So pretty and pink~")
            AtmosphereEffectType.AUTUMN -> listOf("Crisp autumn breeze leaves!", "Swirling gold & amber!")
            AtmosphereEffectType.FIREFLIES -> listOf("Glowing fireflies lighting the dark!", "So peaceful and bright!")
            AtmosphereEffectType.UNDERWATER -> listOf("Blub blub~ floating underwater!", "Look at those bubbles rise!")
            AtmosphereEffectType.AURORA -> listOf("Northern lights across the sky!", "So dreamy and glowing!")
            AtmosphereEffectType.METEOR_SHOWER -> listOf("Make a wish—shooting stars!", "Whoa, meteors streaking past!")
            AtmosphereEffectType.COSMIC_SPACE -> listOf("Floating among deep nebula stars!", "Zero-gravity cosmic vibes!")
            AtmosphereEffectType.PIXEL_GLITCH -> listOf("Bzzzt! Retro glitch vibes!", "8-bit matrix mode engaged!")
            AtmosphereEffectType.RAINBOW_MIST -> listOf("Ooh, rainbow mist sparkles!", "So colorful and fresh!")
            AtmosphereEffectType.FALLING_EMBERS -> listOf("Dance floor's heating up! Feel that glow!", "Whoa, warming up with fiery rhythm!")
            else -> listOf("Look at the sky effect!", "Loving this whole atmosphere!")
        }

        // Let PetSim react cleanly without interrupting an active dance or dance workout heat effect
        if (!isSafetyThermal && sim != null && !sim.sleeping && !sim.menuOpen && !sim.held &&
            !sim.musicDancing && event != AtmosphereTriggerEvent.DANCE_BODY_HEAT
        ) {
            when (effect) {
                AtmosphereEffectType.SNOWFALL -> {
                    sim.wakeForCompanion()
                    sim.setMood(Mood.SURPRISED, 2.2f)
                    sim.startTrick(Trick.SHIVER)
                    PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.ATMOSPHERE_RAIN, 2400L)
                }
                AtmosphereEffectType.THUNDERSTORM -> {
                    sim.wakeForCompanion()
                    sim.setMood(Mood.SURPRISED, 2.4f)
                    sim.jump(210f)
                    PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.ATMOSPHERE_STORM, 2600L)
                }
                AtmosphereEffectType.RAINFALL, AtmosphereEffectType.WIND -> {
                    sim.wakeForCompanion()
                    sim.setMood(Mood.THINKING, 2.2f)
                    sim.startTrick(Trick.LOOK_AROUND)
                    PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.ATMOSPHERE_RAIN, 2400L)
                }
                AtmosphereEffectType.RAINBOW_MIST, AtmosphereEffectType.AURORA,
                AtmosphereEffectType.METEOR_SHOWER, AtmosphereEffectType.SAKURA,
                AtmosphereEffectType.MAGICAL_DUST -> {
                    sim.wakeForCompanion()
                    sim.setMood(Mood.LOVE, 2.5f)
                    sim.jump(180f)
                    sim.burst(P_HEART, 4)
                    PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.ATMOSPHERE_WOW, 2600L)
                }
                else -> {
                    sim.wakeForCompanion()
                    sim.setMood(Mood.HAPPY, 2.2f)
                    PetPackAnimationMapper.applyToSim(sim, PetPackAnimationMapper.UtilityAnimKey.ATMOSPHERE_WOW, 2400L)
                }
            }
            if (event == null || event == AtmosphereTriggerEvent.AMBIENT_ROTATION) {
                sim.say(fallbackLines.random(), 2.5f)
            }
        }

        if (event != AtmosphereTriggerEvent.BATTERY_TEMP_CRITICAL) {
            groqAiService?.maybeSpeakContextualReaction(
                category = AiTriggerCategory.ATMOSPHERE,
                eventSummary = "Full-screen ${effect.label} effect started (${event?.label ?: "Preview"})",
                fallbackLines = fallbackLines,
                forceIgnoreCooldown = (event == null),
                durationSec = 3.1f
            )
        }
    }

    private fun scheduleAmbientRotationIfEnabled() {
        ambientRotationJob?.cancel()
        val cfg = PetPreferences.settings.value.companion.atmosphere
        if (!running || !screenOn || !cfg.globalEnabled || !cfg.ambientRotationEnabled) return
        if (!cfg.isTriggerEnabled(AtmosphereTriggerEvent.AMBIENT_ROTATION)) return

        val intervalMs = cfg.ambientRotationIntervalMin.coerceIn(5, 120) * 60_000L
        ambientRotationJob = scope.launch {
            while (isActive && running) {
                delay(intervalMs)
                val curCfg = PetPreferences.settings.value.companion.atmosphere
                if (!running || !screenOn || !curCfg.globalEnabled || !curCfg.ambientRotationEnabled) continue
                val candidates = AtmosphereEffectType.entries.filter {
                    curCfg.customFor(it).enabled && it != lastAmbientEffect && it != AtmosphereEffectType.PIXEL_GLITCH
                }
                val chosen = (if (candidates.isNotEmpty()) candidates else AtmosphereEffectType.entries).random()
                lastAmbientEffect = chosen
                val custom = curCfg.customFor(chosen)
                if (!_state.value.active) {
                    activateEffect(
                        primary = chosen,
                        secondary = compatibleSecondary(chosen, curCfg),
                        event = AtmosphereTriggerEvent.AMBIENT_ROTATION,
                        priorityRank = AtmosphereTriggerEvent.AMBIENT_ROTATION.priorityRank,
                        isPreview = false,
                        durationSec = custom.durationSec,
                        intensityMult = 0.88f,
                        reason = "Ambient · ${chosen.label}",
                        custom = custom,
                        nowMs = SystemClock.uptimeMillis()
                    )
                    maybeReactPetToAtmosphere(chosen, AtmosphereTriggerEvent.AMBIENT_ROTATION, isSafetyThermal = false)
                }
            }
        }
    }

    internal fun thermalBandForTest(): Int = currentThermalBand

    companion object {
        private val THERMAL_EVENTS = setOf(
            AtmosphereTriggerEvent.BATTERY_TEMP_WARM,
            AtmosphereTriggerEvent.BATTERY_TEMP_HOT,
            AtmosphereTriggerEvent.BATTERY_TEMP_CRITICAL
        )

        fun computeNextThermalBand(
            prevBand: Int,
            tempC: Float,
            warmC: Float,
            hotC: Float,
            critC: Float,
            hysteresisC: Float
        ): Int = when (prevBand) {
            3 -> when {
                tempC >= critC - hysteresisC -> 3
                tempC >= hotC - hysteresisC -> 2
                tempC >= warmC - hysteresisC -> 1
                else -> 0
            }
            2 -> when {
                tempC >= critC -> 3
                tempC >= hotC - hysteresisC -> 2
                tempC >= warmC - hysteresisC -> 1
                else -> 0
            }
            1 -> when {
                tempC >= critC -> 3
                tempC >= hotC -> 2
                tempC >= warmC - hysteresisC -> 1
                else -> 0
            }
            else -> when {
                tempC >= critC -> 3
                tempC >= hotC -> 2
                tempC >= warmC -> 1
                else -> 0
            }
        }
    }
}
