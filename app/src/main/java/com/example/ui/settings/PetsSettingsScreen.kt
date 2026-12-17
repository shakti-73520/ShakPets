/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 *
 * Tactile quilted two-tab Pets Settings screen (Pets & Store / Size & Settings).
 * Preserves 100% of original AntiGem Pets features without destroying the active pet session.
 */
package com.example.ui.settings

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.PetPreferences
import com.example.pet.L
import com.example.pet.PetKind
import com.example.pet.PetLook
import com.example.pet.PetPower
import com.example.pet.PetPreview
import com.example.pet.PetSettings
import com.example.pet.pack.PackInfo
import com.example.pet.pack.PackPower
import com.example.pet.pack.PetPacks
import com.example.pet.pack.PetStore
import com.example.service.PetOverlayService
import com.example.service.PetTileService
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun PetsSettingsScreen(
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestAddTile: () -> Unit,
    onEditPet: (PetKind) -> Unit,
    onEditPack: (String) -> Unit,
    onOpenStore: () -> Unit,
    onOpenPermissions: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val settings by PetPreferences.settings.collectAsState()
    val overlayActive by PetPreferences.overlayActive.collectAsState()
    val serviceRunning by PetOverlayService.isRunning.collectAsState()
    val packs by PetPacks.packs.collectAsState()
    val storeCatalogs by PetStore.catalogs.collectAsState()
    val storeSources by PetStore.sources.collectAsState()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            runCatching {
                PetPacks.importUri(context, uri)
            }.onSuccess { res ->
                importing = false
                Toast.makeText(context, L.pets.packs.imported(res.info.name), Toast.LENGTH_SHORT).show()
                PetPreferences.updateSettings(PetPreferences.settings.value.withPack(res.info.id))
            }.onFailure { err ->
                importing = false
                importError = err.message ?: err.javaClass.simpleName
            }
        }
    }

    val isFloating = (overlayActive || serviceRunning) && hasOverlayPermission
    val updateCount = remember(storeCatalogs, storeSources, packs) {
        PetStore.all(storeCatalogs, storeSources).count { PetStore.stateOf(it, packs) == PetStore.State.UPDATE }
    }

    fun update(change: (PetSettings) -> PetSettings) {
        PetPreferences.updateSettings(change(PetPreferences.settings.value))
    }

    fun toggleFloating(enable: Boolean) {
        if (enable) {
            if (!Settings.canDrawOverlays(context)) {
                onRequestOverlayPermission()
                return
            }
            PetPreferences.setOverlayActive(true)
            PetOverlayService.start(context)
            PetTileService.requestUpdate(context)
        } else {
            PetPreferences.setOverlayActive(false)
            PetOverlayService.stop(context)
            PetTileService.requestUpdate(context)
        }
    }

    fun pickBuiltIn(kind: PetKind) {
        update { it.copy(kind = kind) }
        PetTileService.requestUpdate(context)
    }

    fun pickPack(packId: String) {
        update { it.withPack(packId) }
        PetTileService.requestUpdate(context)
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 820.dp)
                .fillMaxSize()
        ) {
            // Quilted 2-Tab Segmented Bar
            QuiltedSegmentedTabs(
                tabs = listOf(L.pets.settings.tabPetsStore, L.pets.settings.tabSizeSettings),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
                testTagPrefix = "settings_tab",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )

            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "settingsTabSwitch",
                modifier = Modifier.weight(1f)
            ) { tab ->
                if (tab == 0) {
                    PetsAndStoreTab(
                        settings = settings,
                        packs = packs,
                        isFloating = isFloating,
                        hasOverlayPermission = hasOverlayPermission,
                        hasNotificationPermission = hasNotificationPermission,
                        updateCount = updateCount,
                        importing = importing,
                        onToggleFloating = ::toggleFloating,
                        onRequestOverlayPermission = onRequestOverlayPermission,
                        onRequestAddTile = onRequestAddTile,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        onOpenStore = onOpenStore,
                        onPickBuiltIn = ::pickBuiltIn,
                        onEditPet = onEditPet,
                        onPickPack = ::pickPack,
                        onEditPack = onEditPack,
                        onImportPack = {
                            importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        }
                    )
                } else {
                    SizeAndSettingsTab(
                        settings = settings,
                        packs = packs,
                        onOpenPermissions = onOpenPermissions,
                        onUpdate = ::update,
                        onRestoreDefaults = {
                            val cur = PetPreferences.settings.value
                            PetPreferences.updateSettings(PetSettings(looks = cur.looks, packLooks = cur.packLooks))
                        }
                    )
                }
            }
        }
    }

    importError?.let { err ->
        AlertDialog(
            onDismissRequest = { importError = null },
            containerColor = AppColors.card,
            title = {
                Text(
                    L.pets.packs.importFailedTitle,
                    fontFamily = NunitoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
            },
            text = {
                Text(
                    err,
                    fontFamily = JakartaFontFamily,
                    color = AppColors.textSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = { importError = null }) {
                    Text(L.common.ok, color = AppColors.lavenderInk, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

@Composable
private fun PetsAndStoreTab(
    settings: PetSettings,
    packs: List<PackInfo>,
    isFloating: Boolean,
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    updateCount: Int,
    importing: Boolean,
    onToggleFloating: (Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestAddTile: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenStore: () -> Unit,
    onPickBuiltIn: (PetKind) -> Unit,
    onEditPet: (PetKind) -> Unit,
    onPickPack: (String) -> Unit,
    onEditPack: (String) -> Unit,
    onImportPack: () -> Unit
) {
    val activePack = remember(settings.kind, settings.packId, packs) {
        if (settings.kind == PetKind.PACK) packs.firstOrNull { it.id == settings.packId } else null
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wideHero = maxWidth >= 540.dp
        val twoColPets = maxWidth >= 340.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Hero area: Active Pet Quilted Card + Stacked Controls (side-by-side on medium/wide, stacked on compact)
            if (wideHero) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    ActivePetHeroCard(
                        settings = settings,
                        activePack = activePack,
                        onEdit = {
                            if (activePack != null) onEditPack(activePack.id) else onEditPet(settings.kind)
                        },
                        modifier = Modifier.weight(0.41f)
                    )
                    HeroControlsColumn(
                        isFloating = isFloating,
                        hasOverlayPermission = hasOverlayPermission,
                        hasNotificationPermission = hasNotificationPermission,
                        updateCount = updateCount,
                        onToggleFloating = onToggleFloating,
                        onRequestOverlayPermission = onRequestOverlayPermission,
                        onRequestAddTile = onRequestAddTile,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        onOpenStore = onOpenStore,
                        modifier = Modifier.weight(0.59f)
                    )
                }
            } else {
                ActivePetHeroCard(
                    settings = settings,
                    activePack = activePack,
                    onEdit = {
                        if (activePack != null) onEditPack(activePack.id) else onEditPet(settings.kind)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                HeroControlsColumn(
                    isFloating = isFloating,
                    hasOverlayPermission = hasOverlayPermission,
                    hasNotificationPermission = hasNotificationPermission,
                    updateCount = updateCount,
                    onToggleFloating = onToggleFloating,
                    onRequestOverlayPermission = onRequestOverlayPermission,
                    onRequestAddTile = onRequestAddTile,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onOpenStore = onOpenStore,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Choose your pet section
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.padding(top = 2.dp)) {
                    Text(
                        text = L.pets.settings.choose,
                        fontFamily = NunitoFontFamily,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                    Text(
                        text = L.pets.settings.chooseSub,
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = AppColors.textSecondary
                    )
                }

                val builtIn = PetKind.drawn
                val cols = if (twoColPets) 2 else 1
                builtIn.chunked(cols).forEach { rowKinds ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowKinds.forEach { k ->
                            val active = settings.kind == k
                            val look = settings.look(k)
                            BuiltInPetPillCard(
                                kind = k,
                                name = look.name(k),
                                look = look,
                                active = active,
                                haptics = settings.haptics,
                                onSelect = { onPickBuiltIn(k) },
                                onEdit = { onEditPet(k) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (cols == 2 && rowKinds.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            // Picture pets section
            StitchedCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = L.pets.packs.title,
                    fontFamily = NunitoFontFamily,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = L.pets.packs.titleSub,
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = AppColors.textSecondary
                )
                Spacer(Modifier.height(12.dp))

                if (packs.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        packs.forEach { pack ->
                            val active = settings.kind == PetKind.PACK && settings.packId == pack.id
                            PackPillRow(
                                pack = pack,
                                active = active,
                                nickname = settings.packLook(pack.id).nickname,
                                onSelect = { onPickPack(pack.id) },
                                onEdit = { onEditPack(pack.id) }
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                TactilePillButton(
                    onClick = onImportPack,
                    enabled = !importing,
                    tone = PillTone.Cream,
                    minHeight = 46.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_pack_button")
                ) {
                    if (importing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = AppColors.lavenderInk
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = L.pets.packs.importing,
                            fontFamily = NunitoFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.onBackground
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = AppColors.onBackground,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = L.pets.packs.importPack,
                            fontFamily = NunitoFontFamily,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.onBackground
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = L.pets.packs.importSub,
                    fontFamily = JakartaFontFamily,
                    fontSize = 11.5.sp,
                    color = AppColors.textMuted
                )
            }
        }
    }
}

@Composable
private fun ActivePetHeroCard(
    settings: PetSettings,
    activePack: PackInfo?,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val title = if (activePack != null) {
        val nick = settings.packLook(activePack.id).nickname.trim().ifEmpty { activePack.name }
        "$nick ${activePack.emoji}".trim()
    } else {
        val k = settings.kind
        "${settings.look(k).name(k)} ${k.emoji}".trim()
    }
    val subtitle = if (activePack != null) {
        activePack.author.takeIf { it.isNotBlank() }?.let { L.pets.packs.by(it) } ?: L.pets.packs.kindTag
    } else {
        settings.kind.tag
    }

    QuiltedLavenderCard(
        modifier = modifier.testTag("active_pet_hero_card"),
        contentPadding = PaddingValues(16.dp)
    ) {
        TactileIconSquareButton(
            onClick = onEdit,
            size = 34.dp,
            lavender = true,
            testTag = "active_pet_edit_button",
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = "${L.pets.settings.customize} $title",
                tint = AppColors.onBackground,
                modifier = Modifier.size(18.dp)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                fontFamily = NunitoFontFamily,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontFamily = JakartaFontFamily,
                fontSize = 12.5.sp,
                color = AppColors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(14.dp))

            // Recessed circular pearl-lavender medallion hosting the real live interactive PetPreview
            Box(
                modifier = Modifier
                    .size(144.dp)
                    .shadow(4.dp, CircleShape, spotColor = AppColors.shadowWarm)
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(0xFFF3EEFA), Color(0xFFE1D8F1))))
                    .border(2.dp, Color(0xFFC3B5DC), CircleShape)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF0EAF8))))
                    .border(1.2.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (activePack != null) {
                    PetPreview(
                        kind = PetKind.PACK,
                        packId = activePack.id,
                        packLook = settings.packLook(activePack.id),
                        workAnim = settings.workAnim,
                        zoom = 1.15f,
                        interactive = true,
                        showBubble = true,
                        haptics = settings.haptics
                    )
                } else {
                    PetPreview(
                        kind = settings.kind,
                        look = settings.look(settings.kind),
                        zoom = 1.15f,
                        interactive = true,
                        showBubble = true,
                        haptics = settings.haptics
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            TactilePillButton(
                onClick = onEdit,
                tone = PillTone.Lavender,
                minHeight = 36.dp,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = AppColors.lavenderInk,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = L.pets.settings.inUse,
                    fontFamily = NunitoFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.lavenderInk
                )
            }
        }
    }
}

@Composable
private fun HeroControlsColumn(
    isFloating: Boolean,
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    updateCount: Int,
    onToggleFloating: (Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestAddTile: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenStore: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Show a floating pet toggle card
        StitchedCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 18.dp,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = L.pets.settings.showPet,
                        fontFamily = NunitoFontFamily,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                    Text(
                        text = if (!hasOverlayPermission) L.pets.settings.needsOverlay else L.pets.settings.showPetSub,
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = AppColors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TactileSwitch(
                    checked = isFloating,
                    onCheckedChange = onToggleFloating,
                    modifier = Modifier.testTag("toggle_floating_pet_switch")
                )
            }
        }

        // 2. Display over other apps permission prompt (when not yet granted)
        if (!hasOverlayPermission) {
            PeachBannerCard(modifier = Modifier.testTag("overlay_permission_card")) {
                Icon(
                    imageVector = Icons.Outlined.Layers,
                    contentDescription = null,
                    tint = AppColors.onBackground,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = stringResource(R.string.overlay_permission_title),
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                    Text(
                        text = stringResource(R.string.overlay_permission_body),
                        fontFamily = JakartaFontFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 15.5.sp,
                        color = AppColors.textSecondary
                    )
                }
                TactilePillButton(
                    onClick = onRequestOverlayPermission,
                    tone = PillTone.Peach,
                    modifier = Modifier.testTag("grant_overlay_permission_button")
                ) {
                    Text(
                        text = stringResource(R.string.overlay_permission_allow),
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                }
            }
        }

        // 3. Quick Settings tile card (Android 13+)
        if (Build.VERSION.SDK_INT >= 33) {
            StitchedCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = stringResource(R.string.qs_tile_card_title),
                            fontFamily = NunitoFontFamily,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.onBackground
                        )
                        Text(
                            text = stringResource(R.string.qs_tile_card_body),
                            fontFamily = JakartaFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = AppColors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TactilePillButton(
                        onClick = onRequestAddTile,
                        tone = PillTone.Cream,
                        modifier = Modifier.testTag("add_qs_tile_button"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AddCircle,
                            contentDescription = null,
                            tint = AppColors.onBackground,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.qs_tile_add_button),
                            fontFamily = NunitoFontFamily,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.onBackground
                        )
                    }
                }
            }
        }

        // 4. Notification permission warm peach banner (Android 13+ when denied)
        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission) {
            PeachBannerCard {
                Icon(
                    imageVector = Icons.Outlined.NotificationsNone,
                    contentDescription = null,
                    tint = AppColors.onBackground,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.notif_permission_body),
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = AppColors.onBackground,
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                )
                TactilePillButton(
                    onClick = onRequestNotificationPermission,
                    tone = PillTone.Peach,
                    modifier = Modifier.testTag("grant_notif_permission_button")
                ) {
                    Text(
                        text = L.common.grant,
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                }
            }
        }

        // 5. Pet Store stitched card with right-side diamond-quilted corner accent
        StitchedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("open_pet_store_card"),
            cornerRadius = 18.dp,
            showCornerQuilt = true,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            onClick = onOpenStore
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Brush.verticalGradient(listOf(AppColors.lavenderTop, AppColors.lavenderBottom)))
                        .border(1.1.dp, AppColors.lavenderBorder, RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Storefront,
                        contentDescription = null,
                        tint = AppColors.lavenderInk,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = L.pets.store.title,
                        fontFamily = NunitoFontFamily,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                    Text(
                        text = if (updateCount > 0) L.pets.store.bannerUpdates(updateCount) else L.pets.store.bannerSub,
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = if (updateCount > 0) AppColors.lavenderInk else AppColors.textSecondary
                    )
                }
                TactilePillButton(
                    onClick = onOpenStore,
                    tone = PillTone.Cream,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = L.pets.store.open,
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                }
            }
        }
    }
}

@Composable
private fun BuiltInPetPillCard(
    kind: PetKind,
    name: String,
    look: PetLook,
    active: Boolean,
    haptics: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier
) {
    StitchedCard(
        modifier = modifier.testTag("pet_card_${kind.id}"),
        cornerRadius = 18.dp,
        selectedLavender = active,
        contentPadding = PaddingValues(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        onClick = onSelect
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(width = 50.dp, height = 56.dp),
                contentAlignment = Alignment.Center
            ) {
                PetPreview(
                    kind = kind,
                    look = look,
                    zoom = 0.62f,
                    interactive = true,
                    showBubble = false,
                    haptics = haptics,
                    startDelayMs = (kind.ordinal * 80L)
                )
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "$name ${kind.emoji}",
                    fontFamily = NunitoFontFamily,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = kind.tag,
                    fontFamily = JakartaFontFamily,
                    fontSize = 11.5.sp,
                    color = AppColors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(4.dp))
            if (active) {
                TactilePillButton(
                    onClick = onEdit,
                    tone = PillTone.Lavender,
                    minHeight = 32.dp,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    modifier = Modifier.testTag("pet_edit_${kind.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = AppColors.lavenderInk,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = L.pets.settings.inUse,
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.lavenderInk,
                        maxLines = 1
                    )
                }
            } else {
                TactileIconSquareButton(
                    onClick = onEdit,
                    size = 34.dp,
                    testTag = "pet_edit_${kind.id}"
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "${L.pets.settings.customize} $name",
                        tint = AppColors.textSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PackPillRow(
    pack: PackInfo,
    active: Boolean,
    nickname: String,
    onSelect: () -> Unit,
    onEdit: () -> Unit
) {
    val thumb = remember(pack.thumb) {
        pack.thumb?.takeIf { it.isFile }?.let { runCatching { BitmapFactory.decodeFile(it.absolutePath) }.getOrNull() }
    }
    val title = nickname.trim().ifEmpty { pack.name }

    StitchedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pack_row_${pack.id}"),
        cornerRadius = 16.dp,
        selectedLavender = active,
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        onClick = onSelect
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.72f))
                    .border(1.dp, AppColors.border, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        filterQuality = if (pack.pixelArt) FilterQuality.None else FilterQuality.Low,
                        modifier = Modifier.fillMaxSize().padding(4.dp)
                    )
                } else {
                    Text(pack.emoji.ifEmpty { "🐾" }, fontSize = 22.sp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "$title ${pack.emoji}".trim(),
                    fontFamily = NunitoFontFamily,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (active) {
                        L.pets.settings.inUse
                    } else {
                        listOfNotNull(pack.author.takeIf { it.isNotBlank() }, "${pack.animations} anims").joinToString(" · ")
                    },
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.sp,
                    color = if (active) AppColors.lavenderInk else AppColors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (active) {
                TactilePillButton(
                    onClick = onEdit,
                    tone = PillTone.Lavender,
                    minHeight = 32.dp,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    modifier = Modifier.testTag("pack_edit_${pack.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = AppColors.lavenderInk,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = L.pets.settings.inUse,
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.lavenderInk
                    )
                }
            } else {
                TactileIconSquareButton(
                    onClick = onEdit,
                    size = 34.dp,
                    testTag = "pack_edit_${pack.id}"
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "${L.pets.settings.customize} $title",
                        tint = AppColors.textSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SizeAndSettingsTab(
    settings: PetSettings,
    packs: List<PackInfo>,
    onOpenPermissions: () -> Unit,
    onUpdate: ((PetSettings) -> PetSettings) -> Unit,
    onRestoreDefaults: () -> Unit
) {
    var activeSection by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = activeSection != null) { activeSection = null }

    val c = settings.companion
    val powerLabel = when (settings.power) {
        PetPower.SAVER -> L.pets.settings.saver
        PetPower.BALANCED -> L.pets.settings.balanced
        PetPower.LIVELY -> L.pets.settings.lively
        PetPower.ALWAYS -> L.pets.settings.always
        null -> "Custom"
    }
    val actLabel = when (settings.activity) {
        0 -> L.common.off
        1 -> L.pets.settings.activityRare
        3 -> L.pets.settings.activityOften
        else -> L.pets.settings.activityNormal
    }

    val gridItems = remember(settings) {
        listOf(
            SettingsTileItem(
                key = "size",
                emoji = "📏",
                title = L.pets.settings.sizeLook,
                subtitle = "Pet scale & overlay transparency",
                statusText = "${(settings.size * 100).roundToInt()}%",
                isActive = true
            ),
            SettingsTileItem(
                key = "behaviour",
                emoji = "🎭",
                title = L.pets.settings.behaviour,
                subtitle = "Tricks, wander, speech, haptics & sounds",
                statusText = actLabel,
                isActive = settings.activity > 0 || settings.wander
            ),
            SettingsTileItem(
                key = "power",
                emoji = "⚡",
                title = L.pets.settings.power,
                subtitle = "Frame rates, deep rest & smoothness",
                statusText = powerLabel,
                isActive = true
            ),
            SettingsTileItem(
                key = "battery",
                emoji = "🔋",
                title = "Smart Battery",
                subtitle = "Charge targets, milestones & heat alerts",
                statusText = if (c.batteryEnabled) "Active" else "Off",
                isActive = c.batteryEnabled
            ),
            SettingsTileItem(
                key = "focus",
                emoji = "🍅",
                title = "Focus & Timer",
                subtitle = "Pomodoro, countdown & stopwatch",
                statusText = if (c.focusEnabled) "${c.focusWorkMin}m" else "Off",
                isActive = c.focusEnabled
            ),
            SettingsTileItem(
                key = "wellness",
                emoji = "💧",
                title = "Wellness",
                subtitle = "Eye rest (20-20-20) & hydration",
                statusText = if (c.eyeRestEnabled || c.hydrationEnabled) "Active" else "Off",
                isActive = c.eyeRestEnabled || c.hydrationEnabled
            ),
            SettingsTileItem(
                key = "media",
                emoji = "🎵",
                title = "Music & Dance",
                subtitle = "Beat sync, styles, heat & potty rules",
                statusText = if (c.mediaDanceEnabled) c.danceStyle.label else "Off",
                isActive = c.mediaDanceEnabled
            ),
            SettingsTileItem(
                key = "notifications",
                emoji = "🔔",
                title = "Notifications",
                subtitle = "Allowlisted app badges & shortcuts",
                statusText = if (c.notifAttentionEnabled) "${c.notifAllowedPackages.size} apps" else "Off",
                isActive = c.notifAttentionEnabled
            ),
            SettingsTileItem(
                key = "habits",
                emoji = "🏆",
                title = "Habits & Streaks",
                subtitle = "Daily pet care & focus milestones",
                statusText = if (c.habitsEnabled) "Active" else "Off",
                isActive = c.habitsEnabled
            ),
            SettingsTileItem(
                key = "living",
                emoji = "🐾",
                title = "Living Pet Life",
                subtitle = "Touch zones, daily habits & bathroom",
                statusText = c.living.bathroomFrequency.label,
                isActive = c.living.enabled
            ),
            SettingsTileItem(
                key = "motion",
                emoji = "🧭",
                title = "Motion Sense 2.0",
                subtitle = "Tilt glide, shake, flip & gestures",
                statusText = if (c.motion.enabled) c.motion.performanceMode.label else "Off",
                isActive = c.motion.enabled
            ),
            SettingsTileItem(
                key = "atmosphere",
                emoji = "🌌",
                title = "Atmosphere FX",
                subtitle = "16 full-screen weather & glow effects",
                statusText = if (c.atmosphere.globalEnabled) c.atmosphere.performanceMode.label.substringBefore(" ") else "Off",
                isActive = c.atmosphere.globalEnabled
            ),
            SettingsTileItem(
                key = "groq",
                emoji = "🤖",
                title = "Groq AI",
                subtitle = "Contextual speech & 2-pet AI director",
                statusText = if (c.groq.enabled && c.groq.hasKey) "Ready" else if (c.groq.enabled) "No key" else "Off",
                isActive = c.groq.enabled
            ),
            SettingsTileItem(
                key = "app_context",
                emoji = "📱",
                title = "App Context",
                subtitle = "Reading, gaming & late-night reactions",
                statusText = if (c.appContext.enabled) "Active" else "Off",
                isActive = c.appContext.enabled
            ),
            SettingsTileItem(
                key = "buddy",
                emoji = "💞",
                title = "2-Pet Buddy",
                subtitle = "Football, chat, dance, fight & love",
                statusText = if (c.buddy.enabled) c.buddy.buddyKind.id.replaceFirstChar { it.uppercase() } else "Off",
                isActive = c.buddy.enabled
            ),
            SettingsTileItem(
                key = "chaos",
                emoji = "⚡",
                title = "Chaos & Powers",
                subtitle = "Portals, tornado, arcade, aura & trails",
                statusText = if (c.chaos.enabled) "Active" else "Off",
                isActive = c.chaos.enabled
            ),
            SettingsTileItem(
                key = "tools",
                emoji = "🛠️",
                title = "Tools & Perms",
                subtitle = "Quick menu tools & device permissions",
                statusText = "Manage",
                isActive = c.quickToolsEnabled
            )
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoCol = maxWidth >= 500.dp
        val gridCols = if (maxWidth >= 680.dp) 3 else 2

        AnimatedContent(
            targetState = activeSection,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "settingsGridOrDetail",
            modifier = Modifier.fillMaxSize()
        ) { sectionKey ->
            if (sectionKey == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val rows = gridItems.chunked(gridCols)
                    rows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            rowItems.forEach { item ->
                                SettingsGridTileCard(
                                    item = item,
                                    onClick = { activeSection = item.key },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(gridCols - rowItems.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    TactilePillButton(
                        onClick = onRestoreDefaults,
                        tone = PillTone.Cream,
                        stitched = true,
                        minHeight = 48.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("restore_defaults_button")
                    ) {
                        Text(
                            text = L.pets.settings.restoreDefaults,
                            fontFamily = NunitoFontFamily,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.onBackground
                        )
                    }

                    Text(
                        text = stringResource(R.string.gpl_notice),
                        fontFamily = JakartaFontFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = AppColors.textMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            } else {
                val activeItem = gridItems.firstOrNull { it.key == sectionKey } ?: gridItems.first()
                SettingsSectionDetailHost(
                    item = activeItem,
                    onBack = { activeSection = null }
                ) {
                    when (sectionKey) {
                        "size" -> {
                            ExpandableQuiltedSectionCard(
                                title = L.pets.settings.sizeLook,
                                summary = "${(settings.size * 100).roundToInt()}% size · ${(settings.opacity * 100).roundToInt()}% opacity",
                                expanded = true,
                                onToggle = {},
                                testTag = "section_size_look"
                            ) {
                if (twoCol) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RecessedSubCard(Modifier.weight(1f)) {
                            PetSliderRow(
                                label = L.pets.settings.size,
                                valueText = "${(settings.size * 100).roundToInt()}%",
                                value = settings.size,
                                range = 0.65f..1.65f,
                                testTag = "slider_pet_size",
                                onValueChange = { v -> onUpdate { it.copy(size = (v * 20f).roundToInt() / 20f) } }
                            )
                        }
                        RecessedSubCard(Modifier.weight(1f)) {
                            PetSliderRow(
                                label = L.pets.settings.opacity,
                                valueText = "${(settings.opacity * 100).roundToInt()}%",
                                value = settings.opacity,
                                range = 0.35f..1.0f,
                                testTag = "slider_pet_opacity",
                                onValueChange = { v -> onUpdate { it.copy(opacity = (v * 20f).roundToInt() / 20f) } }
                            )
                        }
                    }
                } else {
                    RecessedSubCard(Modifier.fillMaxWidth()) {
                        PetSliderRow(
                            label = L.pets.settings.size,
                            valueText = "${(settings.size * 100).roundToInt()}%",
                            value = settings.size,
                            range = 0.65f..1.65f,
                            testTag = "slider_pet_size",
                            onValueChange = { v -> onUpdate { it.copy(size = (v * 20f).roundToInt() / 20f) } }
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    RecessedSubCard(Modifier.fillMaxWidth()) {
                        PetSliderRow(
                            label = L.pets.settings.opacity,
                            valueText = "${(settings.opacity * 100).roundToInt()}%",
                            value = settings.opacity,
                            range = 0.35f..1.0f,
                            testTag = "slider_pet_opacity",
                            onValueChange = { v -> onUpdate { it.copy(opacity = (v * 20f).roundToInt() / 20f) } }
                        )
                    }
                }
            }

            }
            "behaviour" -> {
            // 2. Behaviour expandable quilted card
            ExpandableQuiltedSectionCard(
                title = L.pets.settings.behaviour,
                summary = "Tricks: $actLabel · " +
                    (if (settings.wander) "Wanders" else "Stays put") +
                    (if (settings.speech) " · Speech on" else ""),
                expanded = true,
                onToggle = {},
                testTag = "section_behaviour"
            ) {
                Text(
                    text = L.pets.settings.activity,
                    fontFamily = NunitoFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        0 to L.common.off,
                        1 to L.pets.settings.activityRare,
                        2 to L.pets.settings.activityNormal,
                        3 to L.pets.settings.activityOften
                    ).forEach { (lvl, lbl) ->
                        StitchedChoiceChip(
                            label = lbl,
                            selected = settings.activity == lvl,
                            onClick = { onUpdate { it.copy(activity = lvl) } },
                            modifier = Modifier.testTag("activity_chip_$lvl")
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                // 2x2 toggle sub-cards on wide, stacked on compact
                if (twoCol) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            PetSwitchRow(
                                title = L.pets.settings.wander,
                                subtitle = L.pets.settings.wanderSub,
                                checked = settings.wander,
                                testTag = "switch_wander",
                                onCheckedChange = { v -> onUpdate { it.copy(wander = v) } }
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            PetSwitchRow(
                                title = L.pets.settings.speech,
                                subtitle = null,
                                checked = settings.speech,
                                testTag = "switch_speech",
                                onCheckedChange = { v -> onUpdate { it.copy(speech = v) } }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            PetSwitchRow(
                                title = L.pets.settings.effects,
                                subtitle = L.pets.settings.effectsSub,
                                checked = settings.effects,
                                testTag = "switch_effects",
                                onCheckedChange = { v -> onUpdate { it.copy(effects = v) } }
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            PetSwitchRow(
                                title = L.pets.settings.haptics,
                                subtitle = null,
                                checked = settings.haptics,
                                testTag = "switch_haptics",
                                onCheckedChange = { v -> onUpdate { it.copy(haptics = v) } }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    PetSwitchRow(
                        title = "Pet sounds",
                        subtitle = "Dedicated synthesized voice & foley sounds for each pet and action.",
                        checked = settings.companion.petSoundsEnabled,
                        testTag = "switch_pet_sounds",
                        onCheckedChange = { v ->
                            onUpdate { it.copy(companion = it.companion.copy(petSoundsEnabled = v)) }
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    PetSwitchRow(
                        title = "Keep pet active (Never stay idle)",
                        subtitle = "Even when untouched or after 5 min idle, occasionally walks, climbs edges & jumps.",
                        checked = settings.alwaysActiveLocomotion,
                        testTag = "switch_always_active_locomotion",
                        onCheckedChange = { v ->
                            onUpdate { it.copy(alwaysActiveLocomotion = v) }
                        }
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PetSwitchRow(
                            title = L.pets.settings.wander,
                            subtitle = L.pets.settings.wanderSub,
                            checked = settings.wander,
                            testTag = "switch_wander",
                            onCheckedChange = { v -> onUpdate { it.copy(wander = v) } }
                        )
                        PetSwitchRow(
                            title = L.pets.settings.speech,
                            subtitle = null,
                            checked = settings.speech,
                            testTag = "switch_speech",
                            onCheckedChange = { v -> onUpdate { it.copy(speech = v) } }
                        )
                        PetSwitchRow(
                            title = L.pets.settings.effects,
                            subtitle = L.pets.settings.effectsSub,
                            checked = settings.effects,
                            testTag = "switch_effects",
                            onCheckedChange = { v -> onUpdate { it.copy(effects = v) } }
                        )
                        PetSwitchRow(
                            title = L.pets.settings.haptics,
                            subtitle = null,
                            checked = settings.haptics,
                            testTag = "switch_haptics",
                            onCheckedChange = { v -> onUpdate { it.copy(haptics = v) } }
                        )
                        PetSwitchRow(
                            title = "Pet sounds",
                            subtitle = "Dedicated synthesized voice & foley sounds for each pet and action.",
                            checked = settings.companion.petSoundsEnabled,
                            testTag = "switch_pet_sounds",
                            onCheckedChange = { v ->
                                onUpdate { it.copy(companion = it.companion.copy(petSoundsEnabled = v)) }
                            }
                        )
                        PetSwitchRow(
                            title = "Keep pet active (Never stay idle)",
                            subtitle = "Even when untouched or after 5 min idle, occasionally walks, climbs edges & jumps.",
                            checked = settings.alwaysActiveLocomotion,
                            testTag = "switch_always_active_locomotion",
                            onCheckedChange = { v ->
                                onUpdate { it.copy(alwaysActiveLocomotion = v) }
                            }
                        )
                    }
                }

                if (settings.companion.petSoundsEnabled) {
                    Spacer(Modifier.height(10.dp))
                    PetSliderRow(
                        label = "Sound volume",
                        valueText = "${(settings.companion.petSoundVolume * 100f).roundToInt()}%",
                        value = settings.companion.petSoundVolume,
                        range = 0.1f..1.0f,
                        steps = 8,
                        onValueChange = { v ->
                            onUpdate { it.copy(companion = it.companion.copy(petSoundVolume = v.coerceIn(0.1f, 1.0f))) }
                        }
                    )
                }

                if (settings.speech) {
                    Spacer(Modifier.height(12.dp))
                    PetSliderRow(
                        label = L.pets.settings.bubbleTime,
                        valueText = "${"%.1f".format(settings.bubbleTime)}×",
                        value = settings.bubbleTime,
                        range = 0.5f..2.0f,
                        steps = 5,
                        onValueChange = { v -> onUpdate { it.copy(bubbleTime = (v * 10f).roundToInt() / 10f) } }
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = L.pets.settings.sleepAfter,
                    fontFamily = NunitoFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        30 to L.pets.settings.secondsShort(30),
                        50 to L.pets.settings.secondsShort(50),
                        120 to L.pets.settings.minutesShort(2),
                        300 to L.pets.settings.minutesShort(5),
                        0 to L.common.off
                    ).forEach { (sec, lbl) ->
                        StitchedChoiceChip(
                            label = lbl,
                            selected = settings.sleepAfterS == sec,
                            onClick = { onUpdate { it.copy(sleepAfterS = sec) } }
                        )
                    }
                }
            }

            }
            "power" -> {
            // 3. Battery & smoothness expandable quilted card
            val powerSummary = when (settings.power) {
                PetPower.SAVER -> "${L.pets.settings.saver} · ${settings.idleFps} fps"
                PetPower.BALANCED -> "${L.pets.settings.balanced} · ${settings.idleFps} fps"
                PetPower.LIVELY -> "${L.pets.settings.lively} · ${settings.idleFps} fps"
                PetPower.ALWAYS -> "${L.pets.settings.always} · ${settings.idleFps} fps"
                null -> "Custom · ${settings.idleFps} fps"
            }
            ExpandableQuiltedSectionCard(
                title = L.pets.settings.power,
                summary = powerSummary,
                expanded = true,
                onToggle = {},
                testTag = "section_power_smoothness"
            ) {
                Text(
                    text = L.pets.settings.powerSub,
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    color = AppColors.textSecondary
                )
                Spacer(Modifier.height(10.dp))
                val preset = settings.power
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        PetPower.SAVER to L.pets.settings.saver,
                        PetPower.BALANCED to L.pets.settings.balanced,
                        PetPower.LIVELY to L.pets.settings.lively,
                        PetPower.ALWAYS to L.pets.settings.always
                    ).forEachIndexed { idx, (pwr, lbl) ->
                        StitchedChoiceChip(
                            label = lbl,
                            selected = preset == pwr,
                            onClick = { onUpdate { it.withPower(pwr) } },
                            modifier = Modifier.testTag("power_preset_$idx")
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when (preset) {
                        PetPower.SAVER -> L.pets.settings.saverSub
                        PetPower.BALANCED -> L.pets.settings.balancedSub
                        PetPower.LIVELY -> L.pets.settings.livelySub
                        PetPower.ALWAYS -> L.pets.settings.alwaysSub
                        null -> L.pets.settings.customSub
                    },
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    color = AppColors.textSecondary
                )

                if (settings.restAfterS == 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = L.pets.settings.alwaysWarning(settings.idleFps),
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.5.sp,
                        color = AppColors.warning
                    )
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = L.pets.settings.goStill,
                    fontFamily = NunitoFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        2 to L.pets.settings.secondsShort(2),
                        5 to L.pets.settings.secondsShort(5),
                        15 to L.pets.settings.secondsShort(15),
                        30 to L.pets.settings.secondsShort(30),
                        0 to L.common.off
                    ).forEach { (sec, lbl) ->
                        StitchedChoiceChip(
                            label = lbl,
                            selected = settings.restAfterS == sec,
                            onClick = { onUpdate { it.copy(restAfterS = sec) } }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = L.pets.settings.idleFps,
                    fontFamily = NunitoFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(15, 20, 30, 60).forEach { fps ->
                        StitchedChoiceChip(
                            label = L.pets.settings.fps(fps),
                            selected = settings.idleFps == fps,
                            onClick = { onUpdate { it.copy(idleFps = fps) } }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = L.pets.settings.moveFps,
                    fontFamily = NunitoFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        30 to L.pets.settings.fps(30),
                        60 to L.pets.settings.fps(60),
                        0 to L.pets.settings.screenRate
                    ).forEach { (fps, lbl) ->
                        StitchedChoiceChip(
                            label = lbl,
                            selected = settings.moveFps == fps,
                            onClick = { onUpdate { it.copy(moveFps = fps) } }
                        )
                    }
                }

                if (packs.isNotEmpty() || settings.kind == PetKind.PACK) {
                    PackPower.reason()?.let { reasonKey ->
                        val reasonText = when (reasonKey) {
                            "saver" -> L.pets.packs.reasonSaver
                            "hot" -> L.pets.packs.reasonHot
                            else -> L.pets.packs.reasonAnimations
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = L.pets.packs.stillNow(reasonText),
                            fontFamily = JakartaFontFamily,
                            fontSize = 12.sp,
                            color = AppColors.warning
                        )
                    }
                }
            }

            }
            "battery" -> SmartBatteryCompanionCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onUpdate = onUpdate
            )
            "focus" -> FocusCompanionCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onUpdate = onUpdate
            )
            "wellness" -> WellnessRemindersCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onOpenPermissions = onOpenPermissions,
                onUpdate = onUpdate
            )
            "media" -> MediaDanceCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onOpenPermissions = onOpenPermissions,
                onUpdate = onUpdate
            )
            "notifications" -> NotifAttentionCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onOpenPermissions = onOpenPermissions,
                onUpdate = onUpdate
            )
            "habits" -> HabitStreakCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onUpdate = onUpdate
            )
            "living" -> LivingPetSettingsCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onUpdate = onUpdate
            )
            "motion" -> MotionSenseSettingsCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onUpdate = onUpdate
            )
            "atmosphere" -> AtmosphereSettingsCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onUpdate = onUpdate
            )
            "groq" -> GroqAiSettingsCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onUpdate = onUpdate
            )
            "app_context" -> AppContextSettingsCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onOpenPermissions = onOpenPermissions,
                onUpdate = onUpdate
            )
            "buddy" -> BuddySettingsCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onUpdate = onUpdate
            )
            "chaos" -> ChaosSettingsCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onUpdate = onUpdate
            )
            "tools" -> QuickToolsAndPermissionsCard(
                settings = settings,
                expanded = true,
                onToggleExpand = {},
                onOpenPermissions = onOpenPermissions,
                onUpdate = onUpdate
            )
            }
            }
            }
        }
    }
}
