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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.companion.PetEventManager
import com.example.companion.chaos.ChaosPowerKind
import com.example.pet.PetSettings

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChaosSettingsCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val ch = settings.companion.chaos
    ExpandableQuiltedSectionCard(
        title = "⚡ Chaos, Parkour & Superpowers",
        summary = "Trampolines, portals, arcade zaps, giant/tiny, bubble trap & trails",
        badgeText = if (ch.enabled) "Active" else "Off",
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "card_chaos_powers"
    ) {
        PetSwitchRow(
            title = "Enable Chaos & Superpowers",
            subtitle = "Activates pet-specific parkour, superpowers, arcade waves, aura & trails.",
            checked = ch.enabled,
            testTag = "switch_chaos_enabled",
            onCheckedChange = { v ->
                onUpdate { it.copy(companion = it.companion.copy(chaos = it.companion.chaos.copy(enabled = v))) }
            }
        )

        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PetSwitchRow(
                title = "1. Screen-edge trampolines & portals",
                subtitle = "Spawns bounce pads for triple-flips and left/right edge warp portals.",
                checked = ch.parkourPortalsEnabled,
                testTag = "switch_chaos_parkour",
                onCheckedChange = { v ->
                    onUpdate { it.copy(companion = it.companion.copy(chaos = it.companion.chaos.copy(parkourPortalsEnabled = v))) }
                }
            )
            PetSwitchRow(
                title = "2. Superpowers (Tornado, Giant/Tiny, Quake)",
                subtitle = "Cyclone spins, giant/tiny size potions, and shockwave stomps.",
                checked = ch.superpowersEnabled,
                testTag = "switch_chaos_superpowers",
                onCheckedChange = { v ->
                    onUpdate { it.copy(companion = it.companion.copy(chaos = it.companion.chaos.copy(superpowersEnabled = v))) }
                }
            )
            PetSwitchRow(
                title = "3. Mini Arcade Target Battle",
                subtitle = "Spawns floating targets that your pet zaps with energy beams & combo score.",
                checked = ch.arcadeTargetsEnabled,
                testTag = "switch_chaos_arcade",
                onCheckedChange = { v ->
                    onUpdate { it.copy(companion = it.companion.copy(chaos = it.companion.chaos.copy(arcadeTargetsEnabled = v))) }
                }
            )
            PetSwitchRow(
                title = "4. Pet Evolution & Aura",
                subtitle = "Glowing pet-colored overdrive aura when hyped, dancing, or battling.",
                checked = ch.evolutionAuraEnabled,
                testTag = "switch_chaos_aura",
                onCheckedChange = { v ->
                    onUpdate { it.copy(companion = it.companion.copy(chaos = it.companion.chaos.copy(evolutionAuraEnabled = v))) }
                }
            )
            PetSwitchRow(
                title = "5. Physics Toybox (Bubble & Magnet)",
                subtitle = "Float inside a tappable soap bubble or swirl around a gravity vortex.",
                checked = ch.toyboxEnabled,
                testTag = "switch_chaos_toybox",
                onCheckedChange = { v ->
                    onUpdate { it.copy(companion = it.companion.copy(chaos = it.companion.chaos.copy(toyboxEnabled = v))) }
                }
            )
            PetSwitchRow(
                title = "6. Pet-specific footprint trails",
                subtitle = "Leaves glowing pawprints, embers, ice, or pixel tracks as the pet moves.",
                checked = ch.footprintTrailsEnabled,
                testTag = "switch_chaos_trails",
                onCheckedChange = { v ->
                    onUpdate { it.copy(companion = it.companion.copy(chaos = it.companion.chaos.copy(footprintTrailsEnabled = v))) }
                }
            )
        }

        Spacer(Modifier.height(12.dp))
        SectionLabel("Trigger live on floating pet")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ChaosPowerKind.entries.forEach { power ->
                StitchedChoiceChip(
                    label = "${power.emoji} ${power.label}",
                    selected = false,
                    onClick = {
                        if (!ch.enabled) {
                            onUpdate { it.copy(companion = it.companion.copy(chaos = it.companion.chaos.copy(enabled = true))) }
                        }
                        PetEventManager.chaosController.triggerPower(power, force = true)
                    },
                    modifier = Modifier.testTag("btn_chaos_${power.name.lowercase()}")
                )
            }
        }
    }
}
