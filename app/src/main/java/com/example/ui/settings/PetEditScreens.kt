/*
 * Original source from AntiGem (https://github.com/antigem/antigem) — PetsSettingsScreen.kt (PetEditScreen & PackEditScreen)
 * Copyright (C) AntiGem Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * Adapted for standalone AntiGem Pet Companion.
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PetPreferences
import com.example.pet.L
import com.example.pet.PetKind
import com.example.pet.PetLook
import com.example.pet.PetPreview
import com.example.pet.PetSettings
import com.example.pet.pack.PackLook
import com.example.pet.pack.PetPacks
import com.example.pet.rememberPetPreviewController
import com.example.service.PetOverlayService
import com.example.service.PetTileService
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Customizing one built-in drawn pet: quilted lavender preview stage, Try it chips,
 * stitched color swatches, pet-specific option (Kitsu tails, Frost axe, Mochi bell),
 * nickname, and Reset look.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PetEditScreen(
    kind: PetKind,
    onRequestOverlayPermission: () -> Unit
) {
    val context = LocalContext.current
    val settings by PetPreferences.settings.collectAsState()
    val overlayActive by PetPreferences.overlayActive.collectAsState()
    val look = settings.look(kind)
    val selected = settings.kind == kind
    val ctl = rememberPetPreviewController()

    var nameText by remember(kind) { mutableStateOf(look.nickname) }
    var lastTried by remember(kind) { mutableStateOf<String?>(null) }
    LaunchedEffect(look.nickname) { if (look.nickname != nameText) nameText = look.nickname }

    fun update(change: (PetSettings) -> PetSettings) {
        PetPreferences.updateSettings(change(PetPreferences.settings.value))
    }

    fun updateLook(change: (PetLook) -> PetLook) = update { it.withLook(kind, change(it.look(kind))) }

    fun useThisPet() {
        update { it.copy(kind = kind) }
        if (Settings.canDrawOverlays(context)) {
            if (!overlayActive) {
                PetPreferences.setOverlayActive(true)
                PetOverlayService.start(context)
            }
            PetTileService.requestUpdate(context)
        } else {
            onRequestOverlayPermission()
        }
    }

    val ink = AppColors.onBackground
    val muted = AppColors.textSecondary

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Clean open stage card (no quilted leather texture or circular clip) so all pet animations, effects, and bubbles stay fully visible
            StitchedCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 24.dp,
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 28.dp, bottom = 20.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        PetPreview(
                            kind = kind,
                            look = look,
                            zoom = 1.6f,
                            controller = ctl,
                            haptics = settings.haptics
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    Text(
                        text = "${look.name(kind)} ${kind.emoji}",
                        fontFamily = NunitoFontFamily,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = ink,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = kind.about,
                        fontFamily = JakartaFontFamily,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )

                    Spacer(Modifier.height(14.dp))

                    if (selected && overlayActive) {
                        StageInUsePill(text = L.pets.settings.isYourPet(look.name(kind)))
                    } else {
                        TactilePillButton(
                            onClick = ::useThisPet,
                            tone = PillTone.Lavender,
                            stitched = true,
                            minHeight = 42.dp,
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("edit_use_pet_button")
                        ) {
                            Text(
                                text = L.pets.settings.useName(look.name(kind)),
                                fontFamily = NunitoFontFamily,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.lavenderInk
                            )
                        }
                    }
                }
            }

            // Try it
            PetSettingsCard(title = L.pets.settings.tryIt) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val actions = listOf(
                        "hi" to "👋 ${L.pets.settings.tryHi}",
                        "tap" to "👆 ${L.pets.settings.tryTap}",
                        "dance" to "💃 ${L.components.floatingMascot.dance}",
                        "special" to "${kind.specialEmoji} ${kind.specialLabel(look)}",
                        "treat" to "${kind.treatEmoji} ${L.pets.common.treat}",
                        "spin" to "🌀 ${L.pets.settings.trySpin}",
                        "dizzy" to "💫 ${L.pets.settings.tryDizzy}",
                        "angry" to "😠 ${L.pets.settings.tryAngry}",
                        "nap" to "😴 ${L.components.floatingMascot.nap}"
                    )
                    actions.forEach { (key, label) ->
                        StitchedChoiceChip(
                            label = label,
                            selected = lastTried == key,
                            onClick = {
                                lastTried = key
                                when (key) {
                                    "hi" -> ctl.wave()
                                    "tap" -> ctl.tap()
                                    "dance" -> ctl.dance()
                                    "special" -> ctl.special()
                                    "treat" -> ctl.treat()
                                    "spin" -> ctl.spin()
                                    "dizzy" -> ctl.dizzy()
                                    "angry" -> ctl.angry()
                                    "nap" -> ctl.nap()
                                }
                            }
                        )
                    }
                }
            }

            // Colors
            PetSettingsCard(title = L.pets.settings.colors) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    kind.lookNames.forEachIndexed { idx, label ->
                        val active = look.palette == idx
                        val swatchShape = RoundedCornerShape(16.dp)
                        val bgTop = if (active) AppColors.lavenderTop else Color(0xFFFCF8F0)
                        val bgBot = if (active) AppColors.lavenderBottom else Color(0xFFF3EBDC)
                        val borderCol = if (active) AppColors.lavenderBorder else AppColors.border
                        val stitchCol = AppColors.lavenderStitch

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .shadow(
                                    elevation = if (active) 3.dp else 1.5.dp,
                                    shape = swatchShape,
                                    spotColor = AppColors.shadowWarm
                                )
                                .clip(swatchShape)
                                .background(Brush.verticalGradient(listOf(bgTop, bgBot)))
                                .drawBehind {
                                    if (active) {
                                        drawInsetStitch(
                                            insetPx = 3.2.dp.toPx(),
                                            cornerRadiusPx = 16.dp.toPx(),
                                            color = stitchCol.copy(alpha = 0.85f),
                                            strokeWidthPx = 0.9.dp.toPx(),
                                            dashPx = 3.5.dp.toPx(),
                                            gapPx = 2.5.dp.toPx()
                                        )
                                    }
                                }
                                .border(1.2.dp, borderCol, swatchShape)
                                .testTag("palette_${kind.id}_$idx")
                                .clickable { updateLook { it.copy(palette = idx) } }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            PetPreview(
                                kind = kind,
                                look = look.copy(palette = idx),
                                zoom = 0.66f,
                                interactive = false,
                                showBubble = false,
                                live = false
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = label,
                                fontFamily = NunitoFontFamily,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (active) AppColors.lavenderInk else ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Pet-specific option (Kitsu tails, Frost axe, Mochi bell)
            kind.optionLabel?.let { optTitle ->
                val curOpt = look.option(kind)
                PetSettingsCard(title = optTitle) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        kind.optionValues.forEachIndexed { idx, label ->
                            StitchedChoiceChip(
                                label = label,
                                selected = curOpt == idx,
                                onClick = { updateLook { it.copy(option = idx) } },
                                modifier = Modifier.testTag("option_${kind.id}_$idx")
                            )
                        }
                    }
                }
            }

            // Name
            PetSettingsCard(title = L.common.name) {
                QuiltedTextField(
                    value = nameText,
                    onValueChange = { v ->
                        val cleaned = v.take(20)
                        nameText = cleaned
                        updateLook { it.copy(nickname = cleaned) }
                    },
                    placeholder = L.pets.settings.nicknameHint(kind.displayName),
                    modifier = Modifier.fillMaxWidth().testTag("pet_nickname_input")
                )
            }

            // Reset look
            if (look != PetLook()) {
                StitchedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pet_reset_look_button"),
                    cornerRadius = 18.dp,
                    contentPadding = PaddingValues(vertical = 13.dp, horizontal = 16.dp),
                    onClick = {
                        nameText = ""
                        updateLook { PetLook() }
                    }
                ) {
                    Text(
                        text = L.pets.settings.resetLook,
                        fontFamily = NunitoFontFamily,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = ink,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

/**
 * Customizing one installed Picture Pet pack: quilted lavender preview stage,
 * Try it reactions + all pack animations, name, motion (speed/mirror),
 * colors (hue/saturation/brightness/reset), stats, notes, `.zip` export, and delete.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PackEditScreen(
    packId: String,
    onDeleted: () -> Unit,
    onRequestOverlayPermission: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by PetPreferences.settings.collectAsState()
    val overlayActive by PetPreferences.overlayActive.collectAsState()
    val packsVersion by PetPacks.version.collectAsState()
    val loaded = remember(packId, packsVersion) { PetPacks.load(packId) }
    val info = remember(packId, packsVersion) { PetPacks.info(packId) }

    if (loaded == null || info == null) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            StitchedCard {
                Text(
                    text = L.pets.packs.missing,
                    fontFamily = JakartaFontFamily,
                    fontSize = 14.sp,
                    color = AppColors.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        return
    }

    val look = settings.packLook(packId)
    val selected = settings.kind == PetKind.PACK && settings.packId == packId
    val ctl = rememberPetPreviewController()
    var confirmDelete by remember { mutableStateOf(false) }
    var lastTried by remember(packId) { mutableStateOf<String?>(null) }
    var nameText by remember(packId) { mutableStateOf(look.nickname) }
    LaunchedEffect(look.nickname) { if (look.nickname != nameText) nameText = look.nickname }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        PetPacks.exportZip(packId, out)
                    } ?: error("Could not open file")
                }
            }
            val msg = if (res.isSuccess) L.pets.packs.exportDone else res.exceptionOrNull()?.message ?: "Export failed"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun update(change: (PetSettings) -> PetSettings) {
        PetPreferences.updateSettings(change(PetPreferences.settings.value))
    }

    fun updateLook(change: (PackLook) -> PackLook) = update { it.withPackLook(packId, change(it.packLook(packId))) }

    fun useThisPack() {
        update { it.withPack(packId) }
        if (Settings.canDrawOverlays(context)) {
            if (!overlayActive) {
                PetPreferences.setOverlayActive(true)
                PetOverlayService.start(context)
            }
            PetTileService.requestUpdate(context)
        } else {
            onRequestOverlayPermission()
        }
    }

    val m = loaded.manifest
    val ink = AppColors.onBackground
    val muted = AppColors.textSecondary
    val shownName = look.nickname.trim().ifEmpty { info.name }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Clean open stage card (no quilted leather texture or circular clip) so all pack animations, effects, and bubbles stay fully visible
            StitchedCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 24.dp,
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 28.dp, bottom = 20.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        PetPreview(
                            kind = PetKind.PACK,
                            packId = packId,
                            packLook = look,
                            workAnim = settings.workAnim,
                            zoom = 1.6f,
                            controller = ctl,
                            haptics = settings.haptics
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    Text(
                        text = (shownName + " " + info.emoji).trim(),
                        fontFamily = NunitoFontFamily,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = ink,
                        textAlign = TextAlign.Center
                    )
                    if (info.author.isNotBlank()) {
                        Text(
                            text = L.pets.packs.by(info.author),
                            fontFamily = JakartaFontFamily,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = muted
                        )
                    }
                    if (info.about.isNotBlank()) {
                        Text(
                            text = info.about,
                            fontFamily = JakartaFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = muted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 4.dp, start = 8.dp, end = 8.dp)
                        )
                    }

                    Spacer(Modifier.height(14.dp))

                    if (selected && overlayActive) {
                        StageInUsePill(text = L.pets.settings.isYourPet(shownName))
                    } else {
                        TactilePillButton(
                            onClick = ::useThisPack,
                            tone = PillTone.Lavender,
                            stitched = true,
                            minHeight = 42.dp,
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("pack_use_button")
                        ) {
                            Text(
                                text = L.pets.settings.useName(shownName),
                                fontFamily = NunitoFontFamily,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.lavenderInk
                            )
                        }
                    }
                }
            }

            // Try it: reactions + all pack animations
            PetSettingsCard(title = L.pets.settings.tryIt) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val reactions = listOf(
                        "tap_left" to "👈 ${L.pets.packs.tapLeft}",
                        "tap_right" to "👉 ${L.pets.packs.tapRight}",
                        "tickle" to "🪶 ${L.pets.packs.tickle}",
                        "special" to "✨ ${L.pets.packs.special}",
                        "dance" to "💃 ${L.components.floatingMascot.dance}",
                        "treat" to "${m.ext.treat} ${L.pets.common.treat}",
                        "angry" to "😠 ${L.pets.settings.tryAngry}",
                        "nap" to "😴 ${L.components.floatingMascot.nap}"
                    )
                    reactions.forEach { (key, label) ->
                        StitchedChoiceChip(
                            label = label,
                            selected = lastTried == key,
                            onClick = {
                                lastTried = key
                                when (key) {
                                    "tap_left" -> ctl.tapSide(-1)
                                    "tap_right" -> ctl.tapSide(1)
                                    "tickle" -> ctl.play("tickle", 4000L)
                                    "special" -> ctl.special()
                                    "dance" -> ctl.dance()
                                    "treat" -> ctl.treat()
                                    "angry" -> ctl.angry()
                                    "nap" -> ctl.nap()
                                }
                            }
                        )
                    }
                }
                val animNames = remember(m) { m.animations.keys.sorted() }
                if (animNames.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = L.pets.packs.tryAnimations,
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = ink
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        animNames.forEach { animName ->
                            val label = animName.replace('_', ' ').replace('-', ' ')
                                .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                            val key = "anim_$animName"
                            StitchedChoiceChip(
                                label = label,
                                selected = lastTried == key,
                                onClick = {
                                    lastTried = key
                                    ctl.play(animName, 5000L)
                                }
                            )
                        }
                    }
                }
            }

            // Name
            PetSettingsCard(title = L.common.name) {
                QuiltedTextField(
                    value = nameText,
                    onValueChange = { v ->
                        val cleaned = v.take(24)
                        nameText = cleaned
                        updateLook { it.copy(nickname = cleaned) }
                    },
                    placeholder = L.pets.settings.nicknameHint(info.name),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Motion
            PetSettingsCard(title = L.pets.packs.motion) {
                RecessedSubCard(Modifier.fillMaxWidth()) {
                    PetSliderRow(
                        label = L.pets.packs.speed,
                        valueText = "${"%.2f".format(look.speed)}×",
                        value = look.speed,
                        range = 0.5f..2.0f,
                        steps = 14,
                        onValueChange = { v -> updateLook { it.copy(speed = (v * 10f).roundToInt() / 10f) } }
                    )
                }
                Spacer(Modifier.height(10.dp))
                PetSwitchRow(
                    title = L.pets.packs.mirror,
                    subtitle = null,
                    checked = look.mirror,
                    onCheckedChange = { v -> updateLook { it.copy(mirror = v) } }
                )
            }

            // Colors
            PetSettingsCard(title = L.pets.settings.colors) {
                RecessedSubCard(Modifier.fillMaxWidth()) {
                    PetSliderRow(
                        label = L.pets.packs.hue,
                        valueText = if (look.hue.roundToInt() == 0) L.pets.packs.original else "${look.hue.roundToInt()}°",
                        value = look.hue,
                        range = -180f..180f,
                        onValueChange = { v -> updateLook { it.copy(hue = v.roundToInt().toFloat()) } }
                    )
                    Spacer(Modifier.height(8.dp))
                    PetSliderRow(
                        label = L.pets.packs.saturation,
                        valueText = "${(look.sat * 100).roundToInt()}%",
                        value = look.sat,
                        range = 0f..2f,
                        onValueChange = { v -> updateLook { it.copy(sat = (v * 20f).roundToInt() / 20f) } }
                    )
                    Spacer(Modifier.height(8.dp))
                    PetSliderRow(
                        label = L.pets.packs.brightness,
                        valueText = "${if (look.bright >= 0f) "+" else ""}${(look.bright * 100).roundToInt()}%",
                        value = look.bright,
                        range = -0.5f..0.5f,
                        onValueChange = { v -> updateLook { it.copy(bright = (v * 20f).roundToInt() / 20f) } }
                    )
                }
                if (look.customColor) {
                    Spacer(Modifier.height(10.dp))
                    TactilePillButton(
                        onClick = { updateLook { it.copy(hue = 0f, sat = 1f, bright = 0f) } },
                        tone = PillTone.Cream,
                        minHeight = 38.dp
                    ) {
                        Text(
                            text = L.pets.packs.resetColor,
                            fontFamily = NunitoFontFamily,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = ink
                        )
                    }
                }
            }

            // Pack info & Export / Delete
            val mb = "%.1f".format(info.bakedBytes / 1048576.0)
            val styleLabel = if (m.pixelArt) L.pets.packs.pixelArt else L.pets.packs.smoothArt
            PetSettingsCard(title = L.pets.packs.source) {
                RecessedSubCard(Modifier.fillMaxWidth()) {
                    Text(
                        text = L.pets.packs.statsLine(info.animations, info.frames, mb),
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.5.sp,
                        color = muted
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = L.pets.packs.statsLine2(info.cells, styleLabel),
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.5.sp,
                        color = muted
                    )
                    if (info.warnings.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${L.pets.packs.notes}: ${L.pets.packs.notesCount(info.warnings.size)}",
                            fontFamily = JakartaFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppColors.warning
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TactilePillButton(
                        onClick = { exportLauncher.launch("${info.id}.zip") },
                        tone = PillTone.Cream,
                        minHeight = 44.dp,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = L.pets.packs.export,
                            fontFamily = NunitoFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = ink
                        )
                    }
                    TactilePillButton(
                        onClick = { confirmDelete = true },
                        tone = PillTone.Danger,
                        minHeight = 44.dp,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = null,
                            tint = AppColors.danger,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = L.pets.packs.delete,
                            fontFamily = NunitoFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.danger
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = AppColors.card,
            titleContentColor = ink,
            textContentColor = muted,
            title = {
                Text(
                    text = L.pets.packs.deleteConfirm(info.name),
                    fontFamily = NunitoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = ink
                )
            },
            text = {
                Text(
                    text = L.pets.packs.deleteSub,
                    fontFamily = JakartaFontFamily,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    color = muted
                )
            },
            confirmButton = {
                TactilePillButton(
                    onClick = {
                        confirmDelete = false
                        scope.launch {
                            PetPacks.delete(packId)
                            val cur = PetPreferences.settings.value
                            if (cur.kind == PetKind.PACK && cur.packId == packId) {
                                PetPreferences.updateSettings(cur.copy(kind = PetKind.GEMMY))
                            }
                            onDeleted()
                        }
                    },
                    tone = PillTone.Danger
                ) {
                    Text(
                        text = L.pets.packs.delete,
                        fontFamily = NunitoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.danger
                    )
                }
            },
            dismissButton = {
                TactilePillButton(
                    onClick = { confirmDelete = false },
                    tone = PillTone.Cream
                ) {
                    Text(
                        text = L.common.cancel,
                        fontFamily = NunitoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = ink
                    )
                }
            }
        )
    }
}

@Composable
private fun StageInUsePill(text: String) {
    val pillShape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .shadow(2.dp, pillShape, spotColor = AppColors.shadowWarm)
            .clip(pillShape)
            .background(Brush.verticalGradient(listOf(Color(0xFFF6F2FC), Color(0xFFE6DCF6))))
            .border(1.1.dp, AppColors.lavenderBorder, pillShape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.Check,
            contentDescription = null,
            tint = AppColors.lavenderInk,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = text,
            fontFamily = NunitoFontFamily,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.lavenderInk
        )
    }
}

@Composable
internal fun QuiltedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    supportingText: @Composable (() -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        isError = isError,
        supportingText = supportingText,
        textStyle = TextStyle(
            fontFamily = JakartaFontFamily,
            fontSize = 14.5.sp,
            color = AppColors.onBackground
        ),
        placeholder = {
            Text(
                text = placeholder,
                fontFamily = JakartaFontFamily,
                fontSize = 14.sp,
                color = AppColors.textMuted
            )
        },
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color(0xFFFFFDF8),
            unfocusedContainerColor = Color(0xFFF6EFE2),
            focusedBorderColor = AppColors.lavenderBorder,
            unfocusedBorderColor = AppColors.border,
            errorBorderColor = AppColors.danger,
            cursorColor = AppColors.primary,
            focusedTextColor = AppColors.onBackground,
            unfocusedTextColor = AppColors.onBackground
        ),
        modifier = modifier
    )
}
