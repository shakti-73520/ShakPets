/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import com.example.pet.PetSim
import com.example.pet.pack.PackManifest
import com.example.pet.pack.PackStates
import com.example.pet.pack.SpritePetArt

/**
 * Maps utility companion events to Picture Pet Pack animations & states with safe multi-step
 * fallbacks so missing animations never crash or freeze any imported pack.
 */
object PetPackAnimationMapper {

    enum class UtilityAnimKey(
        val candidates: List<String>,
        val stateFallback: String
    ) {
        NORMAL_CHARGING(listOf("happy", "idle"), PackStates.IDLE),
        FULL_CHARGE(listOf("celebrate", "attention", "happy"), PackStates.ATTENTION),
        CHARGING_REMINDER(listOf("attention", "working", "thinking"), PackStates.ATTENTION),
        LOW_BATTERY(listOf("sad", "dizzy", "yawn", "thinking"), PackStates.THINKING),
        CRITICAL_BATTERY(listOf("angry", "annoyed", "error", "attention"), PackStates.ERROR),
        OVERHEATING(listOf("dizzy", "angry", "annoyed", "error"), PackStates.ERROR),
        FOCUS_SESSION(listOf("working", "thinking"), PackStates.WORKING),
        FOCUS_COMPLETION(listOf("celebrate", "attention", "happy"), PackStates.ATTENTION),
        HYDRATION(listOf("eat", "happy", "wave"), PackStates.ATTENTION),
        EYE_BREAK(listOf("sleep", "sleeping", "yawn", "idle"), PackStates.SLEEPING),
        MUSIC(listOf("dance", "juggling", "happy"), PackStates.IDLE),
        DANCE_BOUNCE(listOf("bounce", "dance", "hop", "happy", "juggling", "idle"), PackStates.IDLE),
        DANCE_JUMP(listOf("jump", "hop", "dance", "bounce", "happy", "attention"), PackStates.ATTENTION),
        DANCE_GROOVE(listOf("dance", "juggling", "happy", "wave", "idle"), PackStates.IDLE),
        DANCE_DROP(listOf("special", "celebrate", "dance", "jump", "attention", "happy"), PackStates.ATTENTION),
        NOTIFICATION(listOf("notification", "attention", "wave"), PackStates.NOTIFICATION),

        // Living Pet & Bathroom & Motion Sense 2.0 aliases (with automatic procedural/idle fallback)
        BATHROOM_PEE(listOf("pee", "bathroom", "yawn", "thinking", "idle"), PackStates.THINKING),
        BATHROOM_POOP(listOf("poop", "bathroom", "thinking", "angry", "idle"), PackStates.THINKING),
        CLEAN_REACT(listOf("clean", "happy", "celebrate", "attention", "idle"), PackStates.ATTENTION),
        STRETCH_WAKE(listOf("wake", "waking", "stretch", "yawn", "happy", "idle"), PackStates.WAKING),
        GROOM_IDLE(listOf("groom", "scratch", "happy", "idle"), PackStates.IDLE),
        MOTION_TILT_LEFT(listOf("tilt_left", "lean", "balance", "roam", "idle"), PackStates.IDLE),
        MOTION_TILT_RIGHT(listOf("tilt_right", "lean", "balance", "roam", "idle"), PackStates.IDLE),
        MOTION_SPIN(listOf("spin", "rotate", "dance", "happy", "idle"), PackStates.IDLE),
        MOTION_UPSIDE_DOWN(listOf("upside_down", "surprised", "dizzy", "balance", "error"), PackStates.THINKING),
        MOTION_STUMBLE(listOf("stumble", "fall", "recover", "surprised", "dizzy", "error"), PackStates.ERROR),

        // Full-Screen Atmosphere reaction fallbacks
        ATMOSPHERE_RAIN(listOf("shiver", "umbrella", "surprised", "thinking", "idle"), PackStates.THINKING),
        ATMOSPHERE_STORM(listOf("surprised", "dizzy", "attention", "error"), PackStates.ATTENTION),
        ATMOSPHERE_WOW(listOf("celebrate", "happy", "attention", "wave", "idle"), PackStates.ATTENTION)
    }

    /**
     * Resolves the concrete animation name or state key available inside [manifest],
     * guaranteeing a valid, non-crashing fallback (`manifest.idle.name` in worst case).
     */
    internal fun resolveForManifest(manifest: PackManifest, key: UtilityAnimKey): String {
        for (candidate in key.candidates) {
            if (candidate in manifest.animations) return candidate
            if (manifest.move(candidate).isNotEmpty()) return candidate
            if (manifest.reaction(candidate).isNotEmpty()) return candidate
            if (!manifest.states[candidate].isNullOrEmpty()) return candidate
        }
        val stateChain = listOf(key.stateFallback) + PackStates.FALLBACK[key.stateFallback].orEmpty()
        for (state in stateChain) {
            if (!manifest.states[state].isNullOrEmpty()) return state
        }
        return manifest.idle.name
    }

    /**
     * Triggers the resolved picture-pack animation/state cleanly on [sim] if it currently uses a pack.
     */
    internal fun applyToSim(sim: PetSim, key: UtilityAnimKey, durationMs: Long = 3500L) {
        val spriteArt = sim.art as? SpritePetArt ?: return
        val resolved = resolveForManifest(spriteArt.m, key)
        sim.remote(resolved, durationMs)
    }

    /**
     * Updates the ongoing ambient pack state override (e.g. working during Focus, or clearing back to null).
     */
    internal fun setAmbientPackState(sim: PetSim, state: String?) {
        sim.packStateOverride = state
        sim.poke()
    }
}
