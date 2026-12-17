/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.chaos

import com.example.pet.PetKind
import org.json.JSONObject

data class ChaosSettings(
    val enabled: Boolean = true,
    val parkourPortalsEnabled: Boolean = true,
    val superpowersEnabled: Boolean = true,
    val arcadeTargetsEnabled: Boolean = true,
    val evolutionAuraEnabled: Boolean = true,
    val toyboxEnabled: Boolean = true,
    val footprintTrailsEnabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("en", enabled)
        put("park", parkourPortalsEnabled)
        put("pow", superpowersEnabled)
        put("arc", arcadeTargetsEnabled)
        put("aura", evolutionAuraEnabled)
        put("toy", toyboxEnabled)
        put("trail", footprintTrailsEnabled)
    }

    companion object {
        fun fromJson(o: JSONObject?): ChaosSettings {
            if (o == null) return ChaosSettings()
            return ChaosSettings(
                enabled = o.optBoolean("en", true),
                parkourPortalsEnabled = o.optBoolean("park", true),
                superpowersEnabled = o.optBoolean("pow", true),
                arcadeTargetsEnabled = o.optBoolean("arc", true),
                evolutionAuraEnabled = o.optBoolean("aura", true),
                toyboxEnabled = o.optBoolean("toy", true),
                footprintTrailsEnabled = o.optBoolean("trail", true)
            )
        }
    }
}

enum class ChaosPowerKind(val label: String, val emoji: String) {
    TORNADO("Tornado Spin", "🌪️"),
    GIANT("Giant Mode", "🦖"),
    TINY("Tiny Mode", "🔬"),
    EARTHQUAKE("Earthquake Stomp", "💥"),
    ARCADE_WAVE("Arcade Battle", "👾"),
    BUBBLE_TRAP("Bubble Trap", "🫧"),
    GRAVITY_MAGNET("Gravity Magnet", "🌀"),
    PARKOUR_PORTALS("Trampoline & Portals", "🦘"),
    SUPER_AURA("Evolution Aura", "⚡")
}

data class ArcadeTarget(
    val id: Int,
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val radiusDp: Float = 16f
)

data class ArcadeBeam(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val colorHex: Long,
    val alpha: Float
)

data class TrailPoint(
    val x: Float,
    val y: Float,
    val alpha: Float,
    val kind: PetKind
)

data class ChaosOverlayState(
    val active: Boolean = false,
    val trampolineActive: Boolean = false,
    val trampolineX: Float = 0f,
    val trampolineY: Float = 0f,
    val portalsActive: Boolean = false,
    val portalLeftY: Float = 0f,
    val portalRightY: Float = 0f,
    val portalPhase: Float = 0f,
    val targets: List<ArcadeTarget> = emptyList(),
    val beams: List<ArcadeBeam> = emptyList(),
    val comboCount: Int = 0,
    val magnetActive: Boolean = false,
    val magnetX: Float = 0f,
    val magnetY: Float = 0f,
    val magnetRotDeg: Float = 0f,
    val shockwaveActive: Boolean = false,
    val shockwaveX: Float = 0f,
    val shockwaveY: Float = 0f,
    val shockwaveRadius: Float = 0f,
    val shockwaveAlpha: Float = 0f,
    val tornadoActive: Boolean = false,
    val tornadoX: Float = 0f,
    val tornadoY: Float = 0f,
    val tornadoPhase: Float = 0f,
    val trails: List<TrailPoint> = emptyList(),
    val themeKind: PetKind = PetKind.GEMMY
) {
    val hasVisuals: Boolean
        get() = trampolineActive || portalsActive || targets.isNotEmpty() || beams.isNotEmpty() ||
            magnetActive || shockwaveActive || tornadoActive || trails.isNotEmpty()
}
