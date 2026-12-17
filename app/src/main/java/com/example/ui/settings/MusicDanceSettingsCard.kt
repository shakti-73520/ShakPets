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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.companion.MediaAndNotifHandler
import com.example.companion.PetEventManager
import com.example.companion.music.AudioAnalysisMode
import com.example.companion.music.BeatSensitivity
import com.example.companion.music.DanceIntensity
import com.example.companion.music.DanceStyle
import com.example.companion.music.LocalAudioLocator
import com.example.companion.music.MusicFrameMetrics
import com.example.data.PetPreferences
import com.example.pet.PetSettings
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily
import kotlin.math.roundToInt

/**
 * Expanded "Music & Dancing" configuration & live rhythm telemetry card.
 * Exposes all 11 interactive controls, real-time BPM/beat telemetry, and zero-permission
 * synthesized Test Dance verification.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MediaDanceCard(
    settings: PetSettings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenPermissions: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit
) {
    val context = LocalContext.current
    val mediaPlaying by PetEventManager.mediaPlaying.collectAsState()
    val metrics by PetEventManager.musicMetrics.collectAsState()
    val overlayActive by PetPreferences.overlayActive.collectAsState()
    val hasNotifAccess = MediaAndNotifHandler.hasNotificationListenerPermission(context)
    val hasLocalFileAccess = LocalAudioLocator.hasLocalAudioAccess(context)
    val c = settings.companion

    val active = metrics.isPlaying || metrics.testStreamRunning || mediaPlaying
    val summary = when {
        metrics.testStreamRunning -> {
            val bpm = metrics.estimatedBpm?.let { "${it.roundToInt()} BPM · " } ?: ""
            "Test Dance · $bpm${metrics.currentMoveLabel}"
        }
        !c.mediaDanceEnabled -> "Off"
        mediaPlaying -> {
            val bpm = metrics.estimatedBpm?.let { "${it.roundToInt()} BPM · " } ?: ""
            "${metrics.activeStyle.label} · $bpm${metrics.beatStatusLabel}"
        }
        hasNotifAccess -> "${c.danceStyle.label} · MediaSession ready"
        else -> "${c.danceStyle.label} · AudioPlayback fallback"
    }
    val badgeText = when {
        metrics.testStreamRunning && metrics.estimatedBpm != null -> "${metrics.estimatedBpm!!.roundToInt()} BPM"
        metrics.testStreamRunning -> "Test Dance"
        active && metrics.estimatedBpm != null -> "${metrics.estimatedBpm!!.roundToInt()} BPM"
        active -> "Dancing"
        else -> null
    }

    ExpandableQuiltedSectionCard(
        title = "Music & Dancing",
        summary = summary,
        badgeText = badgeText,
        expanded = expanded,
        onToggle = onToggleExpand,
        testTag = "section_music_media"
    ) {
        // Live Rhythm Telemetry Panel
        MusicLiveTelemetryPanel(metrics = metrics, hasLocalFileAccess = hasLocalFileAccess)
        Spacer(Modifier.height(10.dp))

        // Control 11: Interactive Test Dance button (full 48.dp touch target)
        TactilePillButton(
            onClick = { PetEventManager.toggleTestDance(context) },
            tone = if (metrics.testStreamRunning) PillTone.Danger else PillTone.Lavender,
            minHeight = 48.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("btn_test_dance")
        ) {
            Text(
                text = if (metrics.testStreamRunning) "Stop Test Dance" else "Test Dance (Live Beat & Drop Showcase)",
                fontFamily = NunitoFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (metrics.testStreamRunning) AppColors.danger else AppColors.lavenderInk
            )
        }
        if (!overlayActive) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Turn on 'Show a floating pet' on tab 1 to see the floating pet dance live while testing.",
                fontFamily = JakartaFontFamily,
                fontSize = 11.sp,
                color = AppColors.textMuted
            )
        }

        Spacer(Modifier.height(10.dp))

        // Control 1: Music dancing master toggle
        PetSwitchRow(
            title = "Music dancing",
            subtitle = "Zero microphone permission (no RECORD_AUDIO). Syncs floating pet moves with music.",
            checked = c.mediaDanceEnabled,
            testTag = "switch_media_dance_enabled",
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(mediaDanceEnabled = v)) } }
        )

        Spacer(Modifier.height(8.dp))

        // Control 2: Auto beat sync toggle
        PetSwitchRow(
            title = "Auto beat sync",
            subtitle = "Locks choreography speed and jumps to detected beats or playback cadence.",
            checked = c.mediaAutoBeatSync,
            testTag = "switch_media_auto_beat_sync",
            onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(mediaAutoBeatSync = v)) } }
        )

        Spacer(Modifier.height(10.dp))

        // Control 3: Dance style selector (all 8 styles)
        SectionLabel("Dance style")
        Text(
            text = c.danceStyle.description,
            fontFamily = JakartaFontFamily,
            fontSize = 11.5.sp,
            color = AppColors.textSecondary
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DanceStyle.entries.forEach { style ->
                StitchedChoiceChip(
                    label = style.label,
                    selected = c.danceStyle == style,
                    onClick = { onUpdate { it.copy(companion = it.companion.copy(danceStyle = style)) } },
                    modifier = Modifier.testTag("dance_style_${style.id}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Control 4: Beat sensitivity
        SectionLabel("Beat sensitivity")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BeatSensitivity.entries.forEach { sens ->
                StitchedChoiceChip(
                    label = sens.label,
                    selected = c.beatSensitivity == sens,
                    onClick = { onUpdate { it.copy(companion = it.companion.copy(beatSensitivity = sens)) } },
                    modifier = Modifier.testTag("beat_sensitivity_${sens.id}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Control 5: Dance intensity
        SectionLabel("Dance intensity")
        Text(
            text = "Scales dynamically with your device's media volume (high volume = bigger leaps & wider moves).",
            fontFamily = JakartaFontFamily,
            fontSize = 11.5.sp,
            color = AppColors.textSecondary
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DanceIntensity.entries.forEach { intensity ->
                StitchedChoiceChip(
                    label = intensity.label,
                    selected = c.danceIntensity == intensity,
                    onClick = { onUpdate { it.copy(companion = it.companion.copy(danceIntensity = intensity)) } },
                    modifier = Modifier.testTag("dance_intensity_${intensity.id}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Controls 6-9: Detailed Choreography & Power toggles
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PetSwitchRow(
                title = "Bass-reactive movement",
                subtitle = "Triggers deeper squash, bounce, and legs kick on heavy bass & kicks.",
                checked = c.bassReactiveMovement,
                testTag = "switch_bass_reactive",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(bassReactiveMovement = v)) } }
            )
            PetSwitchRow(
                title = "Beat particle effects",
                subtitle = "Spawns throttled sparkles, hearts, and pet FX on drops (off in Battery Saver).",
                checked = c.beatParticleEffects,
                testTag = "switch_beat_particles",
                onCheckedChange = { v ->
                    onUpdate {
                        it.copy(companion = it.companion.copy(beatParticleEffects = v, mediaReactiveFx = v))
                    }
                }
            )
            PetSwitchRow(
                title = "Special moves on drops",
                subtitle = "Performs pet signature move + spin flourish when musical drops hit.",
                checked = c.specialOnDrops,
                testTag = "switch_special_drops",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(specialOnDrops = v)) } }
            )
            PetSwitchRow(
                title = "Dance while screen off",
                subtitle = "Keeps rhythm engine active when screen turns off; off saves extra battery.",
                checked = c.danceWhenScreenOff,
                testTag = "switch_dance_screen_off",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(danceWhenScreenOff = v)) } }
            )
            PetSwitchRow(
                title = "Dance workout heat",
                subtitle = "Builds warm blush, steam particles, and heat atmosphere during energetic dancing.",
                checked = c.danceHeatEnabled,
                testTag = "switch_dance_heat",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(danceHeatEnabled = v)) } }
            )
            PetSwitchRow(
                title = "Potty break while dancing",
                subtitle = "Allows occasional pee breaks after sustained heavy dancing.",
                checked = c.dancePeeEnabled,
                testTag = "switch_dance_pee",
                onCheckedChange = { v -> onUpdate { it.copy(companion = it.companion.copy(dancePeeEnabled = v)) } }
            )
        }

        Spacer(Modifier.height(10.dp))

        // Control 10: Audio analysis mode
        SectionLabel("Audio analysis mode")
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AudioAnalysisMode.entries.forEach { mode ->
                StitchedChoiceChip(
                    label = mode.label,
                    selected = c.audioAnalysisMode == mode,
                    onClick = { onUpdate { it.copy(companion = it.companion.copy(audioAnalysisMode = mode)) } },
                    modifier = Modifier.testTag("audio_analysis_mode_${mode.id}")
                )
            }
        }

        if (!hasNotifAccess || !hasLocalFileAccess) {
            Spacer(Modifier.height(10.dp))
            TactilePillButton(
                onClick = onOpenPermissions,
                tone = PillTone.Peach,
                minHeight = 48.dp,
                modifier = Modifier.fillMaxWidth().testTag("btn_music_open_permissions")
            ) {
                Text(
                    text = when {
                        !hasNotifAccess -> "Enable Notification Access & All Files Access for full sync"
                        else -> "Optional: Grant All Files Access to decode local MP3/FLAC BPM & Drops"
                    },
                    fontFamily = NunitoFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
            }
        }
    }
}

@Composable
private fun MusicLiveTelemetryPanel(metrics: MusicFrameMetrics, hasLocalFileAccess: Boolean) {
    RecessedSubCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("music_live_telemetry")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Live Music Telemetry",
                fontFamily = NunitoFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.onBackground
            )
            val stateChip = when {
                metrics.isDropSection -> "DROP!"
                metrics.isBuildupSection -> "BUILD-UP"
                metrics.isBasslineSection -> "BASSLINE"
                metrics.testStreamRunning -> "Test Stream"
                metrics.localFileMatchedName != null && metrics.isPlaying -> "Local Sync"
                metrics.isPlaying -> "Playing"
                else -> "Idle"
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (metrics.isPlaying) AppColors.lavenderTop else AppColors.cardBottom)
                    .border(1.dp, if (metrics.isPlaying) AppColors.lavenderBorder else AppColors.border, RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = stateChip,
                    fontFamily = NunitoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (metrics.isPlaying) AppColors.lavenderInk else AppColors.textSecondary
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        if (!metrics.trackTitle.isNullOrBlank()) {
            TelemetryRow("Track", metrics.trackTitle)
        }
        if (!metrics.localFileMatchedName.isNullOrBlank()) {
            TelemetryRow("Local file", metrics.localFileMatchedName)
        } else if (!metrics.localFileScanNote.isNullOrBlank() && metrics.isPlaying) {
            TelemetryRow("Source note", metrics.localFileScanNote)
        }
        val bpmText = when {
            metrics.estimatedBpm != null -> {
                val arrow = when {
                    metrics.bpmTrend > 0 -> " ↑"
                    metrics.bpmTrend < 0 -> " ↓"
                    else -> ""
                }
                "${metrics.estimatedBpm.roundToInt()} BPM$arrow"
            }
            metrics.isPlaying && !hasLocalFileAccess -> "Phrase Sync (Grant All Files Access for local files)"
            metrics.isPlaying -> "Phrase Sync (Streaming / non-local audio)"
            else -> "— (Waiting for audio)"
        }
        TelemetryRow("Estimated BPM", bpmText)
        TelemetryRow("Beat status", metrics.beatStatusLabel)
        val sectionLabel = when {
            metrics.isDropSection -> "Drop Climax (Heavy Bass Slam)"
            metrics.isBuildupSection -> "Build-Up / Riser (${(metrics.buildupIntensity * 100).roundToInt()}%)"
            metrics.isBasslineSection -> "Bassline Groove (${(metrics.basslineIntensity * 100).roundToInt()}%)"
            metrics.isChorusSection -> "Chorus"
            metrics.isQuietSection -> "Quiet Passage"
            metrics.isPlaying -> "Grooving"
            else -> "Idle"
        }
        TelemetryRow("Music phase", sectionLabel)
        TelemetryRow("Audio analysis", metrics.availability.label)
        TelemetryRow("Active style", metrics.activeStyle.label)
        TelemetryRow("Choreography", metrics.phraseName)
        TelemetryRow("Current move", metrics.currentMoveLabel)
        val intensityText = if (metrics.isPlaying) {
            "${metrics.mediaVolumePct}% vol · ${"%.2f".format(metrics.effectiveIntensity)}× energy"
        } else {
            "${metrics.mediaVolumePct}% vol"
        }
        TelemetryRow("Volume & energy", intensityText)

        if (metrics.isPlaying) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BandEnergyMeter("Bassline", maxOf(metrics.bassEnergy, metrics.basslineIntensity * 0.7f), Modifier.weight(1f))
                BandEnergyMeter("Build-Up", if (metrics.isBuildupSection) metrics.buildupIntensity else metrics.midEnergy, Modifier.weight(1f))
                BandEnergyMeter("Treble / Hit", metrics.trebleEnergy, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontFamily = JakartaFontFamily,
            fontSize = 11.5.sp,
            color = AppColors.textSecondary,
            modifier = Modifier.padding(end = 10.dp)
        )
        Text(
            text = value,
            fontFamily = NunitoFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Composable
private fun BandEnergyMeter(label: String, level: Float, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = label,
            fontFamily = JakartaFontFamily,
            fontSize = 10.5.sp,
            color = AppColors.textSecondary
        )
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(AppColors.recessed)
                .border(0.5.dp, AppColors.border, RoundedCornerShape(4.dp))
        ) {
            val fill = level.coerceIn(0.05f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth(fill)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(AppColors.lavenderInk)
            )
        }
    }
}
