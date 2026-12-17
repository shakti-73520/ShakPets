/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.companion.PetEventManager
import com.example.companion.buddy.BuddyFrequency
import com.example.companion.buddy.BuddyInteractionType
import com.example.pet.PetKind
import com.example.pet.PetLook
import com.example.pet.PetPreview
import com.example.pet.PetSettings
import com.example.pet.pack.PetPacks
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BuddySettingsCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val b = settings.companion.buddy
    val packs by PetPacks.packs.collectAsState()

    val buddyLabel = if (b.buddyKind == PetKind.PACK) {
        packs.firstOrNull { it.id == b.buddyPackId }?.name ?: "Pack"
    } else {
        b.buddyKind.id.replaceFirstChar { it.uppercase() }
    }

    ExpandableQuiltedSectionCard(
        title = "🐾 Multi-Pet Buddy Ecosystem",
        summary = "Real body collision, 2-lane race, football match, tug-of-war, song-sync dance & more",
        badgeText = if (b.enabled) "$buddyLabel • ${b.frequency.label}" else "Off",
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "card_buddy_ecosystem"
    ) {
        PetSwitchRow(
            title = "Enable 2nd companion pet",
            subtitle = "Spawns a smaller buddy pet with its own speech bubbles and touch interactions.",
            checked = b.enabled,
            testTag = "switch_buddy_enabled",
            onCheckedChange = { v ->
                onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(enabled = v))) }
            }
        )

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PetPreview(
                kind = b.buddyKind,
                look = PetLook(palette = b.buddyPalette),
                packId = b.buddyPackId,
                modifier = Modifier.size(64.dp),
                interactive = true
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Buddy: $buddyLabel",
                    fontFamily = JakartaFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Text(
                    text = "Size: ${(b.buddySizeScale * 100f).roundToInt()}% of primary pet",
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.sp,
                    color = AppColors.textMuted
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        SectionLabel("Choose buddy pet")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PetKind.drawn.forEach { kind ->
                val kindName = kind.id.replaceFirstChar { it.uppercase() }
                StitchedChoiceChip(
                    label = "${kind.emoji} $kindName",
                    selected = b.buddyKind == kind,
                    onClick = {
                        onUpdate {
                            it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(buddyKind = kind, buddyPackId = null)))
                        }
                    },
                    modifier = Modifier.testTag("buddy_kind_${kind.id}")
                )
            }
            packs.forEach { pack ->
                StitchedChoiceChip(
                    label = "🖼️ ${pack.name}",
                    selected = b.buddyKind == PetKind.PACK && b.buddyPackId == pack.id,
                    onClick = {
                        onUpdate {
                            it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(buddyKind = PetKind.PACK, buddyPackId = pack.id)))
                        }
                    },
                    modifier = Modifier.testTag("buddy_pack_${pack.id}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        SectionLabel("Buddy size (${(b.buddySizeScale * 100f).roundToInt()}%)")
        TactileSlider(
            value = b.buddySizeScale,
            onValueChange = { v ->
                onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(buddySizeScale = v.coerceIn(0.60f, 1.00f)))) }
            },
            valueRange = 0.60f..1.00f
        )

        Spacer(Modifier.height(8.dp))
        SectionLabel("Ecosystem activity")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BuddyFrequency.entries.forEach { freq ->
                StitchedChoiceChip(
                    label = freq.label,
                    selected = b.frequency == freq,
                    onClick = {
                        onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(frequency = freq))) }
                    },
                    modifier = Modifier.testTag("buddy_freq_${freq.id}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PetSwitchRow(
                title = "Talking & banter",
                subtitle = "Two-way speech bubble conversations between both pets.",
                checked = b.talkingEnabled,
                testTag = "switch_buddy_talk",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(talkingEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Playing, football & games",
                subtitle = "Real race track, football match with goals, tug-of-war rope, catch, yarn & tag.",
                checked = b.playingChasingEnabled,
                testTag = "switch_buddy_play",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(playingChasingEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Dancing together",
                subtitle = "Synchronized dance parties and mirroring music dances.",
                checked = b.dancingTogetherEnabled,
                testTag = "switch_buddy_dance",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(dancingTogetherEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Play-fighting",
                subtitle = "Playful dashes, comic bumps, dizzy spins, and making up.",
                checked = b.playFightingEnabled,
                testTag = "switch_buddy_fight",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(playFightingEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Walking & climbing together",
                subtitle = "Strolling and climbing screen edges side by side.",
                checked = b.walkingClimbingTogetherEnabled,
                testTag = "switch_buddy_climb",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(walkingClimbingTogetherEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Loving, caring & sharing",
                subtitle = "High-fives, heart bursts, sharing treats, comforting & napping together.",
                checked = b.lovingCaringEnabled,
                testTag = "switch_buddy_love",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(lovingCaringEnabled = v))) } }
            )
        }

        Spacer(Modifier.height(12.dp))
        SectionLabel("Test & Play Buddy Activities")
        Spacer(Modifier.height(6.dp))
        val testActions = listOf(
            "🏁 Race" to BuddyInteractionType.RACING,
            "⚽ Football" to BuddyInteractionType.PLAYING_FOOTBALL,
            "🪢 Pull Rope" to BuddyInteractionType.TUG_OF_WAR,
            "💃 Dance" to BuddyInteractionType.DANCING_TOGETHER,
            "🧶 Yarn Ball" to BuddyInteractionType.PLAYING_YARN,
            "🌟 Catch" to BuddyInteractionType.PLAYING_CATCH,
            "🏃 Tag Chase" to BuddyInteractionType.PLAYING_CHASE,
            "💥 Play-Fight" to BuddyInteractionType.PLAY_FIGHTING,
            "🧗 Climb" to BuddyInteractionType.WALKING_CLIMBING_TOGETHER,
            "💖 High-Five" to BuddyInteractionType.LOVING_HIGH_FIVE,
            "🍪 Share Treat" to BuddyInteractionType.SHARING_TREAT,
            "💬 Talk" to BuddyInteractionType.TALKING
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            testActions.forEach { (label, actionType) ->
                StitchedChoiceChip(
                    label = label,
                    selected = false,
                    onClick = {
                        if (!b.enabled) {
                            onUpdate { it.copy(companion = it.companion.copy(buddy = it.companion.buddy.copy(enabled = true))) }
                        }
                        PetEventManager.triggerBuddyActivity(actionType)
                    },
                    modifier = Modifier.testTag("buddy_test_${actionType.name.lowercase()}")
                )
            }
        }
    }
}
