/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.companion.PetEventManager
import com.example.companion.ai.AiTone
import com.example.companion.ai.GroqAiSettings
import com.example.companion.ai.GroqModel
import com.example.pet.PetSettings
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GroqAiSettingsCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val groq = settings.companion.groq
    val groqSvc = remember { PetEventManager.groqService(context) }
    val testResult by groqSvc.lastTestResult.collectAsState()
    val testingKey by groqSvc.testingKey.collectAsState()
    val lastLine by groqSvc.lastGeneratedLine.collectAsState()

    var keyVisible by rememberSaveable { mutableStateOf(false) }

    val badge = when {
        !groq.enabled -> null
        groq.hasKey -> "Ready"
        else -> "No Key"
    }
    val summary = when {
        !groq.enabled -> "Off · Using built-in offline pet speech"
        !groq.hasKey -> "On · Add Groq API key below"
        else -> "On · ${GroqModel.labelOf(groq.modelId)} · ${groq.tone.label}"
    }

    ExpandableQuiltedSectionCard(
        title = "Groq AI Companion",
        summary = summary,
        badgeText = badge,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_groq_ai"
    ) {
        PetSwitchRow(
            title = "Enable Groq AI Companion",
            subtitle = "Generates fresh non-duplicated comments, jokes, greetings, and context reactions using your own Groq API key. Falls back offline anytime.",
            checked = groq.enabled,
            testTag = "switch_groq_enabled",
            onCheckedChange = { v -> onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(enabled = v))) } }
        )

        Spacer(Modifier.height(10.dp))

        // API Key setup & Open Web + Test Key controls (always reachable so user can test before enabling!)
        RecessedSubCard(Modifier.fillMaxWidth()) {
            SectionLabel("Groq API Key (Stored on-device only)")
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = groq.apiKey,
                onValueChange = { raw ->
                    val cleaned = raw.filterNot { it.isWhitespace() }
                    onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(apiKey = cleaned))) }
                },
                label = { Text("gsk_...") },
                singleLine = true,
                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { keyVisible = !keyVisible }) {
                        Icon(
                            imageVector = if (keyVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (keyVisible) "Hide API key" else "Show API key"
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_groq_api_key")
            )

            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TactilePillButton(
                    onClick = { groqSvc.runTestApiKey(groq.apiKey, groq.modelId) },
                    tone = PillTone.Lavender,
                    modifier = Modifier.testTag("btn_test_groq_key"),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    if (testingKey) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = AppColors.lavenderInk
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Testing…",
                            fontFamily = NunitoFontFamily,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.lavenderInk
                        )
                    } else {
                        Text(
                            text = "Test API Key",
                            fontFamily = NunitoFontFamily,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.lavenderInk
                        )
                    }
                }

                TactilePillButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(GroqAiSettings.CONSOLE_KEYS_URL))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_open_groq_web"),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.OpenInBrowser,
                        contentDescription = null,
                        tint = AppColors.onBackground,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Get Groq Key",
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                }

                TactilePillButton(
                    onClick = { groqSvc.triggerManualQuip() },
                    tone = PillTone.Peach,
                    modifier = Modifier.testTag("btn_trigger_ai_quip"),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = AppColors.onBackground,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Try AI Quip",
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                }
            }

            if (testResult != null) {
                val res = testResult!!
                Spacer(Modifier.height(8.dp))
                Column(Modifier.testTag("groq_test_result_box")) {
                    Text(
                        text = res.statusText,
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (res.success) AppColors.lavenderInk else AppColors.warning
                    )
                    res.replyPreview?.let { preview ->
                        Text(
                            text = "Reply: \"$preview\"",
                            fontFamily = JakartaFontFamily,
                            fontSize = 11.5.sp,
                            color = AppColors.textSecondary
                        )
                    }
                }
            }

            if (!lastLine.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Latest pet line: \"$lastLine\"",
                    fontFamily = JakartaFontFamily,
                    fontSize = 11.5.sp,
                    color = AppColors.textSecondary
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        SectionLabel("Model & Voice Tone")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GroqModel.entries.forEach { m ->
                StitchedChoiceChip(
                    label = m.label,
                    selected = groq.modelId == m.id,
                    onClick = { onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(modelId = m.id))) } },
                    modifier = Modifier.testTag("groq_model_${m.name}")
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AiTone.entries.forEach { t ->
                StitchedChoiceChip(
                    label = t.label,
                    selected = groq.tone == t,
                    onClick = { onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(tone = t))) } },
                    modifier = Modifier.testTag("groq_tone_${t.id}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        SectionLabel("AI Speech Frequency Cooldown")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GroqAiSettings.COOLDOWN_CHOICES.forEach { sec ->
                val lbl = if (sec < 60) "${sec}s" else "${sec / 60}m"
                StitchedChoiceChip(
                    label = lbl,
                    selected = groq.minCooldownSec == sec,
                    onClick = { onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(minCooldownSec = sec))) } },
                    modifier = Modifier.testTag("groq_cd_$sec")
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        SectionLabel("Where Groq AI Can Speak (Anti-Duplication Active)")
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PetSwitchRow(
                title = "Contextual Jokes & Humor",
                subtitle = "Tells non-repeating jokes and puns that stay visible based on word count.",
                checked = groq.contextualIdleEnabled,
                testTag = "switch_groq_idle",
                onCheckedChange = { v -> onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(contextualIdleEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Smart Battery & Thermal Quips",
                subtitle = "Contextual voice lines for charging, full alerts, heat warnings & cooling recovery.",
                checked = groq.batteryReactionsEnabled,
                testTag = "switch_groq_battery",
                onCheckedChange = { v -> onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(batteryReactionsEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Full-Screen Atmosphere Reactions",
                subtitle = "Unique reactions to active rainfall, snow, aurora, blossoms, storms, and meteors.",
                checked = groq.atmosphereReactionsEnabled,
                testTag = "switch_groq_atmosphere",
                onCheckedChange = { v -> onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(atmosphereReactionsEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Focus, Timers & Wellness Cheers",
                subtitle = "Fresh encouragement when starting or completing focus, eye rests, and hydration.",
                checked = groq.focusWellnessEnabled,
                testTag = "switch_groq_focus",
                onCheckedChange = { v -> onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(focusWellnessEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Living Pet Care & Return Greetings",
                subtitle = "Unique thank-yous when fed/cleaned or greeting you when unlocking your screen.",
                checked = groq.livingReactionsEnabled,
                testTag = "switch_groq_living",
                onCheckedChange = { v -> onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(livingReactionsEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Direct 2-Pet Buddy Actions",
                subtitle = "Lets Groq AI choose what both pets do next (football, chat, dance, race, etc.).",
                checked = groq.buddyDirectorEnabled,
                testTag = "switch_groq_buddy_director",
                onCheckedChange = { v -> onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(buddyDirectorEnabled = v))) } }
            )
            PetSwitchRow(
                title = "Pause AI Calls in Battery Saver",
                subtitle = "Automatically uses zero-network built-in pet speech when Power mode is Saver.",
                checked = groq.avoidBatterySaver,
                testTag = "switch_groq_saver",
                onCheckedChange = { v -> onUpdate { cur -> cur.copy(companion = cur.companion.copy(groq = cur.companion.groq.copy(avoidBatterySaver = v))) } }
            )
        }
    }
}
