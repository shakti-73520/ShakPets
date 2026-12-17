/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.companion.ReminderEventHandler
import com.example.companion.context.AppContextSettings
import com.example.pet.PetSettings

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppContextSettingsCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenPermissions: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val ac = settings.companion.appContext
    val hasUsage = ReminderEventHandler.hasUsageStatsPermission(context)

    val status = when {
        !ac.enabled -> "Off"
        !hasUsage -> "Late-night only"
        else -> "Active"
    }

    ExpandableQuiltedSectionCard(
        title = "📱 App-Context Personalities",
        summary = "Reacts subtly when reading, gaming/watching video, or scrolling late",
        badgeText = status,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "card_app_context"
    ) {
        PetSwitchRow(
            title = "Enable app-context reactions",
            subtitle = "Uses optional Usage Access to adapt behaviour to foreground apps.",
            checked = ac.enabled,
            testTag = "switch_app_context_enabled",
            onCheckedChange = { v ->
                onUpdate { it.copy(companion = it.companion.copy(appContext = it.companion.appContext.copy(enabled = v))) }
            }
        )

        if (!hasUsage) {
            Spacer(Modifier.height(8.dp))
            TactilePillButton(
                onClick = onOpenPermissions,
                tone = PillTone.Peach,
                minHeight = 44.dp,
                modifier = Modifier.fillMaxWidth().testTag("btn_app_context_usage_perm")
            ) {
                Text("Grant Usage Access in Permissions Manager")
            }
        }

        Spacer(Modifier.height(10.dp))

        PetSwitchRow(
            title = "Reading & Browsing",
            subtitle = "Peeks curiously from the side edge without blocking text.",
            checked = ac.readingReactionEnabled,
            testTag = "switch_app_ctx_reading",
            onCheckedChange = { v ->
                onUpdate { it.copy(companion = it.companion.copy(appContext = it.companion.appContext.copy(readingReactionEnabled = v))) }
            }
        )
        Spacer(Modifier.height(6.dp))
        PetSwitchRow(
            title = "Gaming & Video",
            subtitle = "Tucks neatly into a corner and cheers silently without blocking touches.",
            checked = ac.gamingVideoReactionEnabled,
            testTag = "switch_app_ctx_gaming",
            onCheckedChange = { v ->
                onUpdate { it.copy(companion = it.companion.copy(appContext = it.companion.appContext.copy(gamingVideoReactionEnabled = v))) }
            }
        )
        Spacer(Modifier.height(6.dp))
        PetSwitchRow(
            title = "Late-night scrolling",
            subtitle = "Gentle yawn & sleepy reminder after ${ac.lateNightStartHour}:00.",
            checked = ac.lateNightReactionEnabled,
            testTag = "switch_app_ctx_night",
            onCheckedChange = { v ->
                onUpdate { it.copy(companion = it.companion.copy(appContext = it.companion.appContext.copy(lateNightReactionEnabled = v))) }
            }
        )

        Spacer(Modifier.height(10.dp))
        SectionLabel("Reaction cooldown")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppContextSettings.COOLDOWN_CHOICES.forEach { min ->
                StitchedChoiceChip(
                    label = "${min}m",
                    selected = ac.cooldownMin == min,
                    onClick = {
                        onUpdate { it.copy(companion = it.companion.copy(appContext = it.companion.appContext.copy(cooldownMin = min))) }
                    },
                    modifier = Modifier.testTag("app_ctx_cd_$min")
                )
            }
        }
    }
}
