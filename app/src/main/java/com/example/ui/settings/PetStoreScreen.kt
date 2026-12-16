/*
 * Original source from AntiGem (https://github.com/antigem/antigem) — PetStoreScreen.kt
 * Copyright (C) AntiGem Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * Adapted for standalone AntiGem Pet Companion.
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.PetPreferences
import com.example.pet.L
import com.example.pet.PetKind
import com.example.pet.pack.PackInfo
import com.example.pet.pack.PetPacks
import com.example.pet.pack.PetStore
import com.example.service.PetOverlayService
import com.example.service.PetTileService
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily
import kotlinx.coroutines.launch

private const val TAB_ALL = 0
private const val TAB_INSTALLED = 1
private const val TAB_UPDATES = 2

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun PetStoreScreen(
    onRequestOverlayPermission: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by PetPreferences.settings.collectAsState()
    val sources by PetStore.sources.collectAsState()
    val catalogs by PetStore.catalogs.collectAsState()
    val busy by PetStore.busy.collectAsState()
    val packs by PetPacks.packs.collectAsState()
    var sourceFilter by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf(TAB_ALL) }
    val pager = rememberPagerState(initialPage = tab) { 3 }
    var detail by remember { mutableStateOf<PetStore.Entry?>(null) }
    var adding by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        PetStore.init(context)
        refreshing = true
        PetStore.refresh()
        refreshing = false
    }
    LaunchedEffect(pager.currentPage) { tab = pager.currentPage }
    LaunchedEffect(tab) { if (pager.currentPage != tab) pager.animateScrollToPage(tab) }

    val shown = sources.filter { sourceFilter.isEmpty() || it.key == sourceFilter }
    val all = PetStore.all(catalogs, shown)
    val installed = all.filter { PetStore.stateOf(it, packs) != PetStore.State.GET }
    val updates = all.filter { PetStore.stateOf(it, packs) == PetStore.State.UPDATE }

    val usePet: (String) -> Unit = { id ->
        PetPreferences.updateSettings(settings.withPack(id))
        if (Settings.canDrawOverlays(context)) {
            PetPreferences.setOverlayActive(true)
            PetOverlayService.start(context)
            PetTileService.requestUpdate(context)
        } else {
            onRequestOverlayPermission()
        }
    }
    val get: (PetStore.Entry) -> Unit = { e ->
        scope.launch {
            PetStore.install(e)
                .onSuccess { r -> Toast.makeText(context, L.pets.packs.imported(r.info.name), Toast.LENGTH_SHORT).show() }
                .onFailure { x -> Toast.makeText(context, L.pets.store.failed(x.message ?: x.javaClass.simpleName), Toast.LENGTH_LONG).show() }
        }
    }
    val remove: (PetStore.Entry) -> Unit = { e ->
        scope.launch {
            PetPacks.delete(e.id)
            val cur = PetPreferences.settings.value
            if (cur.kind == PetKind.PACK && cur.packId == e.id) {
                PetPreferences.updateSettings(cur.copy(kind = PetKind.GEMMY))
            }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 860.dp)
                .fillMaxSize()
        ) {
            // Quilted Segmented Tabs (All / Installed / Updates)
            QuiltedSegmentedTabs(
                tabs = listOf(
                    L.pets.store.tabAll,
                    L.pets.store.tabInstalled(installed.size),
                    L.pets.store.tabUpdates(updates.size)
                ),
                selectedIndex = pager.currentPage,
                onSelect = { tab = it },
                testTagPrefix = "store_tab",
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp)
            )

            // Source filter chips + Add source pill
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (sources.size > 1) {
                    StitchedChoiceChip(
                        label = L.pets.store.allSources,
                        selected = sourceFilter.isEmpty(),
                        onClick = { sourceFilter = "" }
                    )
                }
                sources.forEach { s ->
                    if (s.builtIn) {
                        StitchedChoiceChip(
                            label = s.name,
                            selected = sourceFilter == s.key,
                            onClick = { sourceFilter = if (sourceFilter == s.key) "" else s.key }
                        )
                    } else {
                        RemovableSourceChip(
                            label = s.name,
                            selected = sourceFilter == s.key,
                            onClick = { sourceFilter = if (sourceFilter == s.key) "" else s.key },
                            onRemove = {
                                if (sourceFilter == s.key) sourceFilter = ""
                                PetStore.removeSource(s.key)
                            }
                        )
                    }
                }
                TactilePillButton(
                    onClick = { adding = true },
                    tone = PillTone.Cream,
                    minHeight = 36.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("store_add_source_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        tint = AppColors.onBackground,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = L.pets.store.addSource,
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground
                    )
                }
            }

            HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                val list = when (page) {
                    TAB_INSTALLED -> installed
                    TAB_UPDATES -> updates
                    else -> all
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 160.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        StoreStatus(shown, catalogs, refreshing, list.isEmpty(), page) {
                            scope.launch {
                                refreshing = true
                                PetStore.refresh()
                                refreshing = false
                            }
                        }
                    }
                    items(list, key = { it.key }) { e ->
                        StoreCard(
                            e = e,
                            state = PetStore.stateOf(e, packs),
                            inUse = settings.kind == PetKind.PACK && settings.packId == e.id,
                            progress = busy[e.key],
                            onOpen = { detail = e },
                            onGet = { get(e) },
                            onUse = { usePet(e.id) }
                        )
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }

    detail?.let { e ->
        StoreDetail(
            e = e,
            state = PetStore.stateOf(e, packs),
            info = packs.firstOrNull { it.id == e.id },
            inUse = settings.kind == PetKind.PACK && settings.packId == e.id,
            progress = busy[e.key],
            onGet = { get(e) },
            onUse = { usePet(e.id); detail = null },
            onRemove = { remove(e); detail = null },
            onClose = { detail = null }
        )
    }
    if (adding) AddSourceDialog(onDismiss = { adding = false })
}

@Composable
private fun RemovableSourceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val top = if (selected) Color(0xFFEEE8F9) else Color(0xFFFFFDF8)
    val bot = if (selected) Color(0xFFDDD2F1) else Color(0xFFF2E9DA)
    val borderColor = if (selected) AppColors.lavenderBorder else AppColors.border
    val stitchColor = AppColors.lavenderStitch
    val textColor = if (selected) AppColors.lavenderInk else AppColors.onBackground

    Row(
        modifier = Modifier
            .defaultMinSize(minHeight = 36.dp)
            .shadow(elevation = if (selected) 2.5.dp else 1.5.dp, shape = shape, spotColor = AppColors.shadowWarm)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(top, bot)))
            .drawBehind {
                if (selected) {
                    drawInsetStitch(
                        insetPx = 2.8.dp.toPx(),
                        cornerRadiusPx = 12.dp.toPx(),
                        color = stitchColor.copy(alpha = 0.85f),
                        strokeWidthPx = 0.9.dp.toPx(),
                        dashPx = 3.5.dp.toPx(),
                        gapPx = 2.5.dp.toPx()
                    )
                }
            }
            .border(1.2.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            fontFamily = NunitoFontFamily,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Remove source",
                tint = AppColors.textSecondary,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun StoreStatus(
    sources: List<PetStore.Source>,
    catalogs: Map<String, PetStore.Catalog>,
    refreshing: Boolean,
    empty: Boolean,
    page: Int,
    onRefresh: () -> Unit
) {
    val muted = AppColors.textSecondary
    val ink = AppColors.onBackground

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = L.pets.store.intro,
                fontFamily = JakartaFontFamily,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                color = muted,
                modifier = Modifier.weight(1f)
            )
            if (refreshing) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.2.dp,
                        color = AppColors.primary
                    )
                }
            } else {
                TactilePillButton(
                    onClick = onRefresh,
                    tone = PillTone.Cream,
                    minHeight = 36.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("store_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        tint = ink,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = L.pets.store.refresh,
                        fontFamily = NunitoFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = ink
                    )
                }
            }
        }

        RepoCard()

        sources.forEach { s ->
            catalogs[s.key]?.error?.let { err ->
                PeachBannerCard {
                    Text(
                        text = L.pets.store.sourceError(s.name, err),
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = AppColors.onBackground
                    )
                }
            }
        }

        if (empty && !refreshing) {
            RecessedSubCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 22.dp)
            ) {
                Text(
                    text = when (page) {
                        TAB_INSTALLED -> L.pets.store.emptyInstalled
                        TAB_UPDATES -> L.pets.store.emptyUpdates
                        else -> L.pets.store.emptyAll
                    },
                    fontFamily = JakartaFontFamily,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    color = muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun RepoCard() {
    val context = LocalContext.current
    val ink = AppColors.onBackground
    val muted = AppColors.textSecondary

    StitchedCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        showCornerQuilt = true,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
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
                Text("🐾", fontSize = 21.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = L.pets.store.shareTitle,
                    fontFamily = NunitoFontFamily,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = ink
                )
                Text(
                    text = L.pets.store.shareSub,
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = muted
                )
            }
            TactilePillButton(
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${PetStore.DEFAULT_REPO}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                },
                tone = PillTone.Cream,
                minHeight = 36.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = L.pets.store.openGithub,
                    fontFamily = NunitoFontFamily,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = ink
                )
            }
        }
    }
}

@Composable
private fun StorePicture(e: PetStore.Entry, modifier: Modifier) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFFFFFFFF), Color(0xFFF6F1FA), Color(0xFFEBE4F4))
                )
            )
            .border(1.dp, AppColors.lavenderBorder.copy(alpha = 0.65f), shape),
        contentAlignment = Alignment.Center
    ) {
        if (e.previewUrl.isNotEmpty()) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(e.previewUrl).crossfade(true).build(),
                contentDescription = e.name,
                contentScale = ContentScale.Fit,
                filterQuality = if (e.pixelArt) FilterQuality.None else FilterQuality.Low,
                modifier = Modifier.fillMaxSize().padding(10.dp)
            )
        } else {
            Text(e.emoji.ifEmpty { "🐾" }, fontSize = 42.sp)
        }
    }
}

@Composable
private fun StoreCard(
    e: PetStore.Entry,
    state: PetStore.State,
    inUse: Boolean,
    progress: Float?,
    onOpen: () -> Unit,
    onGet: () -> Unit,
    onUse: () -> Unit
) {
    val ink = AppColors.onBackground
    val muted = AppColors.textSecondary

    StitchedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("store_card_${e.id}"),
        cornerRadius = 20.dp,
        selectedLavender = inUse,
        contentPadding = PaddingValues(10.dp),
        onClick = onOpen
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            StorePicture(e, Modifier.fillMaxWidth().height(116.dp))
            Spacer(Modifier.height(8.dp))
            Text(
                text = (e.name + " " + e.emoji).trim(),
                fontFamily = NunitoFontFamily,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Text(
                text = listOfNotNull(e.authors.firstOrNull(), sizeLabel(e.size)).joinToString(" · "),
                fontFamily = JakartaFontFamily,
                fontSize = 11.5.sp,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Spacer(Modifier.height(10.dp))
            StoreButton(
                id = e.id,
                state = state,
                inUse = inUse,
                progress = progress,
                onGet = onGet,
                onUse = onUse,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun StoreButton(
    id: String,
    state: PetStore.State,
    inUse: Boolean,
    progress: Float?,
    onGet: () -> Unit,
    onUse: () -> Unit,
    modifier: Modifier
) {
    val ink = AppColors.onBackground
    val smallPad = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
    when {
        progress != null -> Column(
            modifier = modifier.height(38.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = L.pets.store.downloading((progress * 100).toInt()),
                fontFamily = NunitoFontFamily,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.lavenderInk
            )
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { progress },
                color = AppColors.primary,
                trackColor = Color(0xFFE6DAC7),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        }
        state == PetStore.State.GET -> TactilePillButton(
            onClick = onGet,
            tone = PillTone.Lavender,
            stitched = true,
            minHeight = 38.dp,
            contentPadding = smallPad,
            modifier = modifier.testTag("store_get_$id")
        ) {
            Text(
                text = L.pets.store.get,
                fontFamily = NunitoFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.lavenderInk
            )
        }
        state == PetStore.State.UPDATE -> TactilePillButton(
            onClick = onGet,
            tone = PillTone.Lavender,
            stitched = true,
            minHeight = 38.dp,
            contentPadding = smallPad,
            modifier = modifier.testTag("store_update_$id")
        ) {
            Text(
                text = L.pets.store.update,
                fontFamily = NunitoFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.lavenderInk
            )
        }
        state == PetStore.State.OTHER -> TactilePillButton(
            onClick = onGet,
            tone = PillTone.Cream,
            minHeight = 38.dp,
            contentPadding = smallPad,
            modifier = modifier
        ) {
            Text(
                text = L.pets.store.replace,
                fontFamily = NunitoFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = ink
            )
        }
        inUse -> {
            val pillShape = RoundedCornerShape(14.dp)
            Row(
                modifier = modifier
                    .height(38.dp)
                    .clip(pillShape)
                    .background(Brush.verticalGradient(listOf(Color(0xFFF6F2FC), Color(0xFFE6DCF6))))
                    .border(1.1.dp, AppColors.lavenderBorder, pillShape),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = AppColors.lavenderInk,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = L.pets.settings.inUse,
                    fontFamily = NunitoFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.lavenderInk
                )
            }
        }
        else -> TactilePillButton(
            onClick = onUse,
            tone = PillTone.Cream,
            minHeight = 38.dp,
            contentPadding = smallPad,
            modifier = modifier.testTag("store_use_$id")
        ) {
            Text(
                text = L.pets.settings.use,
                fontFamily = NunitoFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = ink
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoreDetail(
    e: PetStore.Entry,
    state: PetStore.State,
    info: PackInfo?,
    inUse: Boolean,
    progress: Float?,
    onGet: () -> Unit,
    onUse: () -> Unit,
    onRemove: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val ink = AppColors.onBackground
    val muted = AppColors.textSecondary

    AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(24.dp),
        containerColor = AppColors.card,
        titleContentColor = ink,
        textContentColor = muted,
        title = {
            Text(
                text = (e.name + " " + e.emoji).trim(),
                fontFamily = NunitoFontFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 20.sp,
                color = ink
            )
        },
        text = {
            Column {
                StorePicture(e, Modifier.fillMaxWidth().height(170.dp))
                Spacer(Modifier.height(12.dp))
                if (e.description.isNotBlank()) {
                    Text(
                        text = e.description,
                        fontFamily = JakartaFontFamily,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        color = ink
                    )
                    Spacer(Modifier.height(8.dp))
                }
                RecessedSubCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    val by = e.authors.joinToString(", ")
                    if (by.isNotEmpty()) {
                        Text(
                            text = L.pets.packs.by(by),
                            fontFamily = JakartaFontFamily,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = muted
                        )
                    }
                    Text(
                        text = listOfNotNull(L.pets.store.version(e.version), e.license, sizeLabel(e.size))
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.5.sp,
                        color = muted
                    )
                    Text(
                        text = L.pets.store.stats(e.animations, e.frames),
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.5.sp,
                        color = muted
                    )
                    if (info != null && info.storeVersion.isNotEmpty() && state == PetStore.State.UPDATE) {
                        Text(
                            text = L.pets.store.installedVersion(info.storeVersion),
                            fontFamily = JakartaFontFamily,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.lavenderInk
                        )
                    }
                }
                if (e.tags.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        e.tags.forEach { t ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AppColors.lavenderTop)
                                    .border(0.9.dp, AppColors.lavenderBorder, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "#$t",
                                    fontFamily = NunitoFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppColors.lavenderInk
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                TactilePillButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(e.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    tone = PillTone.Cream,
                    minHeight = 36.dp
                ) {
                    Text(
                        text = L.pets.store.viewSource(e.source.name),
                        fontFamily = NunitoFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = ink
                    )
                }
                if (progress != null) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        color = AppColors.primary,
                        trackColor = Color(0xFFE6DAC7),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }
            }
        },
        confirmButton = {
            when {
                progress != null -> {}
                state == PetStore.State.GET -> TactilePillButton(onClick = onGet, tone = PillTone.Lavender, stitched = true) {
                    Text(L.pets.store.get, fontFamily = NunitoFontFamily, fontWeight = FontWeight.Bold, color = AppColors.lavenderInk)
                }
                state == PetStore.State.UPDATE -> TactilePillButton(onClick = onGet, tone = PillTone.Lavender, stitched = true) {
                    Text(L.pets.store.update, fontFamily = NunitoFontFamily, fontWeight = FontWeight.Bold, color = AppColors.lavenderInk)
                }
                state == PetStore.State.OTHER -> TactilePillButton(onClick = onGet, tone = PillTone.Cream) {
                    Text(L.pets.store.replace, fontFamily = NunitoFontFamily, fontWeight = FontWeight.Bold, color = ink)
                }
                inUse -> TactilePillButton(onClick = onClose, tone = PillTone.Cream) {
                    Text(L.common.close, fontFamily = NunitoFontFamily, fontWeight = FontWeight.Bold, color = ink)
                }
                else -> TactilePillButton(onClick = onUse, tone = PillTone.Lavender, stitched = true) {
                    Text(L.pets.settings.use, fontFamily = NunitoFontFamily, fontWeight = FontWeight.Bold, color = AppColors.lavenderInk)
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state != PetStore.State.GET && progress == null) {
                    TactilePillButton(onClick = onRemove, tone = PillTone.Danger) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = null,
                            tint = AppColors.danger,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(L.pets.packs.delete, fontFamily = NunitoFontFamily, fontWeight = FontWeight.Bold, color = AppColors.danger)
                    }
                }
                if (!(inUse && state == PetStore.State.INSTALLED)) {
                    TactilePillButton(onClick = onClose, tone = PillTone.Cream) {
                        Text(L.common.close, fontFamily = NunitoFontFamily, fontWeight = FontWeight.Bold, color = ink)
                    }
                }
            }
        }
    )
}

@Composable
private fun AddSourceDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ink = AppColors.onBackground
    val muted = AppColors.textSecondary

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = AppColors.card,
        titleContentColor = ink,
        textContentColor = muted,
        title = {
            Text(
                text = L.pets.store.addTitle,
                fontFamily = NunitoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = ink
            )
        },
        text = {
            Column {
                Text(
                    text = L.pets.store.addSub,
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = muted
                )
                Spacer(Modifier.height(10.dp))
                QuiltedTextField(
                    value = link,
                    onValueChange = { link = it; error = null },
                    placeholder = "https://github.com/user/repo",
                    isError = error != null,
                    supportingText = {
                        error?.let {
                            Text(
                                text = it,
                                fontFamily = JakartaFontFamily,
                                fontSize = 12.sp,
                                color = AppColors.danger
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("store_source_input")
                )
            }
        },
        confirmButton = {
            TactilePillButton(
                enabled = link.isNotBlank() && !busy,
                tone = PillTone.Lavender,
                stitched = true,
                modifier = Modifier.testTag("store_source_confirm"),
                onClick = {
                    busy = true
                    scope.launch {
                        PetStore.addSource(link)
                            .onSuccess { onDismiss() }
                            .onFailure { error = L.pets.store.addFailed(it.message ?: "?") }
                        busy = false
                    }
                }
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = AppColors.lavenderInk
                    )
                } else {
                    Text(
                        text = L.pets.store.add,
                        fontFamily = NunitoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.lavenderInk
                    )
                }
            }
        },
        dismissButton = {
            TactilePillButton(onClick = onDismiss, tone = PillTone.Cream) {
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

private fun sizeLabel(bytes: Long): String? = when {
    bytes <= 0 -> null
    bytes < 1024 * 1024 -> "${(bytes + 1023) / 1024} KB"
    else -> "%.1f MB".format(bytes / 1048576.0)
}
