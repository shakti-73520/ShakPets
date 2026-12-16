/*
 * Original source from AntiGem (https://github.com/antigem/antigem)
 * Copyright (C) AntiGem Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * Adapted for standalone AntiGem Pet Companion (PetPreview, MascotSpeechBubble, PetMenu, anchorAboveHead).
 * See LICENSE in the project root for full license text.
 */
package com.example.pet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.companion.life.TouchZone
import com.example.data.PetPreferences
import com.example.pet.pack.PackLook
import com.example.pet.pack.PetPacks
import kotlin.math.max
import kotlin.math.roundToInt

private val MascotInk = Color(0xFF2E2A6B)
private val MascotText = Color(0xFF1B1840)

/** Centers a popup above the pet's head, kept on screen; drops below it when there is no room above. */
internal fun anchorAboveHead(s: PetSim, w: Int, h: Int, boundsW: Int, pad: Int): IntOffset {
    val px = (s.x - w / 2f).roundToInt().coerceIn(pad, max(pad, boundsW - w - pad))
    var py = (s.y - s.r * 1.8f - h).roundToInt()
    if (py < pad) py = (s.y + s.r * 1.45f).roundToInt()
    return IntOffset(px, py)
}

/** Lets Settings make a preview pet do things ("Try it" buttons). */
class PetPreviewController {
    internal var sim: PetSim? = null
    fun sayName() { sim?.sayName() }
    fun tap() { sim?.let { it.onPress(); it.onTap() } }
    fun wave() { sim?.waveHello() }
    fun special() { sim?.special() }
    fun treat() { sim?.treat() }
    fun dance() { sim?.dance() }
    fun spin() { sim?.onDoubleTap() }
    fun nap() { sim?.nap() }
    fun dizzy() { sim?.dizzy() }
    fun angry() { sim?.angry() }
    fun celebrate() { sim?.celebrate() }
    /** Toggles thinking state (true) or stops and celebrates (false). */
    fun toggleThinking(): Boolean = sim?.toggleThinking() ?: false
    /** Picture pets: shows a state, reaction or animation by name for [ms]; false when this pet has none. */
    fun play(what: String, ms: Long = 5000L): Boolean = sim?.let { it.art?.onRemote(it, what, ms) } ?: false
    /** Picture pets: a tap on one half ([side] -1 left, 1 right). */
    fun tapSide(side: Int) { sim?.let { it.onPress(side); it.onTap() } }
}

@Composable
fun rememberPetPreviewController(): PetPreviewController = remember { PetPreviewController() }

/**
 * A pet in place (Settings gallery & editors): same drawing and behaviour, drawn [zoom]x bigger,
 * stays put, with its own speech bubble. Tap: says its name (then usual tap reactions),
 * double-tap: spin, long-press: signature move.
 */
@Composable
fun PetPreview(
    kind: PetKind,
    look: PetLook = PetLook(),
    modifier: Modifier = Modifier,
    zoom: Float = 1f,
    controller: PetPreviewController? = null,
    interactive: Boolean = true,
    showBubble: Boolean = true,
    haptics: Boolean = true,
    packId: String? = null,
    packLook: PackLook = PackLook(),
    workAnim: Int = 1,
    live: Boolean = true,
    startDelayMs: Long = 0L
) {
    val density = LocalDensity.current.density
    val sim = remember(density) {
        PetSim(density).apply {
            boundsW = 100_000f
            boundsH = 100_000f
            x = 50_000f
            y = 50_000f
            greet = false
            tuning = PetTuning(restAfterS = 4f, sleepAfterS = 45f, wander = false, haptics = haptics)
        }
    }
    val packsVersion by PetPacks.version.collectAsState()
    val globalSettings by PetPreferences.settings.collectAsState()
    val art: PetArt = remember(kind, look.palette, look.option(kind), density, packId, packLook, workAnim, packsVersion) {
        if (packId != null) createPackArt(packId, packLook, workAnim, density) ?: createPetArt(PetKind.GEMMY, PetLook(), density)
        else createPetArt(kind, look, density)
    }
    val lines = remember(kind, look, packId, packLook.nickname, packsVersion) {
        if (packId != null) packLines(packId, packLook.nickname.trim().ifEmpty { PetPacks.info(packId)?.name ?: kind.displayName })
        else PetLines(kind, look.name(kind), axe = look.option(kind) == 0)
    }
    val haptic = LocalHapticFeedback.current
    val lastNameAt = remember { longArrayOf(0L) }
    val lastZone = remember { arrayOf(TouchZone.GENERAL) }
    SideEffect {
        sim.art = art
        sim.lines = lines
        sim.petKind = kind
        sim.pokeZonesEnabled = globalSettings.companion.living.pokeZonesEnabled
        sim.livingEffectsEnabled = globalSettings.companion.living.effectsEnabled
        sim.hapticLight = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        controller?.sim = sim
    }
    LaunchedEffect(art) { sim.poke() }
    val started = remember { booleanArrayOf(false) }
    LaunchedEffect(sim, live) {
        if (!live) return@LaunchedEffect
        if (!started[0] && startDelayMs > 0L) kotlinx.coroutines.delay(startDelayMs)
        started[0] = true
        runPetLoop(sim)
    }

    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Canvas(
            Modifier
                .size(width = 72.dp * zoom, height = 96.dp * zoom)
                .then(
                    if (!interactive) Modifier else Modifier.pointerInput(sim, zoom) {
                        detectTapGestures(
                            onPress = { at ->
                                val bx = (at.x - size.width / 2f) / zoom.coerceAtLeast(0.5f)
                                val by = (at.y - size.height / 2f) / zoom.coerceAtLeast(0.5f)
                                val z = sim.classifyTouchZone(bx, by)
                                lastZone[0] = z
                                sim.onPress(if (at.x < size.width / 2f) -1 else 1, z)
                                tryAwaitRelease()
                            },
                            onTap = {
                                val now = System.currentTimeMillis()
                                if (now - lastNameAt[0] > 5000L) {
                                    lastNameAt[0] = now
                                    sim.sayName()
                                } else {
                                    sim.onTap(lastZone[0])
                                }
                            },
                            onDoubleTap = { sim.onDoubleTap() },
                            onLongPress = { if (sim.trick != Trick.SPECIAL) sim.special() }
                        )
                    }
                )
        ) {
            sim.frame
            scale(zoom, pivot = center) { drawPet(sim, art) }
        }
        if (showBubble) {
            AnimatedVisibility(
                visible = sim.speechVisible,
                modifier = Modifier
                    .zIndex(1f)
                    .wrapContentSize(unbounded = true)
                    .offset(y = (-6).dp),
                enter = fadeIn() + scaleIn(initialScale = 0.6f, transformOrigin = TransformOrigin(0.5f, 1f)),
                exit = fadeOut() + scaleOut(targetScale = 0.8f, transformOrigin = TransformOrigin(0.5f, 1f))
            ) {
                Box(Modifier.widthIn(max = 228.dp)) { MascotSpeechBubble(sim.speechText, small = zoom < 1.2f) }
            }
        }
    }
}

@Composable
internal fun MascotSpeechBubble(text: String, small: Boolean = false) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .shadow(6.dp, shape)
            .background(Color.White, shape)
            .border(1.5.dp, MascotInk, shape)
            .padding(horizontal = if (small) 9.dp else 11.dp, vertical = if (small) 4.dp else 6.dp)
    ) {
        Text(
            text = text,
            color = MascotText,
            fontSize = if (small) 11.5.sp else 13.sp,
            lineHeight = if (small) 15.sp else 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
    }
}

/** The long-press menu: two rows of three (Dance / Signature Move / Treat / Nap / Settings / Hide)
 * plus an optional compact Quick Tools strip for Focus, Stopwatch, Countdown Timer, Water & System Settings. */
@Composable
internal fun PetMenu(
    labels: PetMenuLabels,
    onDance: () -> Unit,
    onSpecial: () -> Unit,
    onTreat: () -> Unit,
    onNap: () -> Unit,
    onSettings: () -> Unit,
    onHide: () -> Unit,
    quickToolsEnabled: Boolean = false,
    activeMessCount: Int = 0,
    onCleanMess: () -> Unit = {},
    focusActive: Boolean = false,
    focusPaused: Boolean = false,
    focusRemainingSec: Int = 0,
    stopwatchRunning: Boolean = false,
    stopwatchElapsedSec: Int = 0,
    countdownRunning: Boolean = false,
    countdownPaused: Boolean = false,
    countdownRemainingSec: Int = 0,
    countdownDefaultSec: Int = 300,
    onToggleFocus: () -> Unit = {},
    onStopFocus: () -> Unit = {},
    onToggleStopwatch: () -> Unit = {},
    onLapStopwatch: () -> Unit = {},
    onResetStopwatch: () -> Unit = {},
    onToggleCountdown: () -> Unit = {},
    onResetCountdown: () -> Unit = {},
    onLogWater: () -> Unit = {},
    onOpenSystemBattery: () -> Unit = {}
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .shadow(8.dp, shape)
            .background(Color.White, shape)
            .border(1.5.dp, MascotInk, shape)
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            MascotMenuChip("💃", L.components.floatingMascot.dance, "pet_menu_dance", onDance)
            MascotMenuChip(labels.specialEmoji, labels.specialLabel, "pet_menu_special", onSpecial)
            MascotMenuChip(labels.treatEmoji, L.pets.common.treat, "pet_menu_treat", onTreat)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            MascotMenuChip("😴", L.components.floatingMascot.nap, "pet_menu_nap", onNap)
            MascotMenuChip("⚙️", L.common.settings, "pet_menu_settings", onSettings)
            MascotMenuChip("👋", L.common.hide, "pet_menu_hide", onHide)
        }
        if (activeMessCount > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                MascotMenuChip("🧼", "Clean ($activeMessCount)", "pet_menu_clean_mess", onCleanMess)
            }
        }
        if (quickToolsEnabled) {
            Box(
                Modifier
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .size(width = 210.dp, height = 1.dp)
                    .background(MascotInk.copy(alpha = 0.14f))
            )
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val focLabel = when {
                    focusActive && focusPaused -> "▶ ${formatClockMmSs(focusRemainingSec)}"
                    focusActive -> "⏸ ${formatClockMmSs(focusRemainingSec)}"
                    else -> "Focus"
                }
                MascotMenuChip("🍅", focLabel, "pet_menu_focus", onToggleFocus)
                if (focusActive) {
                    MascotMenuChip("⏹", "End", "pet_menu_focus_stop", onStopFocus)
                } else {
                    val swLabel = when {
                        stopwatchRunning -> "⏸ ${formatClockMmSs(stopwatchElapsedSec)}"
                        stopwatchElapsedSec > 0 -> "▶ ${formatClockMmSs(stopwatchElapsedSec)}"
                        else -> "Watch"
                    }
                    MascotMenuChip("⏱️", swLabel, "pet_menu_stopwatch", onToggleStopwatch)
                }
                val cdLabel = when {
                    countdownRunning -> "⏸ ${formatClockMmSs(countdownRemainingSec)}"
                    countdownPaused -> "▶ ${formatClockMmSs(countdownRemainingSec)}"
                    else -> formatShortPreset(countdownDefaultSec)
                }
                MascotMenuChip("⏳", cdLabel, "pet_menu_timer", onToggleCountdown)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                MascotMenuChip("💧", "Water", "pet_menu_water", onLogWater)
                when {
                    stopwatchRunning -> MascotMenuChip("🏁", "Lap", "pet_menu_sw_lap", onLapStopwatch)
                    stopwatchElapsedSec > 0 && !focusActive -> MascotMenuChip("↺", "Reset", "pet_menu_sw_reset", onResetStopwatch)
                    countdownRunning || countdownPaused -> MascotMenuChip("⏹", "Clear", "pet_menu_cd_reset", onResetCountdown)
                    else -> MascotMenuChip("🔋", "Battery", "pet_menu_sys_battery", onOpenSystemBattery)
                }
                if (stopwatchRunning && (countdownRunning || countdownPaused)) {
                    MascotMenuChip("⏹", "Clear", "pet_menu_cd_reset", onResetCountdown)
                } else {
                    MascotMenuChip("⚙️", "Tools", "pet_menu_tools_settings", onSettings)
                }
            }
        }
    }
}

private fun formatClockMmSs(totalSec: Int): String {
    val s = totalSec.coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}

private fun formatShortPreset(totalSec: Int): String {
    val s = totalSec.coerceAtLeast(1)
    return if (s < 60) "${s}s" else if (s % 60 == 0) "${s / 60}m" else formatClockMmSs(s)
}

@Composable
private fun MascotMenuChip(emoji: String, label: String, tag: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .size(width = 74.dp, height = 50.dp)
            .clip(RoundedCornerShape(14.dp))
            .testTag(tag)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(emoji, fontSize = 16.sp, lineHeight = 18.sp)
        Text(label, color = MascotText, fontSize = 11.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * Compact clickable app icon strip floating beside the pet when allowlisted app notifications
 * are pending. Clicking any icon opens that app directly via `openApp(pkg)`.
 */
@Composable
internal fun PendingNotifAppBadges(
    items: List<com.example.companion.PendingAppNotification>,
    showCountBadge: Boolean,
    onOpenApp: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .shadow(6.dp, shape)
            .background(Color.White.copy(alpha = 0.96f), shape)
            .border(1.4.dp, MascotInk, shape)
            .padding(horizontal = 5.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.take(4).forEach { item ->
            val iconBitmap = remember(item.packageName) {
                runCatching {
                    val d = context.packageManager.getApplicationIcon(item.packageName)
                    val w = d.intrinsicWidth.coerceIn(32, 96)
                    val h = d.intrinsicHeight.coerceIn(32, 96)
                    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(bmp)
                    d.setBounds(0, 0, w, h)
                    d.draw(c)
                    bmp
                }.getOrNull()
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .testTag("pending_notif_app_${item.packageName}")
                    .clickable { onOpenApp(item.packageName) }
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                if (iconBitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = iconBitmap.asImageBitmap(),
                        contentDescription = "Open ${item.appLabel}",
                        modifier = Modifier.size(30.dp)
                    )
                } else {
                    Text(item.appLabel.take(2).uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MascotText)
                }
                if (showCountBadge && item.count > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(MascotInk)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = if (item.count > 9) "9+" else "${item.count}",
                            color = Color.White,
                            fontSize = 8.5.sp,
                            lineHeight = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
