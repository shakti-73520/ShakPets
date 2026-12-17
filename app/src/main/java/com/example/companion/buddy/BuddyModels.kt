/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.buddy

import com.example.pet.PetKind
import org.json.JSONObject

enum class BuddyFrequency(val id: String, val label: String, val intervalMs: Long) {
    RARE("rare", "Rare", 42_000L),
    NORMAL("normal", "Normal", 24_000L),
    LIVELY("lively", "Lively", 13_000L);

    companion object {
        fun of(id: String?): BuddyFrequency = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class BuddyInteractionType {
    TALKING,
    PLAYING_CHASE,
    PLAYING_FOOTBALL,
    PLAYING_CATCH,
    PLAYING_YARN,
    RACING,
    TUG_OF_WAR,
    DANCING_TOGETHER,
    PLAY_FIGHTING,
    WALKING_CLIMBING_TOGETHER,
    LOVING_HIGH_FIVE,
    SHARING_TREAT
}

enum class BuddyArenaKind {
    NONE,
    RACE_TRACK,
    FOOTBALL_PITCH,
    TUG_OF_WAR,
    TAG_INDICATOR,
    COMIC_BURST
}

data class BuddyArenaState(
    val active: Boolean = false,
    val kind: BuddyArenaKind = BuddyArenaKind.NONE,
    val startX: Float = 0f,
    val finishX: Float = 0f,
    val lane1Y: Float = 0f,
    val lane2Y: Float = 0f,
    val goRight: Boolean = true,
    val bannerText: String = "",
    val leftGoalX: Float = 0f,
    val rightGoalX: Float = 0f,
    val goalTopY: Float = 0f,
    val goalBottomY: Float = 0f,
    val scoreLeft: Int = 0,
    val scoreRight: Int = 0,
    val ropeLeftX: Float = 0f,
    val ropeLeftY: Float = 0f,
    val ropeRightX: Float = 0f,
    val ropeRightY: Float = 0f,
    val ropeKnotX: Float = 0f,
    val ropeCenterX: Float = 0f,
    val ropeWinOffset: Float = 0f,
    val trophyX: Float = 0f,
    val trophyY: Float = 0f,
    val showTrophy: Boolean = false
)

enum class BuddyToyKind {
    SOCCER_BALL,
    BEACH_BALL,
    YARN_BALL,
    STAR_DISC,
    COOKIE_TREAT
}

data class BuddyToyState(
    val active: Boolean = false,
    val kind: BuddyToyKind = BuddyToyKind.SOCCER_BALL,
    val x: Float = 0f,
    val y: Float = 0f,
    val rotDeg: Float = 0f,
    val radiusDp: Float = 13f,
    val biteStage: Int = 0,
    val trailPoints: List<Pair<Float, Float>> = emptyList()
)

data class BuddySettings(
    val enabled: Boolean = false,
    val buddyKind: PetKind = PetKind.MOCHI,
    val buddyPackId: String? = null,
    val buddyPalette: Int = 0,
    val buddySizeScale: Float = 0.78f, // 0.60f .. 1.00f
    val frequency: BuddyFrequency = BuddyFrequency.NORMAL,
    val talkingEnabled: Boolean = true,
    val playingChasingEnabled: Boolean = true,
    val dancingTogetherEnabled: Boolean = true,
    val playFightingEnabled: Boolean = true,
    val walkingClimbingTogetherEnabled: Boolean = true,
    val lovingCaringEnabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("en", enabled)
        put("kind", buddyKind.id)
        put("pack", buddyPackId ?: "")
        put("pal", buddyPalette)
        put("scale", buddySizeScale.toDouble())
        put("freq", frequency.id)
        put("talk", talkingEnabled)
        put("play", playingChasingEnabled)
        put("dance", dancingTogetherEnabled)
        put("fight", playFightingEnabled)
        put("climb", walkingClimbingTogetherEnabled)
        put("love", lovingCaringEnabled)
    }

    companion object {
        fun fromJson(o: JSONObject?): BuddySettings {
            if (o == null) return BuddySettings()
            val pack = o.optString("pack", "").ifBlank { null }
            return BuddySettings(
                enabled = o.optBoolean("en", false),
                buddyKind = PetKind.of(o.optString("kind", PetKind.MOCHI.id)),
                buddyPackId = pack,
                buddyPalette = o.optInt("pal", 0).coerceIn(0, 3),
                buddySizeScale = o.optDouble("scale", 0.78).toFloat().coerceIn(0.60f, 1.00f),
                frequency = BuddyFrequency.of(o.optString("freq", BuddyFrequency.NORMAL.id)),
                talkingEnabled = o.optBoolean("talk", true),
                playingChasingEnabled = o.optBoolean("play", true),
                dancingTogetherEnabled = o.optBoolean("dance", true),
                playFightingEnabled = o.optBoolean("fight", true),
                walkingClimbingTogetherEnabled = o.optBoolean("climb", true),
                lovingCaringEnabled = o.optBoolean("love", true)
            )
        }
    }
}
