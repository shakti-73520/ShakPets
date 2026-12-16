/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.life

import com.example.pet.PetKind
import org.json.JSONArray
import org.json.JSONObject

/** Touch hit zone on the pet body, computed from normalized coordinates around body center. */
enum class TouchZone {
    HEAD,
    BELLY,
    LEFT_SIDE,
    RIGHT_SIDE,
    TAIL_OR_EAR,
    GENERAL
}

enum class BathroomKind {
    PEE,
    POOP
}

enum class LivingFrequency(val id: String, val label: String, val multiplier: Float) {
    OFF("off", "Off", 0f),
    RARE("rare", "Rare", 1.8f),
    NORMAL("normal", "Normal", 1.0f),
    OFTEN("often", "Often", 0.55f);

    companion object {
        fun of(id: String?): LivingFrequency = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class LivingIntensity(val id: String, val label: String) {
    GENTLE("gentle", "Gentle"),
    PLAYFUL("playful", "Playful"),
    EXPRESSIVE("expressive", "Expressive");

    companion object {
        fun of(id: String?): LivingIntensity = entries.firstOrNull { it.id == id } ?: PLAYFUL
    }
}

enum class LivingDailyHabit(val id: String, val label: String) {
    STRETCH("stretch", "Stretch"),
    GROOM("groom", "Groom & Scratch"),
    HICCUP("hiccup", "Hiccup"),
    SNEEZE("sneeze", "Sneeze"),
    SHIVER("shiver", "Shiver"),
    SIT_REST("sit", "Sit & Rest"),
    PEEK_EDGE("peek", "Peek & Glance"),
    STUMBLE_RECOVER("stumble", "Clumsy Stumble")
}

/**
 * Interactive puddle or poop dropped by the pet, stored in normalized screen coordinates [fx, fy]
 * so it persists cleanly across orientation changes and service restarts until faded or tap-cleaned.
 */
data class ActiveMessItem(
    val id: String,
    val kind: BathroomKind,
    val petKind: PetKind,
    val fx: Float,
    val fy: Float,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val hasFlies: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("kind", kind.name)
        put("pet", petKind.id)
        put("fx", fx.toDouble())
        put("fy", fy.toDouble())
        put("at", createdAtMs)
        put("exp", expiresAtMs)
        put("flies", hasFlies)
    }

    companion object {
        fun fromJson(o: JSONObject?): ActiveMessItem? {
            if (o == null) return null
            val id = o.optString("id", "").takeIf { it.isNotBlank() } ?: return null
            val kind = runCatching { BathroomKind.valueOf(o.optString("kind", "PEE")) }.getOrDefault(BathroomKind.PEE)
            val pet = PetKind.of(o.optString("pet", PetKind.GEMMY.id))
            return ActiveMessItem(
                id = id,
                kind = kind,
                petKind = pet,
                fx = o.optDouble("fx", 0.5).toFloat().coerceIn(0.08f, 0.92f),
                fy = o.optDouble("fy", 0.65).toFloat().coerceIn(0.15f, 0.92f),
                createdAtMs = o.optLong("at", 0L),
                expiresAtMs = o.optLong("exp", 0L),
                hasFlies = o.optBoolean("flies", false)
            )
        }
    }
}

/** Persisted living-pet biological & cleanliness runtime state across service restarts. */
data class LivingPetRuntimeState(
    val lastUrinateMs: Long = 0L,
    val lastPoopMs: Long = 0L,
    val cleanlinessPct: Int = 100,
    val hungerPct: Int = 80,
    val lastFedMs: Long = 0L,
    val treatsInWindow: Int = 0,
    val treatWindowStartMs: Long = 0L,
    val activeMesses: List<ActiveMessItem> = emptyList()
) {
    fun toJson(): String = JSONObject().apply {
        put("lastPee", lastUrinateMs)
        put("lastPoop", lastPoopMs)
        put("clean", cleanlinessPct.coerceIn(0, 100))
        put("hunger", hungerPct.coerceIn(0, 100))
        put("lastFed", lastFedMs)
        put("treats", treatsInWindow)
        put("treatWin", treatWindowStartMs)
        put("messes", JSONArray().apply { activeMesses.forEach { put(it.toJson()) } })
    }.toString()

    companion object {
        fun fromJson(raw: String?): LivingPetRuntimeState {
            if (raw.isNullOrBlank()) return LivingPetRuntimeState()
            return runCatching {
                val o = JSONObject(raw)
                val list = ArrayList<ActiveMessItem>()
                o.optJSONArray("messes")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        ActiveMessItem.fromJson(arr.optJSONObject(i))?.let { list.add(it) }
                    }
                }
                LivingPetRuntimeState(
                    lastUrinateMs = o.optLong("lastPee", 0L),
                    lastPoopMs = o.optLong("lastPoop", 0L),
                    cleanlinessPct = o.optInt("clean", 100).coerceIn(0, 100),
                    hungerPct = o.optInt("hunger", 80).coerceIn(0, 100),
                    lastFedMs = o.optLong("lastFed", 0L),
                    treatsInWindow = o.optInt("treats", 0).coerceIn(0, 20),
                    treatWindowStartMs = o.optLong("treatWin", 0L),
                    activeMesses = list
                )
            }.getOrDefault(LivingPetRuntimeState())
        }
    }
}

/** User preferences for Living Pet Behaviours, nested cleanly inside [com.example.companion.CompanionSettings]. */
data class LivingPetSettings(
    val enabled: Boolean = true,
    val bathroomEnabled: Boolean = true,
    val urinationEnabled: Boolean = true,
    val defecationEnabled: Boolean = true,
    val bathroomFrequency: LivingFrequency = LivingFrequency.NORMAL,
    val autoCleanSec: Int = 90, // 0 = persist until user taps to clean
    val pokeZonesEnabled: Boolean = true,
    val dailyLifeEnabled: Boolean = true,
    val feedingNeedsEnabled: Boolean = true,
    val cleanlinessEnabled: Boolean = true,
    val personalityStrength: LivingIntensity = LivingIntensity.PLAYFUL,
    val effectsEnabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("on", enabled)
        put("bath", bathroomEnabled)
        put("pee", urinationEnabled)
        put("poop", defecationEnabled)
        put("bFreq", bathroomFrequency.id)
        put("autoClean", autoCleanSec)
        put("pokeZ", pokeZonesEnabled)
        put("daily", dailyLifeEnabled)
        put("feed", feedingNeedsEnabled)
        put("clean", cleanlinessEnabled)
        put("pers", personalityStrength.id)
        put("fx", effectsEnabled)
    }

    companion object {
        val AUTO_CLEAN_OPTIONS = listOf(45, 90, 180, 0) // 0 = tap only

        fun fromJson(o: JSONObject?): LivingPetSettings {
            if (o == null) return LivingPetSettings()
            return LivingPetSettings(
                enabled = o.optBoolean("on", true),
                bathroomEnabled = o.optBoolean("bath", true),
                urinationEnabled = o.optBoolean("pee", true),
                defecationEnabled = o.optBoolean("poop", true),
                bathroomFrequency = LivingFrequency.of(o.optString("bFreq", "normal")),
                autoCleanSec = o.optInt("autoClean", 90).coerceIn(0, 600),
                pokeZonesEnabled = o.optBoolean("pokeZ", true),
                dailyLifeEnabled = o.optBoolean("daily", true),
                feedingNeedsEnabled = o.optBoolean("feed", true),
                cleanlinessEnabled = o.optBoolean("clean", true),
                personalityStrength = LivingIntensity.of(o.optString("pers", "playful")),
                effectsEnabled = o.optBoolean("fx", true)
            )
        }
    }
}
