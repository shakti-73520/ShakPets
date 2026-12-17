/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.companion.BatteryStatusSnapshot
import com.example.companion.ChargeSpeedEstimate
import com.example.companion.CompanionSettings
import com.example.companion.FocusEventHandler
import com.example.companion.FocusRuntimeState
import com.example.companion.HabitProgress
import com.example.companion.MediaAndNotifHandler
import com.example.companion.PetEventManager
import com.example.companion.PlugType
import com.example.companion.ReminderEventHandler
import com.example.data.PetPreferences
import com.example.pet.PetSettings
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartBatteryCompanionCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val battery by PetEventManager.batteryStatus.collectAsState()
    val snoozeUntil by PetPreferences.snoozeUntilMs.collectAsState()
    val c = settings.companion

    LaunchedEffect(expanded) {
        if (!battery.hasValidReading || expanded) {
            PetEventManager.refreshBatterySnapshotOnce(context)
        }
    }

    val plugText = when (battery.plugType) {
        PlugType.AC -> "AC"
        PlugType.USB -> "USB"
        PlugType.WIRELESS -> "Wireless"
        PlugType.DOCK -> "Dock"
        PlugType.NONE -> "Unplugged"
    }
    val summary = if (!c.batteryEnabled) {
        "Off"
    } else if (battery.hasValidReading) {
        val targetInfo = if (c.fullChargeReminder) "Target ${c.chargeTargetPct}%" else "Alerts on"
        "${battery.levelPct}% · $plugText · $targetInfo"
    } else {
        if (c.fullChargeReminder) "On · Target ${c.chargeTargetPct}% · Low ${c.lowBatteryLevelPct}%" else "On"
    }
    val badge = if (battery.hasValidReading) "${battery.levelPct}%" else if (c.batteryEnabled) "On" else null

    ExpandableQuiltedSectionCard(
        title = "Smart Battery Companion",
        summary = summary,
        badgeText = badge,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_smart_battery"
    ) {
        // Live status strip
        if (battery.hasValidReading) {
            RecessedSubCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        val speedLabel = when (battery.speedEstimate) {
                            ChargeSpeedEstimate.FAST_ESTIMATE -> "Est. Fast"
                            ChargeSpeedEstimate.SLOW_ESTIMATE -> "Est. Slow"
                            ChargeSpeedEstimate.NORMAL -> "Est. Normal"
                            ChargeSpeedEstimate.UNKNOWN -> if (battery.isCharging) "Charging" else "Battery"
                        }
                        Text(
                            text = "${battery.levelPct}% · $plugText · $speedLabel",
                            fontFamily = NunitoFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.onBackground
                        )
                        Text(
                            text = "Temp: ${"%.1f".format(battery.tempC)}°C · Reminder target: ${c.chargeTargetPct}%",
                            fontFamily = JakartaFontFamily,
                            fontSize = 11.5.sp,
                            color = AppColors.textSecondary
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        PetSwitchRow(
            title = "Enable Smart Battery Companion",
            subtitle = "Reacts to plug-in, unplug, full target, low levels, and battery temperature.",
            checked = c.batteryEnabled,
            testTag = "switch_battery_enabled",
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(batteryEnabled = v)) } }
        )

        if (c.batteryEnabled) {
            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Full-charge protection reminder",
                subtitle = "Reminder prompt only — does not electrically disconnect or stop charging.",
                checked = c.fullChargeReminder,
                testTag = "switch_full_charge_reminder",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(fullChargeReminder = v)) } }
            )

            if (c.fullChargeReminder) {
                Spacer(Modifier.height(10.dp))
                SectionLabel("Charge target percentage")
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompanionSettings.CHARGE_TARGETS.forEach { tgt ->
                        StitchedChoiceChip(
                            label = "$tgt%",
                            selected = c.chargeTargetPct == tgt,
                            onClick = { onUpdate { it.copy(companion = it.companion.copy(chargeTargetPct = tgt)) } },
                            modifier = Modifier.testTag("charge_target_$tgt")
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                PetSwitchRow(
                    title = "Unplug reminder escalation (4 stages)",
                    subtitle = "Target -> 5m playful -> 15m impatient -> 30m+ urgent until unplugged.",
                    checked = c.chargingEscalation,
                    testTag = "switch_charging_escalation",
                    onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(chargingEscalation = v)) } }
                )

                if (c.chargingEscalation) {
                    Spacer(Modifier.height(8.dp))
                    SectionLabel("Escalation intensity")
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            CompanionSettings.INTENSITY_GENTLE to "Gentle",
                            CompanionSettings.INTENSITY_PLAYFUL to "Playful",
                            CompanionSettings.INTENSITY_EXPRESSIVE to "Expressive"
                        ).forEach { (lvl, lbl) ->
                            StitchedChoiceChip(
                                label = lbl,
                                selected = c.escalationIntensity == lvl,
                                onClick = { onUpdate { it.copy(companion = it.companion.copy(escalationIntensity = lvl)) } }
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    SectionLabel("Stage 4 repeat interval")
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompanionSettings.REPEAT_INTERVALS.forEach { mins ->
                            StitchedChoiceChip(
                                label = "${mins}m",
                                selected = c.chargingRepeatMin == mins,
                                onClick = { onUpdate { it.copy(companion = it.companion.copy(chargingRepeatMin = mins)) } }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            PetSwitchRow(
                title = "Charging milestones",
                subtitle = "Cheer once per session at key levels while charging.",
                checked = c.chargingMilestones,
                testTag = "switch_charging_milestones",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(chargingMilestones = v)) } }
            )
            if (c.chargingMilestones) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StitchedChoiceChip("25%", c.milestone25, { onUpdate { it.copy(companion = it.companion.copy(milestone25 = !c.milestone25)) } })
                    StitchedChoiceChip("50%", c.milestone50, { onUpdate { it.copy(companion = it.companion.copy(milestone50 = !c.milestone50)) } })
                    StitchedChoiceChip("75%", c.milestone75, { onUpdate { it.copy(companion = it.companion.copy(milestone75 = !c.milestone75)) } })
                    StitchedChoiceChip("Target", c.milestoneTarget, { onUpdate { it.copy(companion = it.companion.copy(milestoneTarget = !c.milestoneTarget)) } })
                    StitchedChoiceChip("100%", c.milestone100, { onUpdate { it.copy(companion = it.companion.copy(milestone100 = !c.milestone100)) } })
                }
            }

            Spacer(Modifier.height(10.dp))
            PetSwitchRow(
                title = "Low battery alerts",
                subtitle = "Gentle warning once per level during discharge.",
                checked = c.lowBatteryAlerts,
                testTag = "switch_low_battery",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(lowBatteryAlerts = v)) } }
            )
            if (c.lowBatteryAlerts) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompanionSettings.LOW_LEVELS.forEach { lvl ->
                        StitchedChoiceChip(
                            label = "$lvl%",
                            selected = c.lowBatteryLevelPct == lvl,
                            onClick = { onUpdate { it.copy(companion = it.companion.copy(lowBatteryLevelPct = lvl)) } }
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Critical battery alerts (10% / 5%)",
                subtitle = "Urgent reminder even during quiet hours or snooze.",
                checked = c.criticalBatteryAlerts,
                testTag = "switch_critical_battery",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(criticalBatteryAlerts = v)) } }
            )

            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Temperature overheat alerts",
                subtitle = "Reacts when battery reaches warm, dizzy (45°C+), or critical (50°C+) levels.",
                checked = c.tempAlerts,
                testTag = "switch_temp_alerts",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(tempAlerts = v)) } }
            )
            if (c.tempAlerts) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompanionSettings.TEMP_THRESHOLDS.forEach { deg ->
                        StitchedChoiceChip(
                            label = "${deg}°C+",
                            selected = c.tempThresholdC == deg,
                            onClick = { onUpdate { it.copy(companion = it.companion.copy(tempThresholdC = deg)) } }
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PetSwitchRow(
                    title = "Battery alert vibration",
                    subtitle = "Scale haptic cues cleanly with your pet.",
                    checked = c.batteryVibration,
                    onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(batteryVibration = v)) } }
                )
                PetSwitchRow(
                    title = "Battery alert sound",
                    subtitle = "Plays a gentle system notification chime on urgent alerts.",
                    checked = c.batterySound,
                    onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(batterySound = v)) } }
                )
                PetSwitchRow(
                    title = "Quiet hours",
                    subtitle = "${formatHour(c.quietStartHour)} – ${formatHour(c.quietEndHour)} (suppresses non-critical alerts)",
                    checked = c.quietHoursEnabled,
                    onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(quietHoursEnabled = v)) } }
                )
            }
            if (c.quietHoursEnabled) {
                Spacer(Modifier.height(6.dp))
                SectionLabel("Quiet schedule (full 24-hour range)")
                Spacer(Modifier.height(6.dp))
                RecessedSubCard(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Start hour", fontFamily = JakartaFontFamily, fontSize = 11.5.sp, color = AppColors.textSecondary)
                            Text(formatHour(c.quietStartHour), fontFamily = NunitoFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TactilePillButton(
                                onClick = {
                                    val prev = (c.quietStartHour + 23) % 24
                                    onUpdate { it.copy(companion = it.companion.copy(quietStartHour = prev)) }
                                },
                                tone = PillTone.Cream,
                                minHeight = 48.dp,
                                modifier = Modifier.testTag("quiet_start_minus")
                            ) { Text("−", fontFamily = NunitoFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground) }
                            TactilePillButton(
                                onClick = {
                                    val next = (c.quietStartHour + 1) % 24
                                    onUpdate { it.copy(companion = it.companion.copy(quietStartHour = next)) }
                                },
                                tone = PillTone.Cream,
                                minHeight = 48.dp,
                                modifier = Modifier.testTag("quiet_start_plus")
                            ) { Text("+", fontFamily = NunitoFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("End hour", fontFamily = JakartaFontFamily, fontSize = 11.5.sp, color = AppColors.textSecondary)
                            Text(formatHour(c.quietEndHour), fontFamily = NunitoFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TactilePillButton(
                                onClick = {
                                    val prev = (c.quietEndHour + 23) % 24
                                    onUpdate { it.copy(companion = it.companion.copy(quietEndHour = prev)) }
                                },
                                tone = PillTone.Cream,
                                minHeight = 48.dp,
                                modifier = Modifier.testTag("quiet_end_minus")
                            ) { Text("−", fontFamily = NunitoFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground) }
                            TactilePillButton(
                                onClick = {
                                    val next = (c.quietEndHour + 1) % 24
                                    onUpdate { it.copy(companion = it.companion.copy(quietEndHour = next)) }
                                },
                                tone = PillTone.Cream,
                                minHeight = 48.dp,
                                modifier = Modifier.testTag("quiet_end_plus")
                            ) { Text("+", fontFamily = NunitoFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground) }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(22 to 6, 23 to 7, 0 to 8).forEach { (s, e) ->
                        StitchedChoiceChip(
                            label = "${formatHour(s)}–${formatHour(e)}",
                            selected = c.quietStartHour == s && c.quietEndHour == e,
                            onClick = { onUpdate { it.copy(companion = it.companion.copy(quietStartHour = s, quietEndHour = e)) } }
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            val nowMs = System.currentTimeMillis()
            val snoozed = snoozeUntil > nowMs
            SectionLabel(if (snoozed) "Alerts snoozed (${((snoozeUntil - nowMs) / 60_000L) + 1}m left)" else "Snooze alerts temporarily")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompanionSettings.SNOOZE_DURATIONS.forEach { m ->
                    StitchedChoiceChip(
                        label = "${m}m",
                        selected = false,
                        onClick = { PetEventManager.snoozeAlertsForMinutes(m) }
                    )
                }
                if (snoozed) {
                    StitchedChoiceChip(
                        label = "Resume now",
                        selected = true,
                        onClick = { PetEventManager.snoozeAlertsForMinutes(0) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FocusCompanionCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val focus by PetPreferences.focusState.collectAsState()
    val fallbackQuickTimer = remember { MutableStateFlow(FocusEventHandler.QuickTimerState()) }
    val quickTimer by (PetEventManager.focusHandler?.quickTimer ?: fallbackQuickTimer).collectAsState()
    val c = settings.companion

    LaunchedEffect(Unit) { PetEventManager.init(context) }

    var nowElapsed by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(
        focus.isActive,
        focus.paused,
        quickTimer.countdownRunning,
        quickTimer.stopwatchRunning,
        expanded
    ) {
        nowElapsed = android.os.SystemClock.elapsedRealtime()
        while (expanded && ((focus.isActive && !focus.paused) || quickTimer.countdownRunning || quickTimer.stopwatchRunning)) {
            delay(500L)
            nowElapsed = android.os.SystemClock.elapsedRealtime()
        }
    }

    val cdRemainingMs = quickTimer.countdownRemainingNow(nowElapsed)
    val cdRemainingSec = ((cdRemainingMs + 500L) / 1000L).toInt().coerceAtLeast(0)
    val cdPaused = !quickTimer.countdownRunning && quickTimer.countdownPausedRemMs > 0L
    val swElapsedMs = quickTimer.stopwatchElapsedNow(nowElapsed)
    val swElapsedSec = (swElapsedMs / 1000L).toInt().coerceAtLeast(0)

    val summary = when {
        quickTimer.countdownRunning -> "Timer · %02d:%02d".format(cdRemainingSec / 60, cdRemainingSec % 60)
        focus.isActive -> {
            val sec = ((PetEventManager.focusHandler?.remainingMsNow(nowElapsed) ?: focus.remainingMs) / 1000L).toInt()
            "${focus.phase.name.lowercase().replace('_', ' ')} · ${"%02d:%02d".format(sec / 60, sec % 60)}"
        }
        quickTimer.stopwatchRunning -> "Stopwatch · %02d:%02d".format(swElapsedSec / 60, swElapsedSec % 60)
        !c.focusEnabled -> "Countdown & Stopwatch ready"
        else -> "${c.focusWorkMin}m focus · ${focus.completedToday} done today"
    }

    val badge = when {
        quickTimer.countdownRunning -> "%02d:%02d".format(cdRemainingSec / 60, cdRemainingSec % 60)
        focus.completedToday > 0 -> "${focus.completedToday} done"
        else -> null
    }

    ExpandableQuiltedSectionCard(
        title = "Focus, Timers & Stopwatch",
        summary = summary,
        badgeText = badge,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_focus_productivity"
    ) {
        PetSwitchRow(
            title = "Timer & focus completion chime",
            subtitle = "Play notification chime alongside confetti burst, toast & pet celebration.",
            checked = c.timerSound,
            testTag = "switch_timer_sound",
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(timerSound = v)) } }
        )

        Spacer(Modifier.height(10.dp))

        // ---- Countdown Timer Panel ----
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.recessed.copy(alpha = 0.55f))
                .border(1.dp, AppColors.border, RoundedCornerShape(16.dp))
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Countdown Timer",
                        fontFamily = JakartaFontFamily,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                    Text(
                        text = quickTimer.lastFinishedLabel ?: "Pet hops on start, warns at 5s & bursts confetti at 00:00",
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.sp,
                        color = if (quickTimer.lastFinishedLabel != null) AppColors.lavenderInk else AppColors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "%02d:%02d".format(cdRemainingSec / 60, cdRemainingSec % 60),
                    fontFamily = JakartaFontFamily,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (quickTimer.countdownRunning) AppColors.lavenderInk else AppColors.onBackground,
                    modifier = Modifier.testTag("text_countdown_clock")
                )
            }

            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val presets = listOf(10 to "10s", 30 to "30s", 60 to "1m", 180 to "3m", 300 to "5m", 600 to "10m", 900 to "15m", 1500 to "25m")
                presets.forEach { (sec, label) ->
                    StitchedChoiceChip(
                        label = label,
                        selected = c.countdownDurationSec == sec,
                        onClick = {
                            onUpdate { it.copy(companion = it.companion.copy(countdownDurationSec = sec)) }
                            PetEventManager.focusHandler?.startCountdownSeconds(sec)
                        },
                        modifier = Modifier.testTag("countdown_preset_${sec}s")
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TactilePillButton(
                    onClick = { PetEventManager.focusHandler?.startOrToggleCountdown(null) },
                    tone = PillTone.Lavender,
                    modifier = Modifier.weight(1f).testTag("btn_countdown_start_pause")
                ) {
                    Text(
                        text = when {
                            quickTimer.countdownRunning -> "Pause Timer"
                            cdPaused -> "Resume Timer"
                            else -> "Start Timer"
                        },
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.lavenderInk
                    )
                }
                if (quickTimer.countdownRunning || cdPaused) {
                    TactilePillButton(
                        onClick = { PetEventManager.focusHandler?.resetCountdown() },
                        tone = PillTone.Danger,
                        modifier = Modifier.testTag("btn_countdown_reset")
                    ) {
                        Text("Reset", fontFamily = NunitoFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.danger)
                    }
                } else {
                    TactilePillButton(
                        onClick = { PetEventManager.triggerTestCelebration(context) },
                        tone = PillTone.Cream,
                        modifier = Modifier.testTag("btn_test_confetti_burst")
                    ) {
                        Text("Test Burst", fontFamily = NunitoFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // ---- Stopwatch Panel ----
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.recessed.copy(alpha = 0.55f))
                .border(1.dp, AppColors.border, RoundedCornerShape(16.dp))
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Stopwatch",
                        fontFamily = JakartaFontFamily,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                    Text(
                        text = if (quickTimer.stopwatchLapsMs.isEmpty()) "Pet cheers on start, laps & finish"
                        else "Last lap: %02d:%02d".format(
                            ((quickTimer.stopwatchLapsMs.lastOrNull() ?: 0L) / 1000L).toInt() / 60,
                            ((quickTimer.stopwatchLapsMs.lastOrNull() ?: 0L) / 1000L).toInt() % 60
                        ),
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.sp,
                        color = AppColors.textSecondary
                    )
                }
                Text(
                    text = "%02d:%02d".format(swElapsedSec / 60, swElapsedSec % 60),
                    fontFamily = JakartaFontFamily,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (quickTimer.stopwatchRunning) AppColors.lavenderInk else AppColors.onBackground,
                    modifier = Modifier.testTag("text_stopwatch_clock")
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TactilePillButton(
                    onClick = { PetEventManager.focusHandler?.toggleStopwatch() },
                    tone = PillTone.Lavender,
                    modifier = Modifier.weight(1f).testTag("btn_stopwatch_toggle")
                ) {
                    Text(
                        text = when {
                            quickTimer.stopwatchRunning -> "Pause"
                            swElapsedSec > 0 -> "Resume"
                            else -> "Start"
                        },
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.lavenderInk
                    )
                }
                if (quickTimer.stopwatchRunning) {
                    TactilePillButton(
                        onClick = { PetEventManager.focusHandler?.lapStopwatch() },
                        tone = PillTone.Cream,
                        modifier = Modifier.testTag("btn_stopwatch_lap")
                    ) {
                        Text("Lap", fontFamily = NunitoFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                    }
                }
                if (swElapsedSec > 0 || quickTimer.stopwatchLapsMs.isNotEmpty()) {
                    TactilePillButton(
                        onClick = { PetEventManager.focusHandler?.resetStopwatch() },
                        tone = PillTone.Danger,
                        modifier = Modifier.testTag("btn_stopwatch_reset")
                    ) {
                        Text("Reset", fontFamily = NunitoFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.danger)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---- Pomodoro Focus Companion ----
        PetSwitchRow(
            title = "Pomodoro focus companion",
            subtitle = "Pet concentrates silently during work, nudges halfway, and erupts in confetti when done.",
            checked = c.focusEnabled,
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(focusEnabled = v)) } }
        )
        if (c.focusEnabled) {
            Spacer(Modifier.height(10.dp))
            SectionLabel("Focus work length")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 25, 45, 60).forEach { m ->
                    StitchedChoiceChip("${m}m", c.focusWorkMin == m, { onUpdate { it.copy(companion = it.companion.copy(focusWorkMin = m)) } })
                }
            }
            Spacer(Modifier.height(8.dp))
            PetSliderRow(
                label = "Custom focus duration",
                valueText = "${c.focusWorkMin} min",
                value = c.focusWorkMin.toFloat(),
                range = 5f..90f,
                steps = 16,
                testTag = "slider_custom_focus",
                onValueChange = { v ->
                    val mins = ((v / 5f).toInt() * 5).coerceIn(5, 90)
                    onUpdate { it.copy(companion = it.companion.copy(focusWorkMin = mins)) }
                }
            )
            Spacer(Modifier.height(8.dp))
            SectionLabel("Short break / Long break")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 5, 10).forEach { m ->
                    StitchedChoiceChip("${m}m break", c.focusShortBreakMin == m, { onUpdate { it.copy(companion = it.companion.copy(focusShortBreakMin = m)) } })
                }
                listOf(15, 20, 30).forEach { m ->
                    StitchedChoiceChip("${m}m long", c.focusLongBreakMin == m, { onUpdate { it.copy(companion = it.companion.copy(focusLongBreakMin = m)) } })
                }
            }
            Spacer(Modifier.height(10.dp))
            PetSwitchRow(
                title = "Show session badge on pet",
                subtitle = "Displays completed count badge on active floating sessions.",
                checked = c.focusShowBadge,
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(focusShowBadge = v)) } }
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TactilePillButton(
                    onClick = {
                        val fh = PetEventManager.focusHandler
                        if (focus.isActive) fh?.togglePauseResume() else fh?.startFocus()
                    },
                    tone = PillTone.Lavender,
                    modifier = Modifier.weight(1f).testTag("btn_focus_start_pause")
                ) {
                    Text(
                        text = when {
                            focus.isActive && focus.paused -> "Resume"
                            focus.isActive -> "Pause"
                            else -> "Start Focus (${c.focusWorkMin}m)"
                        },
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.lavenderInk
                    )
                }
                if (focus.isActive) {
                    TactilePillButton(
                        onClick = { PetEventManager.focusHandler?.stopFocus() },
                        tone = PillTone.Danger
                    ) {
                        Text("Stop", fontFamily = NunitoFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.danger)
                    }
                } else {
                    TactilePillButton(
                        onClick = { PetEventManager.focusHandler?.startBreak(false) },
                        tone = PillTone.Cream
                    ) {
                        Text("Break", fontFamily = NunitoFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WellnessRemindersCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenPermissions: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val habits by PetPreferences.habitProgress.collectAsState()
    val c = settings.companion
    val hasUsage = ReminderEventHandler.hasUsageStatsPermission(context)

    val parts = buildList {
        add(if (c.eyeRestEnabled) "Eye ${c.eyeRestIntervalMin}m" else "Eye Off")
        add(if (c.hydrationEnabled) "Water ${habits.hydrationDoneToday}/${c.hydrationDailyGoal}" else "Water Off")
    }.joinToString(" · ")

    ExpandableQuiltedSectionCard(
        title = "Wellness Reminders",
        summary = parts,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_wellness_reminders"
    ) {
        PetSwitchRow(
            title = "Eye rest & screen break",
            subtitle = "Pauses automatically when screen is off; gentle wellness reminder only.",
            checked = c.eyeRestEnabled,
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(eyeRestEnabled = v)) } }
        )
        if (c.eyeRestEnabled) {
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompanionSettings.EYE_INTERVALS.forEach { m ->
                    StitchedChoiceChip("${m}m", c.eyeRestIntervalMin == m, { onUpdate { it.copy(companion = it.companion.copy(eyeRestIntervalMin = m)) } })
                }
                StitchedChoiceChip("20-20-20", c.eyeRule202020, { onUpdate { it.copy(companion = it.companion.copy(eyeRule202020 = !c.eyeRule202020)) } })
            }
            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Use UsageStats screen time (optional)",
                subtitle = if (hasUsage) "Granted — measures continuous screen-on intervals accurately." else "Requires optional Usage Access in Permissions Manager.",
                checked = c.useUsageStatsForEyeRest && hasUsage,
                onCheckedChange = { v ->
                    if (v && !hasUsage) onOpenPermissions()
                    else onUpdate { it.copy(companion = it.companion.copy(useUsageStatsForEyeRest = v)) }
                }
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TactilePillButton(onClick = { PetEventManager.reminderHandler?.completeEyeRest() }, tone = PillTone.Cream) {
                    Text("Rested Now", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
                TactilePillButton(onClick = { PetEventManager.reminderHandler?.snoozeEyeRest(10) }, tone = PillTone.Cream) {
                    Text("Snooze 10m", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        PetSwitchRow(
            title = "Hydration reminder",
            subtitle = "Today: ${habits.hydrationDoneToday}/${c.hydrationDailyGoal} glasses (gentle lifestyle prompt).",
            checked = c.hydrationEnabled,
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(hydrationEnabled = v)) } }
        )
        if (c.hydrationEnabled) {
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompanionSettings.HYDRATION_INTERVALS.forEach { m ->
                    StitchedChoiceChip("${m}m", c.hydrationIntervalMin == m, { onUpdate { it.copy(companion = it.companion.copy(hydrationIntervalMin = m)) } })
                }
            }
            Spacer(Modifier.height(8.dp))
            PetSliderRow(
                label = "Custom hydration interval",
                valueText = "${c.hydrationIntervalMin} min",
                value = c.hydrationIntervalMin.toFloat(),
                range = 15f..180f,
                steps = 10,
                testTag = "slider_custom_hydration",
                onValueChange = { v ->
                    val mins = ((v / 15f).toInt() * 15).coerceIn(15, 180)
                    onUpdate { it.copy(companion = it.companion.copy(hydrationIntervalMin = mins)) }
                }
            )
            Spacer(Modifier.height(6.dp))
            SectionLabel("Daily hydration goal (${c.hydrationDailyGoal} glasses)")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(6, 8, 10, 12).forEach { g ->
                    StitchedChoiceChip("$g", c.hydrationDailyGoal == g, { onUpdate { it.copy(companion = it.companion.copy(hydrationDailyGoal = g)) } })
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TactilePillButton(onClick = { PetEventManager.reminderHandler?.logHydrationDrink() }, tone = PillTone.Lavender, modifier = Modifier.testTag("btn_drink_water")) {
                    Text("💧 Drink Water (+1)", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.lavenderInk)
                }
                TactilePillButton(onClick = { PetEventManager.reminderHandler?.snoozeHydration(15) }, tone = PillTone.Cream) {
                    Text("Snooze 15m", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
            }
        }
    }
}

// Music & Dancing UI is implemented in MusicDanceSettingsCard.kt

@Composable
internal fun NotifAttentionCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenPermissions: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val hasNotifAccess = MediaAndNotifHandler.hasNotificationListenerPermission(context)
    val c = settings.companion
    var showAppPicker by remember { mutableStateOf(false) }

    val summary = if (!c.notifAttentionEnabled) {
        "Off"
    } else {
        "${c.notifAllowedPackages.size} selected app(s)" + if (!hasNotifAccess) " · Needs access" else ""
    }

    ExpandableQuiltedSectionCard(
        title = "Notifications & Attention",
        summary = summary,
        badgeText = if (c.notifAttentionEnabled && c.notifAllowedPackages.isNotEmpty()) "${c.notifAllowedPackages.size}" else null,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_notifications_attention"
    ) {
        PetSwitchRow(
            title = "Selected-app attention & icon badge",
            subtitle = "Shows a clickable app icon beside your pet so tapping it opens that app. Never reads message contents.",
            checked = c.notifAttentionEnabled,
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(notifAttentionEnabled = v)) } }
        )
        if (c.notifAttentionEnabled) {
            if (!hasNotifAccess) {
                Spacer(Modifier.height(8.dp))
                TactilePillButton(onClick = onOpenPermissions, tone = PillTone.Peach, modifier = Modifier.fillMaxWidth()) {
                    Text("Enable Notification Access to activate", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
            }
            Spacer(Modifier.height(8.dp))
            TactilePillButton(
                onClick = { showAppPicker = true },
                tone = PillTone.Lavender,
                modifier = Modifier.fillMaxWidth().testTag("btn_pick_notif_apps")
            ) {
                Text(
                    text = "Choose Allowed Apps (${c.notifAllowedPackages.size} selected)",
                    fontFamily = NunitoFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.lavenderInk
                )
            }
            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Show unread count badge",
                subtitle = "Shows unread count on floating app icons & pet badge.",
                checked = c.notifShowCountBadge,
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(notifShowCountBadge = v)) } }
            )
            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Quiet attention mode",
                subtitle = "Suppresses speech bubble names on new app notifications.",
                checked = c.notifQuietMode,
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(notifQuietMode = v)) } }
            )
        }
    }

    if (showAppPicker) {
        AllowedAppsPickerDialog(
            selectedPackages = c.notifAllowedPackages,
            onDismiss = { showAppPicker = false },
            onSave = { picked ->
                showAppPicker = false
                onUpdate { it.copy(companion = it.companion.copy(notifAllowedPackages = picked)) }
            }
        )
    }
}

@Composable
internal fun HabitStreakCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val progress by PetPreferences.habitProgress.collectAsState()
    val c = settings.companion

    val summary = if (!c.habitsEnabled) "Off"
    else "${progress.streakDays}d streak · ${progress.totalToday} completed today"

    ExpandableQuiltedSectionCard(
        title = "Pet Habits & Rewards",
        summary = summary,
        badgeText = if (progress.streakDays > 0) "${progress.streakDays}d" else null,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_habits_rewards"
    ) {
        PetSwitchRow(
            title = "Track daily streaks & milestones",
            subtitle = "Earned from completed focus rounds, hydration logs, and eye breaks.",
            checked = c.habitsEnabled,
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(habitsEnabled = v)) } }
        )
        if (c.habitsEnabled) {
            Spacer(Modifier.height(10.dp))
            RecessedSubCard(Modifier.fillMaxWidth()) {
                Text(
                    text = "Today: ${progress.focusDoneToday} focus · ${progress.hydrationDoneToday} water · ${progress.eyeBreaksDoneToday} eye breaks",
                    fontFamily = NunitoFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Spacer(Modifier.height(8.dp))
                val maxPts = (progress.weeklyPoints.maxOrNull() ?: 1).coerceAtLeast(1)
                Row(
                    Modifier.fillMaxWidth().height(48.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    progress.weeklyPoints.forEachIndexed { idx, pts ->
                        val frac = (pts.toFloat() / maxPts.toFloat()).coerceIn(0.12f, 1f)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height((36.dp * frac).coerceAtLeast(5.dp))
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (idx == 6) AppColors.lavenderInk else AppColors.lavenderBorder)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("7-day completion activity", fontFamily = JakartaFontFamily, fontSize = 11.sp, color = AppColors.textSecondary)
            }
        }
    }
}

@Composable
internal fun QuickToolsAndPermissionsCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenPermissions: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val c = settings.companion

    ExpandableQuiltedSectionCard(
        title = "Utilities & Quick Actions",
        summary = if (c.quickToolsEnabled) "Quick Tools menu active + Permissions Manager" else "Permissions Manager",
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_quick_tools"
    ) {
        PetSwitchRow(
            title = "Floating Quick Tools in long-press menu",
            subtitle = "Adds Focus, Stopwatch, 5m Timer, Water, and System Battery buttons under the pet menu.",
            checked = c.quickToolsEnabled,
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(quickToolsEnabled = v)) } }
        )
        Spacer(Modifier.height(8.dp))
        PetSwitchRow(
            title = "Smart Floating Clipboard Pill",
            subtitle = "Holds a quick-paste pill beside the pet when links, phone numbers, emails, or addresses are copied.",
            checked = c.smartClipboardEnabled,
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(smartClipboardEnabled = v)) } }
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TactilePillButton(
                onClick = onOpenPermissions,
                tone = PillTone.Lavender,
                modifier = Modifier.weight(1f).testTag("btn_open_permissions_manager")
            ) {
                Icon(Icons.Outlined.Security, contentDescription = null, tint = AppColors.lavenderInk, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Permissions Manager", fontFamily = NunitoFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.lavenderInk)
            }
            TactilePillButton(
                onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }
                },
                tone = PillTone.Cream
            ) {
                Text("System Battery", fontFamily = NunitoFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
            }
        }
    }
}

@Composable
private fun AllowedAppsPickerDialog(
    selectedPackages: Set<String>,
    onDismiss: () -> Unit,
    onSave: (Set<String>) -> Unit
) {
    val context = LocalContext.current
    data class AppEntry(val pkg: String, val label: String, val icon: Bitmap?)
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var chosen by remember { mutableStateOf(selectedPackages) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
            resolved
                .map { it.activityInfo.packageName }
                .distinct()
                .filter { it != context.packageName }
                .mapNotNull { pkg ->
                    runCatching {
                        val ai = pm.getApplicationInfo(pkg, 0)
                        val lbl = pm.getApplicationLabel(ai).toString()
                        val d = pm.getApplicationIcon(ai)
                        val bmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
                        val canvas = AndroidCanvas(bmp)
                        d.setBounds(0, 0, 48, 48)
                        d.draw(canvas)
                        AppEntry(pkg, lbl, bmp)
                    }.getOrNull()
                }
                .sortedBy { it.label.lowercase() }
        }
    }

    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps else apps.filter { it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.card,
        title = {
            Text("Allowed Notification Apps", fontFamily = NunitoFontFamily, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
        },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Filter apps...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(filtered, key = { it.pkg }) { app ->
                        val checked = app.pkg in chosen
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    chosen = if (checked) chosen - app.pkg else chosen + app.pkg
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { nowChecked ->
                                    chosen = if (nowChecked) chosen + app.pkg else chosen - app.pkg
                                }
                            )
                            if (app.icon != null) {
                                Image(bitmap = app.icon.asImageBitmap(), contentDescription = app.label, modifier = Modifier.size(28.dp))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                text = app.label,
                                fontFamily = JakartaFontFamily,
                                fontSize = 13.5.sp,
                                color = AppColors.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(chosen) }) {
                Text("Save", color = AppColors.lavenderInk, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = AppColors.textSecondary)
            }
        }
    )
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text = text,
        fontFamily = NunitoFontFamily,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Bold,
        color = AppColors.onBackground
    )
}

private fun formatHour(hour24: Int): String = "%02d:00".format(hour24.coerceIn(0, 23))
