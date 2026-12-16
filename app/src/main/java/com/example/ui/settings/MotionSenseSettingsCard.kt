/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.companion.PetEventManager
import com.example.companion.motion.MotionEventType
import com.example.companion.motion.MotionFrequency
import com.example.companion.motion.MotionPerformanceMode
import com.example.companion.motion.MotionVariation
import com.example.pet.PetKind
import com.example.pet.PetPreview
import com.example.pet.PetSettings
import com.example.pet.pack.PackLook
import com.example.pet.rememberPetPreviewController
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MotionSenseSettingsCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val telemetry by PetEventManager.motionTelemetryFlow(context).collectAsState()
    val m = settings.companion.motion
    val previewCtrl = rememberPetPreviewController()

    DisposableEffect(expanded, m.enabled, previewCtrl.sim) {
        val captured = previewCtrl.sim
        if (expanded) {
            if (captured != null) PetEventManager.attachPreviewSim(captured)
            if (m.enabled) {
                PetEventManager.motionManager?.sensorEngine?.setLiveTelemetrySubscriberDelta(1)
            }
        }
        onDispose {
            if (expanded && m.enabled) {
                PetEventManager.motionManager?.sensorEngine?.setLiveTelemetrySubscriberDelta(-1)
            }
            PetEventManager.detachPreviewSim(captured)
        }
    }

    val badge = when {
        !m.enabled -> null
        !telemetry.availability.hasAnyMotionSensor -> "No Sensors"
        telemetry.activeSampling -> "Live"
        else -> m.performanceMode.label.take(10)
    }
    val summary = when {
        !m.enabled -> "Off · Zero sensors active"
        !telemetry.availability.hasAnyMotionSensor -> "On · No hardware motion sensors detected"
        telemetry.lastGesture != null -> "On · Last: ${telemetry.lastGesture!!.type.label}"
        else -> "On · ${m.reactionVariation.label} · ${m.performanceMode.label}"
    }

    ExpandableQuiltedSectionCard(
        title = "Pet Motion Sense 2.0",
        summary = summary,
        badgeText = badge,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_motion_sense"
    ) {
        PetSwitchRow(
            title = "Enable Pet Motion Sense 2.0",
            subtitle = "Zero-permission phone tilt, shake, rotation, pickup & stillness physics + reactions.",
            checked = m.enabled,
            testTag = "switch_motion_enabled",
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(enabled = v))) } }
        )

        Spacer(Modifier.height(10.dp))

        // Real Hardware Live Motion Test & Calibration Panel
        RecessedSubCard(Modifier.fillMaxWidth().testTag("panel_live_motion_test")) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Live Motion Test Panel",
                    fontFamily = NunitoFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (telemetry.calibrated) AppColors.lavenderTop else AppColors.card)
                        .border(1.dp, if (telemetry.calibrated) AppColors.lavenderBorder else AppColors.border, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (telemetry.calibrating) "Calibrating…" else if (telemetry.calibrated) "Calibrated" else "Default Neutral",
                        fontFamily = JakartaFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (telemetry.calibrated) AppColors.lavenderInk else AppColors.textSecondary
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = telemetry.statusNote,
                fontFamily = JakartaFontFamily,
                fontSize = 11.5.sp,
                color = AppColors.textSecondary
            )

            Spacer(Modifier.height(8.dp))
            // Sensor availability pills
            val av = telemetry.availability
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SensorChip("Accel", av.hasAccelerometer)
                SensorChip("RotVec", av.hasRotationVector || av.hasGameRotationVector)
                SensorChip("Gyro", av.hasGyroscope)
                SensorChip("Gravity", av.hasGravity)
                SensorChip("LinAcc", av.hasLinearAccel)
            }

            Spacer(Modifier.height(10.dp))
            // Live miniature pet reacting to physical phone tilt/rotation & test buttons
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppColors.card.copy(alpha = 0.65f))
                    .border(1.dp, AppColors.border.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                PetPreview(
                    kind = settings.kind,
                    look = settings.look(),
                    zoom = 1.05f,
                    controller = previewCtrl,
                    interactive = true,
                    showBubble = true,
                    haptics = settings.haptics,
                    packId = if (settings.kind == PetKind.PACK) settings.packId else null,
                    packLook = if (settings.kind == PetKind.PACK) settings.packLook() else PackLook(),
                    workAnim = settings.workAnim
                )
            }

            Spacer(Modifier.height(8.dp))
            // Honest hardware readings
            TelemetryMetricRow("Pitch / Roll", "${telemetry.pitchDeg.roundToInt()}° / ${telemetry.rollDeg.roundToInt()}°")
            TelemetryMetricRow("Tilt / Flip", "${telemetry.tiltDirection.name} · Upside-down: ${if (telemetry.isUpsideDown) "Yes" else "No"}")
            TelemetryMetricRow(
                "Accel / Gyro",
                "${"%.2f".format(telemetry.linearAccelMagMs2)} m/s² · ${"%.2f".format(telemetry.angularSpeedRadS)} rad/s"
            )
            TelemetryMetricRow(
                "Shake / Stillness",
                "${(telemetry.shakeIntensity * 100f).roundToInt()}% · Still ${(telemetry.stillnessScore * 100f).roundToInt()}%"
            )
            TelemetryMetricRow(
                "Last Gesture",
                telemetry.lastGesture?.let { "${it.type.label} (${(it.confidence * 100f).roundToInt()}%)" } ?: "None yet"
            )

            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TactilePillButton(
                    onClick = { PetEventManager.motionManager?.sensorEngine?.startCalibration() },
                    tone = PillTone.Lavender,
                    modifier = Modifier.weight(1f).testTag("btn_motion_calibrate")
                ) {
                    Text(
                        text = if (telemetry.calibrating) "Hold Still…" else "Calibrate Phone",
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.lavenderInk
                    )
                }
                TactilePillButton(
                    onClick = { PetEventManager.motionManager?.sensorEngine?.resetCalibration() },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_motion_cal_reset")
                ) {
                    Text("Reset", fontFamily = NunitoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
            }

            Spacer(Modifier.height(8.dp))
            SectionLabel("Test gesture reactions")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TactilePillButton(
                    onClick = { PetEventManager.motionManager?.triggerTestMotionReaction(MotionEventType.SHAKE_STRONG) },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_test_motion_shake")
                ) {
                    Text("Shake", fontFamily = NunitoFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
                TactilePillButton(
                    onClick = { PetEventManager.motionManager?.triggerTestMotionReaction(MotionEventType.TILT_LEFT) },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_test_motion_tilt")
                ) {
                    Text("Tilt", fontFamily = NunitoFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
                TactilePillButton(
                    onClick = { PetEventManager.motionManager?.triggerTestMotionReaction(MotionEventType.ROTATE_FULL_CIRCLE) },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_test_motion_spin")
                ) {
                    Text("Spin", fontFamily = NunitoFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
                TactilePillButton(
                    onClick = { PetEventManager.motionManager?.triggerTestMotionReaction(MotionEventType.UPSIDE_DOWN_ENTER) },
                    tone = PillTone.Cream,
                    modifier = Modifier.testTag("btn_test_motion_upside_down")
                ) {
                    Text("Upside-Down", fontFamily = NunitoFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppColors.onBackground)
                }
                TactilePillButton(
                    onClick = { PetEventManager.motionManager?.triggerTestMotionReaction(MotionEventType.PHONE_PICKED_UP) },
                    tone = PillTone.Lavender,
                    modifier = Modifier.testTag("btn_test_motion_pickup")
                ) {
                    Text("Pickup", fontFamily = NunitoFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppColors.lavenderInk)
                }
            }
        }

        if (m.enabled) {
            Spacer(Modifier.height(10.dp))
            SectionLabel("Motion gesture categories")
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Shake gestures",
                subtitle = "Gentle, single, double, triple, strong & continuous shakes.",
                checked = m.shakeEnabled,
                testTag = "switch_motion_shake",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(shakeEnabled = v))) } }
            )
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Tilt & gravity lean",
                subtitle = "Left, right, forward, backward, gradual, sudden, sustained & alternating tilts.",
                checked = m.tiltEnabled,
                testTag = "switch_motion_tilt",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(tiltEnabled = v))) } }
            )
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Rotation & upside-down",
                subtitle = "Clockwise/CCW turns, half/full circles, and upside-down flip reactions.",
                checked = m.rotationEnabled,
                testTag = "switch_motion_rotation",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(rotationEnabled = v))) } }
            )
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Short linear impulses",
                subtitle = "Honest quick pushes, lifts, drops, and sudden-stop stumbles.",
                checked = m.translationEnabled,
                testTag = "switch_motion_translation",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(translationEnabled = v))) } }
            )
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Stillness & pickup",
                subtitle = "Surface vs handheld calm rest, plus cheerful greeting on pickup.",
                checked = m.stillnessPickupEnabled,
                testTag = "switch_motion_stillness",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(stillnessPickupEnabled = v))) } }
            )
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Compound gesture combos",
                subtitle = "Shake+rotate, tilt swing L-R-L, circle+stop, and pickup+rotate.",
                checked = m.compoundEnabled,
                testTag = "switch_motion_compound",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(compoundEnabled = v))) } }
            )

            Spacer(Modifier.height(10.dp))
            SectionLabel("Sensitivity tuning")
            Spacer(Modifier.height(6.dp))
            PetSliderRow(
                label = "Shake sensitivity",
                valueText = "${(m.shakeSensitivity * 100f).roundToInt()}%",
                value = m.shakeSensitivity,
                range = 0.4f..1.8f,
                steps = 6,
                onValueChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(shakeSensitivity = v))) } }
            )
            PetSliderRow(
                label = "Tilt sensitivity",
                valueText = "${(m.tiltSensitivity * 100f).roundToInt()}%",
                value = m.tiltSensitivity,
                range = 0.4f..1.8f,
                steps = 6,
                onValueChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(tiltSensitivity = v))) } }
            )
            PetSliderRow(
                label = "Rotation sensitivity",
                valueText = "${(m.rotationSensitivity * 100f).roundToInt()}%",
                value = m.rotationSensitivity,
                range = 0.4f..1.8f,
                steps = 6,
                onValueChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(rotationSensitivity = v))) } }
            )
            PetSliderRow(
                label = "Impulse sensitivity",
                valueText = "${(m.translationSensitivity * 100f).roundToInt()}%",
                value = m.translationSensitivity,
                range = 0.4f..1.8f,
                steps = 6,
                onValueChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(translationSensitivity = v))) } }
            )
            PetSliderRow(
                label = "Stillness & pickup sensitivity",
                valueText = "${(m.stillnessSensitivity * 100f).roundToInt()}%",
                value = m.stillnessSensitivity,
                range = 0.4f..1.8f,
                steps = 6,
                onValueChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(stillnessSensitivity = v))) } }
            )

            Spacer(Modifier.height(10.dp))
            SectionLabel("Reaction frequency & style")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MotionFrequency.entries.forEach { freq ->
                    StitchedChoiceChip(
                        label = freq.label,
                        selected = m.reactionFrequency == freq,
                        onClick = { onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(reactionFrequency = freq))) } }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MotionVariation.entries.forEach { v ->
                    StitchedChoiceChip(
                        label = v.label,
                        selected = m.reactionVariation == v,
                        onClick = { onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(reactionVariation = v))) } }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            PetSwitchRow(
                title = "Motion haptics",
                subtitle = "Tactile vibration feedback on shakes, flips & pickups.",
                checked = m.hapticsEnabled,
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(hapticsEnabled = v))) } }
            )
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Motion particle bursts",
                subtitle = "Sparkles, stars, sweat drops & pet-themed motion bursts.",
                checked = m.particlesEnabled,
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(particlesEnabled = v))) } }
            )
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Music + Motion dance cooperation",
                subtitle = "Tilting & shaking boosts music choreography energy without breaking the beat.",
                checked = m.musicMotionEnabled,
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(musicMotionEnabled = v))) } }
            )

            Spacer(Modifier.height(10.dp))
            SectionLabel("Performance & Battery mode")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MotionPerformanceMode.entries.forEach { mode ->
                    StitchedChoiceChip(
                        label = mode.label,
                        selected = m.performanceMode == mode,
                        onClick = { onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(performanceMode = mode))) } }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            PetSwitchRow(
                title = "Pause when screen is off",
                subtitle = "Recommended: unregisters all motion listeners immediately on screen off.",
                checked = m.pauseWhenScreenOff,
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(pauseWhenScreenOff = v))) } }
            )
            Spacer(Modifier.height(6.dp))
            PetSwitchRow(
                title = "Pause when floating pet is hidden",
                subtitle = "Recommended: runs zero sensors when the floating pet overlay is turned off.",
                checked = m.pauseWhenHidden,
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(motion = it.companion.motion.copy(pauseWhenHidden = v))) } }
            )
        }
    }
}

@Composable
private fun SensorChip(name: String, available: Boolean) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (available) Color(0xFFE7F5E8) else AppColors.card)
            .border(1.dp, if (available) Color(0xFF7BB77E) else AppColors.border, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = if (available) "✓ $name" else "✕ $name",
            fontFamily = JakartaFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (available) Color(0xFF285E2B) else AppColors.textMuted
        )
    }
}

@Composable
private fun TelemetryMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontFamily = JakartaFontFamily,
            fontSize = 11.5.sp,
            color = AppColors.textSecondary
        )
        Text(
            text = value,
            fontFamily = NunitoFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.onBackground
        )
    }
}
