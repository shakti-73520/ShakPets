/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.companion.PetEventManager
import com.example.companion.atmosphere.ActiveAtmosphereState
import com.example.companion.atmosphere.AtmosphereConfig
import com.example.companion.atmosphere.AtmosphereEffectType
import com.example.companion.atmosphere.AtmospherePerformanceMode
import com.example.companion.atmosphere.AtmosphereRenderer
import com.example.companion.atmosphere.AtmosphereTriggerEvent
import com.example.companion.atmosphere.RainIntensityPreset
import com.example.companion.atmosphere.RainTintPreset
import com.example.pet.PetSettings
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AtmosphereSettingsCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit,
    animatePreview: Boolean = true
) {
    val context = LocalContext.current
    val cfg = settings.companion.atmosphere
    val ctrl = remember { PetEventManager.atmosphereController(context) }
    val activeState by ctrl.state.collectAsState()

    val selected = cfg.selectedCustomEffect
    val selectedCustom = cfg.customFor(selected)
    var mappingEditorExpanded by remember { mutableStateOf(false) }

    fun updateAtm(transform: (AtmosphereConfig) -> AtmosphereConfig) {
        onUpdate { cur ->
            val next = transform(cur.companion.atmosphere)
            cur.copy(companion = cur.companion.copy(atmosphere = next))
        }
    }

    val badge = when {
        !cfg.globalEnabled -> "Off"
        activeState.active -> "${activeState.primaryEffect?.emoji.orEmpty()} Live"
        else -> "Ready"
    }
    val summary = when {
        !cfg.globalEnabled -> "Off · All full-screen overlay effects paused"
        activeState.active -> "Active: ${activeState.reasonLabel} (${activeState.remainingSec}s)"
        else -> "Event-triggered · ${cfg.performanceMode.label} · 16 effects"
    }

    ExpandableQuiltedSectionCard(
        title = "Full-Screen Atmosphere Engine",
        summary = summary,
        badgeText = badge,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_atmosphere"
    ) {
        PetSwitchRow(
            title = "Enable Full-Screen Atmosphere",
            subtitle = "Renders rain, snow, petals, aurora & sparks above all apps beneath your pet—strictly event-triggered with zero idle drain.",
            checked = cfg.globalEnabled,
            testTag = "switch_atmosphere_global",
            onCheckedChange = { v ->
                if (!v) ctrl.stopImmediately()
                updateAtm { it.copy(globalEnabled = v) }
            }
        )

        Spacer(Modifier.height(10.dp))

        // Live preview box + control buttons
        RecessedSubCard(Modifier.fillMaxWidth()) {
            SectionLabel("Live Studio Preview · ${selected.emoji} ${selected.label}")
            Text(
                text = selected.description,
                fontFamily = JakartaFontFamily,
                fontSize = 11.5.sp,
                color = AppColors.textSecondary
            )
            Spacer(Modifier.height(8.dp))

            InlineAtmospherePreviewBox(
                config = cfg,
                selectedEffect = selected,
                animatePreview = animatePreview,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .testTag("atmosphere_inline_preview_box")
            )

            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TactilePillButton(
                    onClick = { ctrl.startPreview(selected, durationSec = 12) },
                    enabled = cfg.globalEnabled,
                    tone = PillTone.Lavender,
                    modifier = Modifier.testTag("btn_atmosphere_preview_screen"),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        tint = AppColors.lavenderInk,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Preview on Screen",
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.lavenderInk
                    )
                }

                TactilePillButton(
                    onClick = { ctrl.stopImmediately() },
                    tone = PillTone.Danger,
                    modifier = Modifier.testTag("btn_atmosphere_stop_now"),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Stop,
                        contentDescription = null,
                        tint = AppColors.danger,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Instant Stop",
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.danger
                    )
                }

                TactilePillButton(
                    onClick = {
                        ctrl.stopImmediately()
                        updateAtm { AtmosphereConfig() }
                    },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_atmosphere_restore_defaults"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        tint = AppColors.onBackground,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Reset Defaults",
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        SectionLabel("16 Full-Screen Visual Effects")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AtmosphereEffectType.entries.forEach { fx ->
                StitchedChoiceChip(
                    label = "${fx.emoji} ${fx.label}",
                    selected = selected == fx,
                    onClick = { updateAtm { it.copy(selectedCustomEffect = fx) } },
                    modifier = Modifier.testTag("fx_chip_${fx.id}")
                )
            }
        }

        // Dedicated Rainfall / Thunderstorm studio when Rainfall or Thunderstorm is selected
        if (selected == AtmosphereEffectType.RAINFALL || selected == AtmosphereEffectType.THUNDERSTORM) {
            Spacer(Modifier.height(10.dp))
            RecessedSubCard(Modifier.fillMaxWidth().testTag("rain_customization_panel")) {
                val r = cfg.rain
                SectionLabel("Rainfall & Storm Studio")
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RainIntensityPreset.entries.forEach { preset ->
                        StitchedChoiceChip(
                            label = preset.label,
                            selected = r.intensity == preset,
                            onClick = { updateAtm { cur -> cur.copy(rain = cur.rain.copy(intensity = preset)) } },
                            modifier = Modifier.testTag("rain_intensity_${preset.id}")
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RainTintPreset.entries.forEach { tint ->
                        StitchedChoiceChip(
                            label = tint.label,
                            selected = r.tint == tint,
                            onClick = { updateAtm { cur -> cur.copy(rain = cur.rain.copy(tint = tint)) } },
                            modifier = Modifier.testTag("rain_tint_${tint.id}")
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                PetSliderRow(
                    label = "Rain Density",
                    valueText = "${(r.density * 100).roundToInt()}%",
                    value = r.density,
                    range = 0.35f..1.8f,
                    testTag = "slider_rain_density",
                    onValueChange = { v -> updateAtm { cur -> cur.copy(rain = cur.rain.copy(density = (v * 20f).roundToInt() / 20f)) } }
                )
                Spacer(Modifier.height(6.dp))
                PetSliderRow(
                    label = "Droplet Size & Streak Length",
                    valueText = "${(r.dropletSize * 100).roundToInt()}%",
                    value = r.dropletSize,
                    range = 0.6f..1.8f,
                    onValueChange = { v -> updateAtm { cur -> cur.copy(rain = cur.rain.copy(dropletSize = (v * 20f).roundToInt() / 20f)) } }
                )
                Spacer(Modifier.height(6.dp))
                PetSliderRow(
                    label = "Fall Speed",
                    valueText = "${"%.2f".format(r.speedScale)}×",
                    value = r.speedScale,
                    range = 0.5f..1.8f,
                    onValueChange = { v -> updateAtm { cur -> cur.copy(rain = cur.rain.copy(speedScale = (v * 20f).roundToInt() / 20f)) } }
                )
                Spacer(Modifier.height(6.dp))
                PetSliderRow(
                    label = "Wind Drift & Slant (${r.diagonalAngleDeg.roundToInt()}°)",
                    valueText = when {
                        r.windDirection < -0.15f -> "Left"
                        r.windDirection > 0.15f -> "Right"
                        else -> "Straight"
                    },
                    value = r.windDirection,
                    range = -1.0f..1.0f,
                    onValueChange = { v -> updateAtm { cur -> cur.copy(rain = cur.rain.copy(windDirection = (v * 20f).roundToInt() / 20f)) } }
                )
                Spacer(Modifier.height(6.dp))
                PetSliderRow(
                    label = "Bottom Splash Ripples",
                    valueText = "${(r.splashIntensity * 100).roundToInt()}%",
                    value = r.splashIntensity,
                    range = 0f..1.6f,
                    onValueChange = { v -> updateAtm { cur -> cur.copy(rain = cur.rain.copy(splashIntensity = (v * 20f).roundToInt() / 20f)) } }
                )
                Spacer(Modifier.height(6.dp))
                PetSliderRow(
                    label = "Screen Mist Haze",
                    valueText = "${(r.mistAmount * 100).roundToInt()}%",
                    value = r.mistAmount,
                    range = 0f..1.0f,
                    onValueChange = { v -> updateAtm { cur -> cur.copy(rain = cur.rain.copy(mistAmount = (v * 20f).roundToInt() / 20f)) } }
                )
                Spacer(Modifier.height(6.dp))
                PetSliderRow(
                    label = "Lightning Frequency (Safe)",
                    valueText = "${(r.lightningFreq * 100).roundToInt()}%",
                    value = r.lightningFreq,
                    range = 0f..1.0f,
                    onValueChange = { v -> updateAtm { cur -> cur.copy(rain = cur.rain.copy(lightningFreq = (v * 20f).roundToInt() / 20f)) } }
                )
                Spacer(Modifier.height(6.dp))
                PetSliderRow(
                    label = "Rain Opacity",
                    valueText = "${(r.transparency * 100).roundToInt()}%",
                    value = r.transparency,
                    range = 0.25f..1.0f,
                    onValueChange = { v -> updateAtm { cur -> cur.copy(rain = cur.rain.copy(transparency = (v * 20f).roundToInt() / 20f)) } }
                )
                Spacer(Modifier.height(6.dp))
                PetSliderRow(
                    label = "Rain Duration",
                    valueText = "${r.durationSec}s",
                    value = r.durationSec.toFloat(),
                    range = 6f..60f,
                    onValueChange = { v -> updateAtm { cur -> cur.copy(rain = cur.rain.copy(durationSec = v.roundToInt().coerceIn(6, 60))) } }
                )
            }
        }

        // General per-effect customization
        Spacer(Modifier.height(10.dp))
        RecessedSubCard(Modifier.fillMaxWidth()) {
            SectionLabel("Selected Effect Controls · ${selected.label}")
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Allow ${selected.label}",
                subtitle = "Disable individual effects you never want triggered.",
                checked = selectedCustom.enabled,
                testTag = "switch_selected_effect_enabled",
                onCheckedChange = { v ->
                    updateAtm { cur ->
                        val map = cur.perEffect.toMutableMap()
                        map[selected] = cur.customFor(selected).copy(enabled = v)
                        cur.copy(perEffect = map)
                    }
                }
            )
            Spacer(Modifier.height(8.dp))
            PetSliderRow(
                label = "Opacity",
                valueText = "${(selectedCustom.opacity * 100).roundToInt()}%",
                value = selectedCustom.opacity,
                range = 0.2f..1.0f,
                onValueChange = { v ->
                    updateAtm { cur ->
                        val map = cur.perEffect.toMutableMap()
                        map[selected] = cur.customFor(selected).copy(opacity = (v * 20f).roundToInt() / 20f)
                        cur.copy(perEffect = map)
                    }
                }
            )
            Spacer(Modifier.height(6.dp))
            PetSliderRow(
                label = "Motion Speed",
                valueText = "${"%.2f".format(selectedCustom.speedScale)}×",
                value = selectedCustom.speedScale,
                range = 0.4f..2.0f,
                onValueChange = { v ->
                    updateAtm { cur ->
                        val map = cur.perEffect.toMutableMap()
                        map[selected] = cur.customFor(selected).copy(speedScale = (v * 20f).roundToInt() / 20f)
                        cur.copy(perEffect = map)
                    }
                }
            )
            Spacer(Modifier.height(6.dp))
            PetSliderRow(
                label = "Particle Size",
                valueText = "${(selectedCustom.particleScale * 100).roundToInt()}%",
                value = selectedCustom.particleScale,
                range = 0.5f..1.8f,
                onValueChange = { v ->
                    updateAtm { cur ->
                        val map = cur.perEffect.toMutableMap()
                        map[selected] = cur.customFor(selected).copy(particleScale = (v * 20f).roundToInt() / 20f)
                        cur.copy(perEffect = map)
                    }
                }
            )
            Spacer(Modifier.height(6.dp))
            PetSliderRow(
                label = "Particle Density",
                valueText = "${(selectedCustom.densityScale * 100).roundToInt()}%",
                value = selectedCustom.densityScale,
                range = 0.25f..2.5f,
                testTag = "slider_effect_density",
                onValueChange = { v ->
                    updateAtm { cur ->
                        val map = cur.perEffect.toMutableMap()
                        map[selected] = cur.customFor(selected).copy(densityScale = ((v * 20f).roundToInt() / 20f).coerceIn(0.25f, 2.5f))
                        cur.copy(perEffect = map)
                    }
                }
            )
            Spacer(Modifier.height(6.dp))
            PetSliderRow(
                label = "Active Duration",
                valueText = "${selectedCustom.durationSec}s",
                value = selectedCustom.durationSec.toFloat(),
                range = 5f..60f,
                onValueChange = { v ->
                    updateAtm { cur ->
                        val map = cur.perEffect.toMutableMap()
                        map[selected] = cur.customFor(selected).copy(durationSec = v.roundToInt().coerceIn(5, 60))
                        cur.copy(perEffect = map)
                    }
                }
            )
            Spacer(Modifier.height(6.dp))
            PetSliderRow(
                label = "Cooldown Between Triggers",
                valueText = "${selectedCustom.cooldownSec}s",
                value = selectedCustom.cooldownSec.toFloat(),
                range = 0f..180f,
                onValueChange = { v ->
                    updateAtm { cur ->
                        val map = cur.perEffect.toMutableMap()
                        map[selected] = cur.customFor(selected).copy(cooldownSec = (v.roundToInt() / 5) * 5)
                        cur.copy(perEffect = map)
                    }
                }
            )
        }

        // Performance & Comfort Safety
        Spacer(Modifier.height(10.dp))
        SectionLabel("Performance & Visual Safety")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AtmospherePerformanceMode.entries.forEach { pm ->
                StitchedChoiceChip(
                    label = pm.label,
                    selected = cfg.performanceMode == pm,
                    onClick = { updateAtm { it.copy(performanceMode = pm) } },
                    modifier = Modifier.testTag("atm_perf_${pm.id}")
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PetSwitchRow(
                title = "Reduced Flashing Safety",
                subtitle = "Caps lightning frequency & softens Pixel Glitch contrast for comfortable viewing.",
                checked = cfg.reducedFlashing,
                testTag = "switch_atmosphere_reduced_flashing",
                onCheckedChange = { v -> updateAtm { it.copy(reducedFlashing = v) } }
            )
            PetSwitchRow(
                title = "Compatible Effect Blending",
                subtitle = "Gently pairs wind streaks with rain/leaves, or shooting stars inside cosmic space.",
                checked = cfg.blendingEnabled,
                testTag = "switch_atmosphere_blending",
                onCheckedChange = { v -> updateAtm { it.copy(blendingEnabled = v) } }
            )
        }

        // Battery Heat Hysteresis Thresholds
        Spacer(Modifier.height(10.dp))
        RecessedSubCard(Modifier.fillMaxWidth()) {
            SectionLabel("Battery Heat Triggers (Visual Warning Only)")
            Text(
                text = "Thermal visuals alert you visually when battery temp rises and celebrate cooling down. Visual effects do not physically cool the hardware.",
                fontFamily = JakartaFontFamily,
                fontSize = 11.5.sp,
                lineHeight = 15.5.sp,
                color = AppColors.textSecondary
            )
            Spacer(Modifier.height(8.dp))
            SectionLabel("Warm Threshold (${cfg.warmTempC}°C)")
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AtmosphereConfig.THERMAL_WARM_OPTIONS.forEach { deg ->
                    StitchedChoiceChip(
                        label = "${deg}°C",
                        selected = cfg.warmTempC == deg,
                        onClick = { updateAtm { it.copy(warmTempC = deg) } }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            SectionLabel("Hot Threshold (${cfg.hotTempC}°C)")
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AtmosphereConfig.THERMAL_HOT_OPTIONS.forEach { deg ->
                    StitchedChoiceChip(
                        label = "${deg}°C",
                        selected = cfg.hotTempC == deg,
                        onClick = { updateAtm { it.copy(hotTempC = deg) } }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            SectionLabel("Critical Threshold (${cfg.criticalTempC}°C)")
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AtmosphereConfig.THERMAL_CRIT_OPTIONS.forEach { deg ->
                    StitchedChoiceChip(
                        label = "${deg}°C",
                        selected = cfg.criticalTempC == deg,
                        onClick = { updateAtm { it.copy(criticalTempC = deg) } }
                    )
                }
            }
        }

        // Optional Disabled-by-default Ambient Rotation
        Spacer(Modifier.height(10.dp))
        PetSwitchRow(
            title = "Optional Ambient Atmosphere Rotation",
            subtitle = "Off by default. When enabled, periodically plays a fresh calm effect without repeating back-to-back.",
            checked = cfg.ambientRotationEnabled,
            testTag = "switch_atmosphere_ambient_rotation",
            onCheckedChange = { v ->
                updateAtm { cur ->
                    val trig = cur.triggerEnabled.toMutableMap()
                    trig[AtmosphereTriggerEvent.AMBIENT_ROTATION] = v
                    cur.copy(ambientRotationEnabled = v, triggerEnabled = trig)
                }
            }
        )
        if (cfg.ambientRotationEnabled) {
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AtmosphereConfig.AMBIENT_INTERVALS_MIN.forEach { mins ->
                    StitchedChoiceChip(
                        label = "Every ${mins}m",
                        selected = cfg.ambientRotationIntervalMin == mins,
                        onClick = { updateAtm { it.copy(ambientRotationIntervalMin = mins) } }
                    )
                }
            }
        }

        // Trigger Event toggles & Event-to-Effect mapping editor
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionLabel("Event Triggers & Effect Mappings")
            TactilePillButton(
                onClick = { mappingEditorExpanded = !mappingEditorExpanded },
                tone = PillTone.Cream,
                modifier = Modifier.testTag("btn_toggle_mapping_editor"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = AppColors.lavenderInk,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (mappingEditorExpanded) "Hide Events" else "Customize Events",
                    fontFamily = NunitoFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.lavenderInk
                )
            }
        }

        if (mappingEditorExpanded) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AtmosphereTriggerEvent.entries.forEach { ev ->
                    val isTrigOn = cfg.isTriggerEnabled(ev)
                    val mapped = cfg.effectForEvent(ev, settings.kind)
                    RecessedSubCard(
                        Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = ev.label,
                                    fontFamily = NunitoFontFamily,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppColors.onBackground
                                )
                                Text(
                                    text = "Priority #${ev.priorityRank} · Mapped: ${mapped.emoji} ${mapped.label}",
                                    fontFamily = JakartaFontFamily,
                                    fontSize = 11.sp,
                                    color = AppColors.textSecondary
                                )
                            }
                            TactileSwitch(
                                checked = isTrigOn,
                                modifier = Modifier.testTag("switch_trigger_${ev.id}"),
                                onCheckedChange = { v ->
                                    updateAtm { cur ->
                                        val map = cur.triggerEnabled.toMutableMap()
                                        map[ev] = v
                                        cur.copy(triggerEnabled = map)
                                    }
                                }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TactilePillButton(
                                onClick = {
                                    // Cycle cleanly through all 16 effects
                                    val all = AtmosphereEffectType.entries
                                    val nextFx = all[(all.indexOf(mapped) + 1) % all.size]
                                    updateAtm { cur ->
                                        val map = cur.eventMappings.toMutableMap()
                                        map[ev] = nextFx
                                        cur.copy(eventMappings = map)
                                    }
                                },
                                tone = PillTone.Lavender,
                                modifier = Modifier.testTag("btn_map_${ev.id}"),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "${mapped.emoji} Change Effect (${mapped.label})",
                                    fontFamily = NunitoFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppColors.lavenderInk
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineAtmospherePreviewBox(
    config: AtmosphereConfig,
    selectedEffect: AtmosphereEffectType,
    animatePreview: Boolean = true,
    modifier: Modifier = Modifier
) {
    val previewRenderer = remember { AtmosphereRenderer() }
    val latestConfig by rememberUpdatedState(config)
    val latestEffect by rememberUpdatedState(selectedEffect)
    var sizePx by remember { mutableStateOf(IntSize.Zero) }
    var frameTick by remember { mutableLongStateOf(0L) }

    LaunchedEffect(selectedEffect, config.performanceMode, sizePx, animatePreview) {
        val w = sizePx.width.toFloat()
        val h = sizePx.height.toFloat()
        if (w <= 1f || h <= 1f) return@LaunchedEffect
        repeat(if (animatePreview) 1 else 15) {
            previewRenderer.step(
                dtSec = 0.033f,
                width = w,
                height = h,
                config = latestConfig,
                primary = latestEffect,
                secondary = null,
                intensityMultiplier = 1f,
                thermalThrottleFactor = 1f
            )
        }
        frameTick++
        if (!animatePreview) return@LaunchedEffect
        var lastNs = 0L
        while (isActive) {
            withFrameNanos { nowNs ->
                if (lastNs == 0L) {
                    lastNs = nowNs
                    return@withFrameNanos
                }
                val dtMs = (nowNs - lastNs) / 1_000_000L
                if (dtMs < 32L) return@withFrameNanos
                val dtSec = (dtMs / 1000f).coerceIn(0.01f, 0.08f)
                lastNs = nowNs
                previewRenderer.step(
                    dtSec = dtSec,
                    width = w,
                    height = h,
                    config = latestConfig,
                    primary = latestEffect,
                    secondary = null,
                    intensityMultiplier = 1f,
                    thermalThrottleFactor = 1f
                )
                frameTick++
            }
        }
    }

    val shape = RoundedCornerShape(14.dp)
    val bgBrush = when (selectedEffect) {
        AtmosphereEffectType.SAKURA,
        AtmosphereEffectType.RAINBOW_MIST,
        AtmosphereEffectType.FLOATING_FEATHERS -> Brush.verticalGradient(listOf(Color(0xFF28203E), Color(0xFF3F315A)))
        AtmosphereEffectType.UNDERWATER -> Brush.verticalGradient(listOf(Color(0xFF0A3248), Color(0xFF0F4C6C)))
        AtmosphereEffectType.FALLING_EMBERS,
        AtmosphereEffectType.AUTUMN -> Brush.verticalGradient(listOf(Color(0xFF2B1915), Color(0xFF47251A)))
        else -> Brush.verticalGradient(listOf(Color(0xFF15192B), Color(0xFF242B47)))
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(bgBrush)
            .border(1.1.dp, AppColors.lavenderBorder, shape)
            .onSizeChanged { sizePx = it }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            frameTick
            previewRenderer.draw(
                scope = this,
                config = config,
                state = ActiveAtmosphereState(
                    active = true,
                    primaryEffect = selectedEffect,
                    alpha = 1f,
                    intensityMultiplier = 1f
                )
            )
        }
        Text(
            text = "${selectedEffect.emoji} ${selectedEffect.label}",
            fontFamily = NunitoFontFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White.copy(alpha = 0.88f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}
