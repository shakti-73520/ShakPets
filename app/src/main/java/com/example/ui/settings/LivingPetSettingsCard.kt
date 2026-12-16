/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.companion.PetEventManager
import com.example.companion.life.BathroomKind
import com.example.companion.life.LivingFrequency
import com.example.companion.life.LivingIntensity
import com.example.pet.PetKind
import com.example.pet.PetPreview
import com.example.pet.PetSettings
import com.example.pet.drawActiveMessVisual
import com.example.pet.pack.PackLook
import com.example.pet.rememberPetPreviewController
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LivingPetSettingsCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val livingState by PetEventManager.livingRuntimeFlow(context).collectAsState()
    val l = settings.companion.living
    val previewCtrl = rememberPetPreviewController()

    DisposableEffect(expanded, previewCtrl.sim) {
        val captured = previewCtrl.sim
        if (expanded && captured != null) {
            PetEventManager.attachPreviewSim(captured)
        }
        onDispose {
            PetEventManager.detachPreviewSim(captured)
        }
    }

    val messCount = livingState.activeMesses.size
    val summary = when {
        !l.enabled -> "Off"
        messCount > 0 -> "On · $messCount puddle/poop to clean · ${livingState.cleanlinessPct}% clean"
        else -> "On · Bathroom ${l.bathroomFrequency.label} · ${livingState.cleanlinessPct}% clean"
    }
    val badge = when {
        !l.enabled -> null
        messCount > 0 -> "$messCount mess"
        else -> "${livingState.cleanlinessPct}%"
    }

    ExpandableQuiltedSectionCard(
        title = "Living Pet Behaviours",
        summary = summary,
        badgeText = badge,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_living_pet"
    ) {
        // Interactive mini stage inside Settings so every test action + tap-to-clean is immediately visible
        RecessedSubCard(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Pet Hygiene & Satiety",
                        fontFamily = NunitoFontFamily,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                    Text(
                        text = "Cleanliness: ${livingState.cleanlinessPct}% · Satiety: ${livingState.hungerPct}% · Active puddles/poops: $messCount",
                        fontFamily = JakartaFontFamily,
                        fontSize = 11.5.sp,
                        color = AppColors.textSecondary
                    )
                    if (messCount > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Tap any puddle/poop below to clean it!",
                            fontFamily = JakartaFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.lavenderInk
                        )
                    }
                }
                if (messCount > 0) {
                    TactilePillButton(
                        onClick = { PetEventManager.livingController?.cleanAllMesses() },
                        tone = PillTone.Lavender,
                        modifier = Modifier.testTag("btn_living_clean_now")
                    ) {
                        Text("Clean ($messCount)", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.lavenderInk)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppColors.card.copy(alpha = 0.65f))
                    .border(1.dp, AppColors.border.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PetPreview(
                        kind = settings.kind,
                        look = settings.look(),
                        zoom = 1.12f,
                        controller = previewCtrl,
                        interactive = true,
                        showBubble = true,
                        haptics = settings.haptics,
                        packId = if (settings.kind == PetKind.PACK) settings.packId else null,
                        packLook = if (settings.kind == PetKind.PACK) settings.packLook() else PackLook(),
                        workAnim = settings.workAnim
                    )
                    if (livingState.activeMesses.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            livingState.activeMesses.forEach { item ->
                                var animT by remember(item.id) { mutableFloatStateOf(0f) }
                                LaunchedEffect(item.id) {
                                    while (true) {
                                        delay(45L)
                                        animT += 0.045f
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .testTag("preview_mess_${item.id}")
                                        .clickable { PetEventManager.livingController?.cleanMess(item.id) }
                                ) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        drawActiveMessVisual(
                                            kind = item.kind,
                                            petKind = item.petKind,
                                            hasFlies = item.hasFlies,
                                            animT = animT
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TactilePillButton(
                    onClick = { PetEventManager.livingController?.triggerBathroom(BathroomKind.PEE, forceTest = true) },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_test_pee")
                ) {
                    Text("Test Pee", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
                TactilePillButton(
                    onClick = { PetEventManager.livingController?.triggerBathroom(BathroomKind.POOP, forceTest = true) },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_test_poop")
                ) {
                    Text("Test Poop", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
                TactilePillButton(
                    onClick = { PetEventManager.livingController?.triggerDailyHabit(forceTest = true) },
                    tone = PillTone.Lavender,
                    modifier = Modifier.testTag("btn_test_habit")
                ) {
                    Text("Test Habit", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.lavenderInk)
                }
                TactilePillButton(
                    onClick = { PetEventManager.livingController?.tryFeedTreat() },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_test_treat")
                ) {
                    Text("Feed Treat", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        PetSwitchRow(
            title = "Enable Living Pet Behaviours",
            subtitle = "Gives your pet occasional quirks, bathroom animations, zone pokes, and hygiene needs.",
            checked = l.enabled,
            testTag = "switch_living_enabled",
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(living = l.copy(enabled = v))) } }
        )

        if (l.enabled) {
            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Bathroom behaviours",
                subtitle = "Occasional playful cartoon pee puddles & poop piles that you can tap to clean.",
                checked = l.bathroomEnabled,
                testTag = "switch_living_bathroom",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(living = l.copy(bathroomEnabled = v))) } }
            )

            if (l.bathroomEnabled) {
                Spacer(Modifier.height(8.dp))
                PetSwitchRow(
                    title = "Urination animation",
                    subtitle = "Squat stream + colorful puddle matched to each pet.",
                    checked = l.urinationEnabled,
                    testTag = "switch_living_urination",
                    onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(living = l.copy(urinationEnabled = v))) } }
                )
                Spacer(Modifier.height(8.dp))
                PetSwitchRow(
                    title = "Defecation animation",
                    subtitle = "Spot search + straining pose + cartoon pile with orbiting fly.",
                    checked = l.defecationEnabled,
                    testTag = "switch_living_defecation",
                    onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(living = l.copy(defecationEnabled = v))) } }
                )

                Spacer(Modifier.height(10.dp))
                SectionLabel("Bathroom frequency")
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LivingFrequency.entries.forEach { freq ->
                        StitchedChoiceChip(
                            label = freq.label,
                            selected = l.bathroomFrequency == freq,
                            onClick = { onUpdate { it.copy(companion = it.companion.copy(living = l.copy(bathroomFrequency = freq))) } },
                            modifier = Modifier.testTag("chip_living_freq_${freq.id}")
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                SectionLabel("Auto-fade duration")
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(45 to "45s", 90 to "90s", 180 to "3m", 0 to "Tap only").forEach { (sec, lbl) ->
                        StitchedChoiceChip(
                            label = lbl,
                            selected = l.autoCleanSec == sec,
                            onClick = { onUpdate { it.copy(companion = it.companion.copy(living = l.copy(autoCleanSec = sec))) } },
                            modifier = Modifier.testTag("chip_living_fade_$sec")
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            PetSwitchRow(
                title = "Zone-aware poke & pat reactions",
                subtitle = "Head pats, belly tickles, ear/tail boops, and polite reactions while eating/dancing.",
                checked = l.pokeZonesEnabled,
                testTag = "switch_living_poke_zones",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(living = l.copy(pokeZonesEnabled = v))) } }
            )

            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Daily life quirks & greetings",
                subtitle = "Wake-up stretches, grooming, hiccups, sneezes, shivers, and welcome-back cheers.",
                checked = l.dailyLifeEnabled,
                testTag = "switch_living_daily",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(living = l.copy(dailyLifeEnabled = v))) } }
            )

            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Hunger & picky feeding moods",
                subtitle = "Tracks satiety & shows playful full-tummy rejections after many rapid treats.",
                checked = l.feedingNeedsEnabled,
                testTag = "switch_living_feeding",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(living = l.copy(feedingNeedsEnabled = v))) } }
            )

            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Cleanliness awareness",
                subtitle = "Tracks clean % and reminds you gently when messes stay on screen.",
                checked = l.cleanlinessEnabled,
                testTag = "switch_living_cleanliness",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(living = l.copy(cleanlinessEnabled = v))) } }
            )

            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Living pet particle effects",
                subtitle = "Droplets, soap suds, sweat drops, smoke puffs, and digital pixel bursts.",
                checked = l.effectsEnabled,
                testTag = "switch_living_effects",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(living = l.copy(effectsEnabled = v))) } }
            )

            Spacer(Modifier.height(10.dp))
            SectionLabel("Personality intensity")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LivingIntensity.entries.forEach { lvl ->
                    StitchedChoiceChip(
                        label = lvl.label,
                        selected = l.personalityStrength == lvl,
                        onClick = { onUpdate { it.copy(companion = it.companion.copy(living = l.copy(personalityStrength = lvl))) } }
                    )
                }
            }
        }
    }
}
