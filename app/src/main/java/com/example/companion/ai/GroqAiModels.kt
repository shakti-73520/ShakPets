/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.ai

import com.example.pet.Mood
import com.example.pet.PetKind
import org.json.JSONObject

enum class GroqModel(val id: String, val label: String) {
    LLAMA_3_1_8B_INSTANT("llama-3.1-8b-instant", "Llama 3.1 8B (Fast)"),
    LLAMA_3_3_70B_VERSATILE("llama-3.3-70b-versatile", "Llama 3.3 70B (Rich)"),
    LLAMA_4_SCOUT("meta-llama/llama-4-scout-17b-16e-instruct", "Llama 4 Scout"),
    GPT_OSS_20B("openai/gpt-oss-20b", "GPT-OSS 20B"),
    QWEN3_32B("qwen/qwen3-32b", "Qwen 3 32B");

    companion object {
        fun of(id: String?): GroqModel = entries.firstOrNull { it.id == id } ?: LLAMA_3_1_8B_INSTANT

        fun labelOf(id: String?): String {
            val clean = id?.trim().orEmpty()
            if (clean.isEmpty()) return LLAMA_3_1_8B_INSTANT.label
            return entries.firstOrNull { it.id == clean }?.label ?: clean.substringAfterLast('/')
        }
    }
}

enum class AiTone(val id: String, val label: String, val styleHint: String) {
    PLAYFUL("playful", "Playful & Cute", "Cute, lively, warm pocket pet with playful personality."),
    WITTY("witty", "Witty & Jokes", "Clever, light-hearted pocket companion with tiny fresh jokes."),
    CALM("calm", "Calm & Cozy", "Soothing, comforting, gentle companion tone."),
    COACH("coach", "Helpful Buddy", "Cheerful, encouraging study and wellness buddy.");

    companion object {
        fun of(id: String?): AiTone = entries.firstOrNull { it.id == id } ?: PLAYFUL
    }
}

enum class AiTriggerCategory(val label: String) {
    IDLE_CONTEXTUAL("Idle & Jokes"),
    BATTERY_THERMAL("Battery & Heat"),
    ATMOSPHERE("Screen Atmosphere"),
    FOCUS_WELLNESS("Focus & Wellness"),
    LIVING_INTERACTION("Pet Care & Return")
}

data class GroqAiSettings(
    val enabled: Boolean = false,
    val apiKey: String = "",
    val modelId: String = GroqModel.LLAMA_3_1_8B_INSTANT.id,
    val tone: AiTone = AiTone.PLAYFUL,
    val contextualIdleEnabled: Boolean = true,
    val batteryReactionsEnabled: Boolean = true,
    val atmosphereReactionsEnabled: Boolean = true,
    val focusWellnessEnabled: Boolean = true,
    val livingReactionsEnabled: Boolean = true,
    val buddyDirectorEnabled: Boolean = true,
    val minCooldownSec: Int = 90, // 30, 60, 90, 180, 300
    val avoidBatterySaver: Boolean = true
) {
    val hasKey: Boolean get() = apiKey.trim().isNotEmpty()

    fun supportsCategory(cat: AiTriggerCategory): Boolean = when (cat) {
        AiTriggerCategory.IDLE_CONTEXTUAL -> contextualIdleEnabled
        AiTriggerCategory.BATTERY_THERMAL -> batteryReactionsEnabled
        AiTriggerCategory.ATMOSPHERE -> atmosphereReactionsEnabled
        AiTriggerCategory.FOCUS_WELLNESS -> focusWellnessEnabled
        AiTriggerCategory.LIVING_INTERACTION -> livingReactionsEnabled
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("en", enabled)
        put("key", apiKey)
        put("mod", modelId)
        put("tone", tone.id)
        put("idle", contextualIdleEnabled)
        put("bat", batteryReactionsEnabled)
        put("atm", atmosphereReactionsEnabled)
        put("foc", focusWellnessEnabled)
        put("liv", livingReactionsEnabled)
        put("bDir", buddyDirectorEnabled)
        put("cd", minCooldownSec)
        put("sav", avoidBatterySaver)
    }

    companion object {
        val COOLDOWN_CHOICES = listOf(30, 60, 90, 180, 300)
        const val CONSOLE_KEYS_URL = "https://console.groq.com/keys"

        fun fromJson(o: JSONObject?): GroqAiSettings {
            if (o == null) return GroqAiSettings()
            return GroqAiSettings(
                enabled = o.optBoolean("en", false),
                apiKey = o.optString("key", ""),
                modelId = o.optString("mod", GroqModel.LLAMA_3_1_8B_INSTANT.id)
                    .ifBlank { GroqModel.LLAMA_3_1_8B_INSTANT.id },
                tone = AiTone.of(o.optString("tone", AiTone.PLAYFUL.id)),
                contextualIdleEnabled = o.optBoolean("idle", true),
                batteryReactionsEnabled = o.optBoolean("bat", true),
                atmosphereReactionsEnabled = o.optBoolean("atm", true),
                focusWellnessEnabled = o.optBoolean("foc", true),
                livingReactionsEnabled = o.optBoolean("liv", true),
                buddyDirectorEnabled = o.optBoolean("bDir", true),
                minCooldownSec = o.optInt("cd", 90).coerceIn(20, 600),
                avoidBatterySaver = o.optBoolean("sav", true)
            )
        }
    }
}

data class PetAiPromptContext(
    val category: AiTriggerCategory,
    val eventSummary: String,
    val petName: String,
    val petKind: PetKind,
    val mood: Mood,
    val timeOfDayLabel: String,
    val batteryPct: Int = -1,
    val isCharging: Boolean = false,
    val tempC: Float = 0f,
    val activeAtmosphereName: String? = null
)

data class BuddyAiDirective(
    val action: com.example.companion.buddy.BuddyInteractionType,
    val primaryLine: String? = null,
    val buddyLine: String? = null
)

data class GroqTestResult(
    val success: Boolean,
    val httpCode: Int = 0,
    val latencyMs: Long = 0L,
    val statusText: String,
    val replyPreview: String? = null,
    val resolvedModelId: String? = null
)
