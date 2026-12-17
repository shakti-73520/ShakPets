/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.context

import org.json.JSONObject

enum class ForegroundAppCategory(val id: String, val label: String) {
    READING_BROWSER("reading", "Reading & Browsing"),
    GAMING_VIDEO("gaming_video", "Gaming & Video"),
    OTHER("other", "General")
}

data class AppContextSettings(
    val enabled: Boolean = false,
    val readingReactionEnabled: Boolean = true,
    val gamingVideoReactionEnabled: Boolean = true,
    val lateNightReactionEnabled: Boolean = true,
    val lateNightStartHour: Int = 23,
    val lateNightEndHour: Int = 5,
    val cooldownMin: Int = 5 // 2, 5, 10, 15
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("en", enabled)
        put("read", readingReactionEnabled)
        put("game", gamingVideoReactionEnabled)
        put("night", lateNightReactionEnabled)
        put("nStart", lateNightStartHour)
        put("nEnd", lateNightEndHour)
        put("cd", cooldownMin)
    }

    companion object {
        val COOLDOWN_CHOICES = listOf(2, 5, 10, 15)

        fun fromJson(o: JSONObject?): AppContextSettings {
            if (o == null) return AppContextSettings()
            return AppContextSettings(
                enabled = o.optBoolean("en", false),
                readingReactionEnabled = o.optBoolean("read", true),
                gamingVideoReactionEnabled = o.optBoolean("game", true),
                lateNightReactionEnabled = o.optBoolean("night", true),
                lateNightStartHour = o.optInt("nStart", 23).coerceIn(19, 23),
                lateNightEndHour = o.optInt("nEnd", 5).coerceIn(3, 7),
                cooldownMin = o.optInt("cd", 5).coerceIn(2, 15)
            )
        }
    }
}
