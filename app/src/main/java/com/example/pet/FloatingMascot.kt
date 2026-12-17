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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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

private enum class PetMenuCategory(val emoji: String, val title: String, val tag: String) {
    ACTIONS("🎭", "Actions", "pet_menu_cat_actions"),
    GAMES("🎮", "Games", "pet_menu_cat_games"),
    MUSIC("🎵", "Music", "pet_menu_cat_music"),
    CARE("🍪", "Care", "pet_menu_cat_care"),
    TOOLS("🧰", "Tools", "pet_menu_cat_tools"),
    BUDDY("🐾", "Buddy", "pet_menu_cat_buddy"),
    CHAOS("⚡", "Chaos", "pet_menu_cat_chaos"),
    SYSTEM("⚙️", "System", "pet_menu_cat_system")
}

private data class PetMenuActionItem(
    val emoji: String,
    val label: String,
    val tag: String,
    val onClick: () -> Unit
)

/**
 * Hierarchical 2-level long-press menu:
 * - Level 1: Category Grid (Actions, Care, Timers, Buddy, Chaos, System)
 * - Level 2: All actions for the selected category in a clean 3-column grid with a Back button.
 */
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
    onOpenSystemBattery: () -> Unit = {},
    positionLocked: Boolean = false,
    onToggleLock: () -> Unit = {},
    videoMode: Boolean = false,
    onToggleVideoMode: () -> Unit = {},
    onClimbEdge: () -> Unit = {},
    onRoam: () -> Unit = {},
    onSpin: () -> Unit = {},
    onWave: () -> Unit = {},
    onGroom: () -> Unit = {},
    onStretch: () -> Unit = {},
    onTriggerBuddy: (com.example.companion.buddy.BuddyInteractionType) -> Unit = {},
    onTriggerChaos: (com.example.companion.chaos.ChaosPowerKind) -> Unit = {},
    onStartMiniGame: (com.example.companion.games.MiniGameKind) -> Unit = {},
    onGrabClipboard: () -> Unit = {},
    quickNoteText: String = "",
    onQuickNoteChange: (String) -> Unit = {},
    onCopyQuickNote: (String) -> Unit = {},
    onShareQuickNote: (String) -> Unit = {},
    localMusicState: com.example.companion.music.LocalMusicState = com.example.companion.music.LocalMusicState(),
    onOpenMusicBrowser: () -> Unit = {},
    onPlayLocalTrack: (com.example.companion.music.LocalMusicTrack) -> Unit = {},
    onToggleLocalMusic: () -> Unit = {},
    onNextLocalMusic: () -> Unit = {},
    onStopLocalMusic: () -> Unit = {},
    onOpenMusicPermission: () -> Unit = {},
    onKeyboardFocusChanged: (Boolean) -> Unit = {},
    onMenuInteraction: () -> Unit = {}
) {
    var selectedCategory by remember { mutableStateOf<PetMenuCategory?>(null) }
    var scratchpadOpen by remember { mutableStateOf(false) }
    val musicBrowserOpen = selectedCategory == PetMenuCategory.MUSIC
    LaunchedEffect(scratchpadOpen, musicBrowserOpen) {
        onKeyboardFocusChanged(scratchpadOpen || musicBrowserOpen)
    }
    val shape = RoundedCornerShape(18.dp)

    if (scratchpadOpen) {
        FloatingScratchpadCard(
            noteText = quickNoteText,
            onNoteChange = {
                onMenuInteraction()
                onQuickNoteChange(it)
            },
            onCopy = {
                onMenuInteraction()
                onCopyQuickNote(quickNoteText)
            },
            onShare = {
                onMenuInteraction()
                onShareQuickNote(quickNoteText)
            },
            onClear = {
                onMenuInteraction()
                onQuickNoteChange("")
            },
            onBack = {
                onMenuInteraction()
                scratchpadOpen = false
            }
        )
        return
    }

    if (musicBrowserOpen) {
        FloatingMusicBrowserCard(
            state = localMusicState,
            onPlayTrack = {
                onMenuInteraction()
                onPlayLocalTrack(it)
            },
            onTogglePlayPause = {
                onMenuInteraction()
                onToggleLocalMusic()
            },
            onNext = {
                onMenuInteraction()
                onNextLocalMusic()
            },
            onStop = {
                onMenuInteraction()
                onStopLocalMusic()
            },
            onOpenPermission = onOpenMusicPermission,
            onBack = {
                onMenuInteraction()
                selectedCategory = null
            }
        )
        return
    }

    Column(
        modifier = Modifier
            .shadow(8.dp, shape)
            .background(Color.White, shape)
            .border(1.5.dp, MascotInk, shape)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val cat = selectedCategory
        if (cat == null) {
            // Level 1: Category Grid (2 rows x 3 columns)
            val cats = PetMenuCategory.entries
            cats.chunked(3).forEach { rowCats ->
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    rowCats.forEach { c ->
                        val badgeLabel = if (c == PetMenuCategory.CARE && activeMessCount > 0) {
                            "${c.title} ($activeMessCount)"
                        } else {
                            c.title
                        }
                        MascotMenuChip(c.emoji, badgeLabel, c.tag) {
                            onMenuInteraction()
                            if (c == PetMenuCategory.MUSIC) {
                                onOpenMusicBrowser()
                            }
                            selectedCategory = c
                        }
                    }
                }
            }
        } else {
            // Level 2: Category Header (Back + Title) + 3-column Action Grid
            Row(
                modifier = Modifier
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFEDE7F6))
                        .border(1.dp, MascotInk.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .testTag("pet_menu_back")
                        .clickable {
                            onMenuInteraction()
                            selectedCategory = null
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("← Back", color = MascotText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "${cat.emoji} ${cat.title}",
                    color = MascotText,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            val items: List<PetMenuActionItem> = when (cat) {
                PetMenuCategory.ACTIONS -> listOf(
                    PetMenuActionItem("💃", L.components.floatingMascot.dance, "pet_menu_dance", onDance),
                    PetMenuActionItem(labels.specialEmoji, labels.specialLabel, "pet_menu_special", onSpecial),
                    PetMenuActionItem("🧗", "Climb", "pet_menu_climb", onClimbEdge),
                    PetMenuActionItem("🐾", "Walk", "pet_menu_roam", onRoam),
                    PetMenuActionItem("🌀", "Spin", "pet_menu_spin", onSpin),
                    PetMenuActionItem("👋", "Wave", "pet_menu_wave", onWave)
                )
                PetMenuCategory.GAMES -> listOf(
                    PetMenuActionItem("🧠", "Memory", "pet_menu_game_memory") { onStartMiniGame(com.example.companion.games.MiniGameKind.MEMORY_GRID) },
                    PetMenuActionItem("❌", "TicTacToe", "pet_menu_game_ttt") { onStartMiniGame(com.example.companion.games.MiniGameKind.TIC_TAC_TOE) },
                    PetMenuActionItem("🐾", "Pet Run", "pet_menu_game_runner") { onStartMiniGame(com.example.companion.games.MiniGameKind.PET_RUNNER) },
                    PetMenuActionItem("🐦", "Flappy", "pet_menu_game_flappy") { onStartMiniGame(com.example.companion.games.MiniGameKind.FLAPPY_PET) }
                )
                PetMenuCategory.MUSIC -> emptyList()
                PetMenuCategory.CARE -> buildList {
                    add(PetMenuActionItem(labels.treatEmoji, L.pets.common.treat, "pet_menu_treat", onTreat))
                    add(PetMenuActionItem("😴", L.components.floatingMascot.nap, "pet_menu_nap", onNap))
                    if (activeMessCount > 0) {
                        add(PetMenuActionItem("🧼", "Clean ($activeMessCount)", "pet_menu_clean_mess", onCleanMess))
                    } else {
                        add(PetMenuActionItem("✨", "Groom", "pet_menu_groom", onGroom))
                    }
                    add(PetMenuActionItem("🙆", "Stretch", "pet_menu_stretch", onStretch))
                    add(PetMenuActionItem("💧", "Water", "pet_menu_water", onLogWater))
                    if (activeMessCount > 0) {
                        add(PetMenuActionItem("✨", "Groom", "pet_menu_groom", onGroom))
                    }
                }
                PetMenuCategory.TOOLS -> buildList {
                    val focLabel = when {
                        focusActive && focusPaused -> "▶ ${formatClockMmSs(focusRemainingSec)}"
                        focusActive -> "⏸ ${formatClockMmSs(focusRemainingSec)}"
                        else -> "Focus"
                    }
                    add(PetMenuActionItem("🍅", focLabel, "pet_menu_focus", onToggleFocus))
                    if (focusActive) {
                        add(PetMenuActionItem("⏹", "End", "pet_menu_focus_stop", onStopFocus))
                    }
                    val swLabel = when {
                        stopwatchRunning -> "⏸ ${formatClockMmSs(stopwatchElapsedSec)}"
                        stopwatchElapsedSec > 0 -> "▶ ${formatClockMmSs(stopwatchElapsedSec)}"
                        else -> "Watch"
                    }
                    add(PetMenuActionItem("⏱️", swLabel, "pet_menu_stopwatch", onToggleStopwatch))
                    if (stopwatchRunning) {
                        add(PetMenuActionItem("🏁", "Lap", "pet_menu_sw_lap", onLapStopwatch))
                    } else if (stopwatchElapsedSec > 0) {
                        add(PetMenuActionItem("↺", "Reset", "pet_menu_sw_reset", onResetStopwatch))
                    }
                    val cdLabel = when {
                        countdownRunning -> "⏸ ${formatClockMmSs(countdownRemainingSec)}"
                        countdownPaused -> "▶ ${formatClockMmSs(countdownRemainingSec)}"
                        else -> formatShortPreset(countdownDefaultSec)
                    }
                    add(PetMenuActionItem("⏳", cdLabel, "pet_menu_timer", onToggleCountdown))
                    if (countdownRunning || countdownPaused) {
                        add(PetMenuActionItem("⏹", "Clear", "pet_menu_cd_reset", onResetCountdown))
                    }
                    if (!quickToolsEnabled) {
                        add(PetMenuActionItem("⚙️", "Tools", "pet_menu_tools_settings", onSettings))
                    }
                    add(PetMenuActionItem("📝", "Note", "pet_menu_note") {
                        onMenuInteraction()
                        scratchpadOpen = true
                    })
                    add(PetMenuActionItem("📋", "Clip", "pet_menu_clipboard", onGrabClipboard))
                }
                PetMenuCategory.BUDDY -> listOf(
                    PetMenuActionItem("🏁", "Race", "pet_menu_buddy_race") { onTriggerBuddy(com.example.companion.buddy.BuddyInteractionType.RACING) },
                    PetMenuActionItem("⚽", "Football", "pet_menu_buddy_football") { onTriggerBuddy(com.example.companion.buddy.BuddyInteractionType.PLAYING_FOOTBALL) },
                    PetMenuActionItem("🪢", "Pull Rope", "pet_menu_buddy_rope") { onTriggerBuddy(com.example.companion.buddy.BuddyInteractionType.TUG_OF_WAR) },
                    PetMenuActionItem("💃", "Dance", "pet_menu_buddy_dance") { onTriggerBuddy(com.example.companion.buddy.BuddyInteractionType.DANCING_TOGETHER) },
                    PetMenuActionItem("🧶", "Yarn", "pet_menu_buddy_yarn") { onTriggerBuddy(com.example.companion.buddy.BuddyInteractionType.PLAYING_YARN) },
                    PetMenuActionItem("🏃", "Tag", "pet_menu_buddy_tag") { onTriggerBuddy(com.example.companion.buddy.BuddyInteractionType.PLAYING_CHASE) },
                    PetMenuActionItem("💥", "Wrestle", "pet_menu_buddy_fight") { onTriggerBuddy(com.example.companion.buddy.BuddyInteractionType.PLAY_FIGHTING) },
                    PetMenuActionItem("💖", "High-5", "pet_menu_buddy_love") { onTriggerBuddy(com.example.companion.buddy.BuddyInteractionType.LOVING_HIGH_FIVE) },
                    PetMenuActionItem("🍪", "Snack", "pet_menu_buddy_treat") { onTriggerBuddy(com.example.companion.buddy.BuddyInteractionType.SHARING_TREAT) }
                )
                PetMenuCategory.CHAOS -> listOf(
                    PetMenuActionItem("🌪️", "Tornado", "pet_menu_chaos_tornado") { onTriggerChaos(com.example.companion.chaos.ChaosPowerKind.TORNADO) },
                    PetMenuActionItem("🦖", "Giant", "pet_menu_chaos_giant") { onTriggerChaos(com.example.companion.chaos.ChaosPowerKind.GIANT) },
                    PetMenuActionItem("🔬", "Tiny", "pet_menu_chaos_tiny") { onTriggerChaos(com.example.companion.chaos.ChaosPowerKind.TINY) },
                    PetMenuActionItem("💥", "Quake", "pet_menu_chaos_quake") { onTriggerChaos(com.example.companion.chaos.ChaosPowerKind.EARTHQUAKE) },
                    PetMenuActionItem("👾", "Arcade", "pet_menu_chaos_arcade") { onTriggerChaos(com.example.companion.chaos.ChaosPowerKind.ARCADE_WAVE) },
                    PetMenuActionItem("🫧", "Bubble", "pet_menu_chaos_bubble") { onTriggerChaos(com.example.companion.chaos.ChaosPowerKind.BUBBLE_TRAP) },
                    PetMenuActionItem("🌀", "Magnet", "pet_menu_chaos_magnet") { onTriggerChaos(com.example.companion.chaos.ChaosPowerKind.GRAVITY_MAGNET) },
                    PetMenuActionItem("🦘", "Parkour", "pet_menu_chaos_parkour") { onTriggerChaos(com.example.companion.chaos.ChaosPowerKind.PARKOUR_PORTALS) },
                    PetMenuActionItem("⚡", "Aura", "pet_menu_chaos_aura") { onTriggerChaos(com.example.companion.chaos.ChaosPowerKind.SUPER_AURA) }
                )
                PetMenuCategory.SYSTEM -> listOf(
                    PetMenuActionItem(
                        "🎬",
                        if (videoMode) "Exit Video" else "Video",
                        "pet_menu_video_mode",
                        onToggleVideoMode
                    ),
                    PetMenuActionItem(
                        if (positionLocked) "🔓" else "🔒",
                        if (positionLocked) "Unlock" else "Lock",
                        "pet_menu_lock",
                        onToggleLock
                    ),
                    PetMenuActionItem("⚙️", L.common.settings, "pet_menu_settings", onSettings),
                    PetMenuActionItem("🔋", "Battery", "pet_menu_sys_battery", onOpenSystemBattery),
                    PetMenuActionItem("👋", L.common.hide, "pet_menu_hide", onHide)
                )
            }

            items.chunked(3).forEach { rowItems ->
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    rowItems.forEach { act ->
                        MascotMenuChip(act.emoji, act.label, act.tag, act.onClick)
                    }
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
    onOpenApp: (String) -> Unit,
    onCopyOtp: (String, String) -> Unit = { _, _ -> }
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val haptic = LocalHapticFeedback.current
    var copiedOtp by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copiedOtp) {
        if (copiedOtp != null) {
            kotlinx.coroutines.delay(1800L)
            copiedOtp = null
        }
    }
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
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
                val otp = item.otpCode
                if (!otp.isNullOrBlank()) {
                    val isCopied = copiedOtp == otp
                    val otpShape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .clip(otpShape)
                            .background(if (isCopied) Color(0xFF2E7D32) else Color(0xFFEDE7F6))
                            .border(1.2.dp, if (isCopied) Color(0xFF1B5E20) else MascotInk, otpShape)
                            .testTag("pending_notif_otp_${item.packageName}")
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                copiedOtp = otp
                                onCopyOtp(item.packageName, otp)
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isCopied) "✓ Copied!" else "🔑 $otp 📋",
                            color = if (isCopied) Color.White else MascotText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * Tiny floating music-only micro-controls (Play/Pause & Next) shown beside the pet while music plays.
 */
@Composable
internal fun MusicMicroControlsPill(
    isPlaying: Boolean,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .shadow(6.dp, shape)
            .background(Color.White.copy(alpha = 0.96f), shape)
            .border(1.3.dp, MascotInk, shape)
            .padding(horizontal = 5.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFFEDE7F6))
                .testTag("music_micro_play_pause")
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTogglePlayPause()
                },
            contentAlignment = Alignment.Center
        ) {
            Text(if (isPlaying) "⏸" else "▶", fontSize = 13.sp, color = MascotText)
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFFEDE7F6))
                .testTag("music_micro_next")
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onNext()
                },
            contentAlignment = Alignment.Center
        ) {
            Text("⏭", fontSize = 13.sp, color = MascotText)
        }
    }
}

/**
 * Premium Local Music Browser flipped open from Pet Menu -> Music.
 * Features live search bar, instant tap-to-play, and active playback controls.
 */
@Composable
private fun FloatingMusicBrowserCard(
    state: com.example.companion.music.LocalMusicState,
    onPlayTrack: (com.example.companion.music.LocalMusicTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit,
    onOpenPermission: () -> Unit,
    onBack: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(state.tracks, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) state.tracks
        else state.tracks.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)
        }
    }

    val cardShape = RoundedCornerShape(22.dp)
    val surfaceBg = Color(0xFFFAF7FF)
    val headerBg = Color(0xFFEDE2FF)

    Column(
        modifier = Modifier
            .widthIn(min = 274.dp, max = 312.dp)
            .shadow(12.dp, cardShape)
            .background(surfaceBg, cardShape)
            .border(1.6.dp, MascotInk, cardShape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(headerBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .border(1.dp, MascotInk.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .testTag("music_browser_back")
                        .clickable(onClick = onBack)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("← Back", color = MascotText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Text("🎵 Local Music", color = MascotText, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
            }
            Text(
                text = "${filtered.size}",
                color = MascotText.copy(alpha = 0.6f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Search Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White)
                .border(1.2.dp, MascotInk.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            if (query.isEmpty()) {
                Text(
                    text = "🔍 Search songs or artists…",
                    color = MascotText.copy(alpha = 0.45f),
                    fontSize = 12.sp
                )
            }
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = MascotText,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("music_browser_search")
            )
        }

        // Now Playing Mini-Bar
        val cur = state.currentTrack
        if (cur != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1F1635))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(cur.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(cur.artist, color = Color(0xFFD1C4E9), fontSize = 10.5.sp, maxLines = 1)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF7C4DFF))
                        .clickable(onClick = onTogglePlayPause)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(if (state.isPlaying) "⏸" else "▶", color = Color.White, fontSize = 12.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF4527A0))
                        .clickable(onClick = onNext)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("⏭", color = Color.White, fontSize = 12.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFFF5252))
                        .clickable(onClick = onStop)
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text("⏹", color = Color.White, fontSize = 11.sp)
                }
            }
        }

        // Track List / Permission Prompt
        when {
            !state.hasPermission -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White)
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Allow Audio / Storage access to scan local songs.",
                        color = MascotText,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(MascotInk)
                            .clickable(onClick = onOpenPermission)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Open Permissions", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            state.loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Scanning local music… 🎶", color = MascotText.copy(alpha = 0.7f), fontSize = 12.sp)
                }
            }
            filtered.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No matching songs found.", color = MascotText.copy(alpha = 0.6f), fontSize = 12.sp)
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 210.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filtered, key = { it.id }) { track ->
                        val active = cur?.id == track.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) Color(0xFFEDE7F6) else Color.White)
                                .border(
                                    1.dp,
                                    if (active) MascotInk else MascotInk.copy(alpha = 0.16f),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { onPlayTrack(track) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(if (active && state.isPlaying) "🔊" else "🎵", fontSize = 14.sp)
                            Column(Modifier.weight(1f)) {
                                Text(track.title, color = MascotText, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(track.artist, color = MascotText.copy(alpha = 0.6f), fontSize = 10.5.sp, maxLines = 1)
                            }
                            Text(
                                text = formatClockMmSs((track.durationMs / 1000L).toInt()),
                                color = MascotText.copy(alpha = 0.55f),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Premium Floating Scratchpad / Quick-Note card flipped open from Pet Menu -> Tools -> Note.
 * Supports typing over any app, 1-tap Copy, 1-tap Share, Clear, and persistent auto-save.
 */
@Composable
private fun FloatingScratchpadCard(
    noteText: String,
    onNoteChange: (String) -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1400L)
            copied = false
        }
    }
    val cardShape = RoundedCornerShape(22.dp)
    val surfaceBg = Color(0xFFFFFCF6)
    val headerBg = Color(0xFFF3ECFF)
    val editorBg = Color(0xFFFFFFFF)

    Column(
        modifier = Modifier
            .widthIn(min = 264.dp, max = 304.dp)
            .shadow(12.dp, cardShape)
            .background(surfaceBg, cardShape)
            .border(1.6.dp, MascotInk, cardShape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(headerBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .border(1.dp, MascotInk.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .testTag("scratchpad_back")
                        .clickable(onClick = onBack)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("← Back", color = MascotText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "📝 Scratchpad",
                    color = MascotText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Text(
                text = "${noteText.length}",
                color = MascotText.copy(alpha = 0.55f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // Notepad editor box
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 104.dp, max = 164.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(editorBg)
                .border(1.2.dp, MascotInk.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                .padding(10.dp)
        ) {
            if (noteText.isEmpty()) {
                Text(
                    text = "Jot a phone number, grocery item, link, or quick thought…",
                    color = MascotText.copy(alpha = 0.42f),
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp
                )
            }
            BasicTextField(
                value = noteText,
                onValueChange = onNoteChange,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = MascotText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("scratchpad_input")
            )
        }

        // Action pills: Copy, Share, Clear
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ScratchpadActionPill(
                label = if (copied) "✓ Copied" else "📋 Copy",
                bg = if (copied) Color(0xFF2E7D32) else MascotInk,
                fg = Color.White,
                tag = "scratchpad_copy",
                modifier = Modifier.weight(1f),
                enabled = noteText.isNotEmpty()
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                copied = true
                onCopy()
            }
            ScratchpadActionPill(
                label = "↗ Share",
                bg = Color(0xFFEDE7F6),
                fg = MascotText,
                tag = "scratchpad_share",
                modifier = Modifier.weight(1f),
                enabled = noteText.isNotEmpty()
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onShare()
            }
            ScratchpadActionPill(
                label = "🗑",
                bg = Color(0xFFFFEBEE),
                fg = Color(0xFFC62828),
                tag = "scratchpad_clear",
                modifier = Modifier.width(42.dp),
                enabled = noteText.isNotEmpty()
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClear()
            }
        }
    }
}

@Composable
private fun ScratchpadActionPill(
    label: String,
    bg: Color,
    fg: Color,
    tag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg.copy(alpha = if (enabled) 1f else 0.45f))
            .border(1.dp, MascotInk.copy(alpha = if (enabled) 0.45f else 0.2f), shape)
            .testTag(tag)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * Compact floating quick-paste pill held beside the pet when a link, phone number, email,
 * address, or text snippet is copied.
 */
@Composable
internal fun ClipboardFloatingPill(
    item: com.example.companion.tools.ClipboardBasketItem,
    onPrimaryAction: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var justCopied by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(justCopied) {
        if (justCopied) {
            kotlinx.coroutines.delay(1400L)
            justCopied = false
        }
    }
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .shadow(6.dp, shape)
            .background(Color.White.copy(alpha = 0.97f), shape)
            .border(1.4.dp, MascotInk, shape)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(item.kind.emoji, fontSize = 14.sp)
        Text(
            text = item.preview,
            color = MascotText,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.widthIn(max = 128.dp)
        )
        val actLabel = item.kind.actionLabel
        if (actLabel != null) {
            val actShape = RoundedCornerShape(10.dp)
            Box(
                modifier = Modifier
                    .clip(actShape)
                    .background(Color(0xFFEDE7F6))
                    .border(1.dp, MascotInk, actShape)
                    .testTag("clip_pill_action")
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPrimaryAction()
                    }
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Text(actLabel, color = MascotText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        val copyShape = RoundedCornerShape(10.dp)
        Box(
            modifier = Modifier
                .clip(copyShape)
                .background(if (justCopied) Color(0xFF2E7D32) else MascotInk)
                .testTag("clip_pill_copy")
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    justCopied = true
                    onCopy()
                }
                .padding(horizontal = 7.dp, vertical = 4.dp)
        ) {
            Text(
                text = if (justCopied) "✓" else "📋",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .testTag("clip_pill_dismiss")
                .clickable(onClick = onDismiss)
                .padding(horizontal = 4.dp, vertical = 4.dp)
        ) {
            Text("✕", color = MascotText.copy(alpha = 0.65f), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
        }
    }
}
