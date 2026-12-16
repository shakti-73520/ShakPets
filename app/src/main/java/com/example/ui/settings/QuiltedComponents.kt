/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Draws a subtle tactile diamond-quilt pattern with soft highlights, recessed seams, and pin-tuck dots.
 */
internal fun DrawScope.drawDiamondQuilt(
    cellPx: Float,
    creaseColor: Color,
    highlightColor: Color,
    dotColor: Color,
    alphaScale: Float = 1f
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f || cellPx <= 4f) return
    val step = cellPx
    val diagCount = ceil((w + h) / step).toInt() + 2

    val creaseStroke = 1.15.dp.toPx()
    val highlightStroke = 1.0.dp.toPx()
    val offset = 1.1.dp.toPx()
    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(3.5.dp.toPx(), 2.5.dp.toPx()), 0f)

    // Diagonal seams (/) and (\)
    for (i in -diagCount..diagCount) {
        val x0 = i * step
        // Top-left to bottom-right
        drawLine(
            color = highlightColor.copy(alpha = 0.50f * alphaScale),
            start = Offset(x0 + offset, 0f),
            end = Offset(x0 + h + offset, h),
            strokeWidth = highlightStroke
        )
        drawLine(
            color = creaseColor.copy(alpha = 0.42f * alphaScale),
            start = Offset(x0, 0f),
            end = Offset(x0 + h, h),
            strokeWidth = creaseStroke,
            pathEffect = dashEffect
        )

        // Bottom-left to top-right
        drawLine(
            color = highlightColor.copy(alpha = 0.50f * alphaScale),
            start = Offset(x0 + offset, h),
            end = Offset(x0 + h + offset, 0f),
            strokeWidth = highlightStroke
        )
        drawLine(
            color = creaseColor.copy(alpha = 0.42f * alphaScale),
            start = Offset(x0, h),
            end = Offset(x0 + h, 0f),
            strokeWidth = creaseStroke,
            pathEffect = dashEffect
        )
    }

    // Little pin-tuck dimples at diamond intersections
    val cols = ceil(w / step).toInt() + 1
    val rows = ceil(h / step).toInt() + 1
    val dotR = 1.5.dp.toPx()
    for (r in 0..rows) {
        for (c in 0..cols) {
            val ix = c * step
            val iy = r * step
            if (ix in 0f..w && iy in 0f..h) {
                drawCircle(dotColor.copy(alpha = 0.32f * alphaScale), radius = dotR, center = Offset(ix, iy))
                drawCircle(highlightColor.copy(alpha = 0.45f * alphaScale), radius = dotR * 0.6f, center = Offset(ix - 0.8f, iy - 0.8f))
            }
            val mx = ix + step * 0.5f
            val my = iy + step * 0.5f
            if (mx in 0f..w && my in 0f..h) {
                drawCircle(dotColor.copy(alpha = 0.32f * alphaScale), radius = dotR, center = Offset(mx, my))
                drawCircle(highlightColor.copy(alpha = 0.45f * alphaScale), radius = dotR * 0.6f, center = Offset(mx - 0.8f, my - 0.8f))
            }
        }
    }
}

/**
 * Draws an inset dashed stitch border matching hand-stitched linen cards and chips.
 */
internal fun DrawScope.drawInsetStitch(
    insetPx: Float,
    cornerRadiusPx: Float,
    color: Color,
    strokeWidthPx: Float = 1.dp.toPx(),
    dashPx: Float = 4.5.dp.toPx(),
    gapPx: Float = 3.2.dp.toPx()
) {
    val w = size.width - insetPx * 2f
    val h = size.height - insetPx * 2f
    if (w <= 2f || h <= 2f) return
    val r = (cornerRadiusPx - insetPx).coerceAtLeast(2f)
    drawRoundRect(
        color = color,
        topLeft = Offset(insetPx, insetPx),
        size = Size(w, h),
        cornerRadius = CornerRadius(r, r),
        style = Stroke(
            width = strokeWidthPx,
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), 0f)
        )
    )
}

/**
 * Warm linen stitched top bar with tactile rounded-square back button and dashed top/bottom seams.
 */
@Composable
fun QuiltedTopBar(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    backContentDescription: String,
    modifier: Modifier = Modifier
) {
    val headerBg = AppColors.headerBg
    val stitch = AppColors.stitch
    val border = AppColors.border
    val ink = AppColors.onBackground
    val muted = AppColors.textSecondary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(elevation = 4.dp, spotColor = AppColors.shadowWarm, ambientColor = AppColors.shadowWarm)
            .background(Brush.verticalGradient(listOf(Color(0xFFFCF8F0), headerBg)))
            .statusBarsPadding()
            .drawBehind {
                val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.5.dp.toPx()), 0f)
                val sw = 1.dp.toPx()
                // Top stitched seam
                drawLine(
                    color = stitch.copy(alpha = 0.7f),
                    start = Offset(0f, 3.dp.toPx()),
                    end = Offset(size.width, 3.dp.toPx()),
                    strokeWidth = sw,
                    pathEffect = dash
                )
                // Bottom stitched seam & solid hairline
                drawLine(
                    color = stitch.copy(alpha = 0.75f),
                    start = Offset(0f, size.height - 4.dp.toPx()),
                    end = Offset(size.width, size.height - 4.dp.toPx()),
                    strokeWidth = sw,
                    pathEffect = dash
                )
                drawLine(
                    color = border,
                    start = Offset(0f, size.height - 0.5.dp.toPx()),
                    end = Offset(size.width, size.height - 0.5.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
            }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TactileIconSquareButton(
                onClick = onBack,
                size = 40.dp,
                testTag = "settings_back_button"
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = backContentDescription,
                    tint = ink,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = NunitoFontFamily,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        fontFamily = JakartaFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Quilted segmented pill tabs (e.g. "Pets & Store" / "Size & Settings" or Pet Store tabs).
 */
@Composable
fun QuiltedSegmentedTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "tab"
) {
    val trackShape = RoundedCornerShape(22.dp)
    val activeShape = RoundedCornerShape(19.dp)
    val recessed = AppColors.recessed
    val border = AppColors.border
    val lavBorder = AppColors.lavenderBorder
    val lavStitch = AppColors.lavenderStitch
    val lavCrease = AppColors.lavenderCrease
    val ink = AppColors.onBackground
    val muted = AppColors.textMuted

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(trackShape)
            .background(Brush.verticalGradient(listOf(Color(0xFFE3D8C6), recessed)))
            .border(1.dp, border, trackShape)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val textColor by animateColorAsState(
                targetValue = if (selected) ink else muted,
                label = "tabText"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (selected) {
                            Modifier
                                .shadow(4.dp, activeShape, spotColor = AppColors.shadowWarm)
                                .clip(activeShape)
                                .background(Brush.verticalGradient(listOf(Color(0xFFFFFDF8), Color(0xFFF3EADC))))
                                .drawBehind {
                                    clipRect {
                                        drawDiamondQuilt(
                                            cellPx = 22.dp.toPx(),
                                            creaseColor = Color(0xFFCBB9A2),
                                            highlightColor = Color.White,
                                            dotColor = Color(0xFFBBA78E),
                                            alphaScale = 0.72f
                                        )
                                    }
                                    drawInsetStitch(
                                        insetPx = 3.5.dp.toPx(),
                                        cornerRadiusPx = 19.dp.toPx(),
                                        color = lavStitch.copy(alpha = 0.75f),
                                        strokeWidthPx = 1.dp.toPx()
                                    )
                                }
                                .border(1.3.dp, lavBorder, activeShape)
                        } else {
                            Modifier.clip(activeShape)
                        }
                    )
                    .testTag("${testTagPrefix}_$index")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = lavCrease),
                        onClick = { onSelect(index) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontFamily = NunitoFontFamily,
                    fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Stitched warm-cream card with subtle linen gradient, drop shadow, tan border, inset dashed stitching,
 * and optional subtle right-side diamond quilt detail (for the Pet Store banner).
 */
@Composable
fun StitchedCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    selectedLavender: Boolean = false,
    showCornerQuilt: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val bgTop = if (selectedLavender) AppColors.lavenderTop else AppColors.card
    val bgBot = if (selectedLavender) AppColors.lavenderBottom else AppColors.cardBottom
    val outerBorder = if (selectedLavender) AppColors.lavenderBorder else AppColors.border
    val stitchColor = if (selectedLavender) AppColors.lavenderStitch else AppColors.stitch
    val shadowColor = AppColors.shadowWarm

    Column(
        modifier = modifier
            .shadow(elevation = 4.dp, shape = shape, spotColor = shadowColor, ambientColor = shadowColor)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(bgTop, bgBot)))
            .drawBehind {
                if (showCornerQuilt) {
                    clipRect(left = size.width * 0.62f, top = 0f, right = size.width, bottom = size.height) {
                        drawDiamondQuilt(
                            cellPx = 22.dp.toPx(),
                            creaseColor = Color(0xFFCBB9A2),
                            highlightColor = Color.White,
                            dotColor = Color(0xFFBBA78E),
                            alphaScale = 0.65f
                        )
                    }
                }
                // Soft inner top highlight
                drawLine(
                    color = Color.White.copy(alpha = 0.7f),
                    start = Offset(cornerRadius.toPx(), 1.dp.toPx()),
                    end = Offset(size.width - cornerRadius.toPx(), 1.dp.toPx()),
                    strokeWidth = 1.2.dp.toPx()
                )
                drawInsetStitch(
                    insetPx = 4.5.dp.toPx(),
                    cornerRadiusPx = cornerRadius.toPx(),
                    color = stitchColor.copy(alpha = 0.85f)
                )
            }
            .border(1.2.dp, outerBorder, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Plush diamond-quilted lavender card used for the featured active pet hero card & Customize stage.
 */
@Composable
fun QuiltedLavenderCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val top = AppColors.lavenderTop
    val bot = AppColors.lavenderBottom
    val border = AppColors.lavenderBorder
    val stitch = AppColors.lavenderStitch
    val crease = AppColors.lavenderCrease
    val shadow = AppColors.shadowWarm

    Box(
        modifier = modifier
            .shadow(elevation = 6.dp, shape = shape, spotColor = shadow, ambientColor = shadow)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(top, bot)))
            .drawBehind {
                clipRect {
                    drawDiamondQuilt(
                        cellPx = 28.dp.toPx(),
                        creaseColor = crease,
                        highlightColor = Color.White,
                        dotColor = stitch,
                        alphaScale = 0.9f
                    )
                }
                drawInsetStitch(
                    insetPx = 5.dp.toPx(),
                    cornerRadiusPx = cornerRadius.toPx(),
                    color = stitch.copy(alpha = 0.85f),
                    strokeWidthPx = 1.1.dp.toPx()
                )
            }
            .border(1.3.dp, border, shape)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Softly recessed warm cream sub-card (matches Size/Opacity sliders and Behaviour toggle rows).
 */
@Composable
fun RecessedSubCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val border = AppColors.border
    val shadow = AppColors.shadowWarm

    Column(
        modifier = modifier
            .shadow(elevation = 2.dp, shape = shape, spotColor = shadow, ambientColor = shadow)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFFFCF8F0), Color(0xFFF3EBDC))))
            .border(1.dp, border.copy(alpha = 0.85f), shape)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Warm peach notification / permission banner card matching the reference notification card.
 */
@Composable
fun PeachBannerCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val top = AppColors.peachTop
    val bot = AppColors.peachBottom
    val border = AppColors.peachBorder
    val shadow = AppColors.shadowWarm

    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(elevation = 3.dp, shape = shape, spotColor = shadow, ambientColor = shadow)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(top, bot)))
            .border(1.1.dp, border, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * Pillowy tactile pill button (Cream, Lavender, or Peach variants) with soft 3D sheen and min 48.dp touch target.
 */
enum class PillTone { Cream, Lavender, Peach, Danger }

@Composable
fun TactilePillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: PillTone = PillTone.Cream,
    enabled: Boolean = true,
    stitched: Boolean = false,
    minHeight: Dp = 38.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val top = when (tone) {
        PillTone.Cream -> Color(0xFFFFFDF8)
        PillTone.Lavender -> Color(0xFFF3EFFB)
        PillTone.Peach -> Color(0xFFFFF6F0)
        PillTone.Danger -> Color(0xFFFDF0F0)
    }
    val bot = when (tone) {
        PillTone.Cream -> Color(0xFFF1E8D8)
        PillTone.Lavender -> Color(0xFFE0D6F2)
        PillTone.Peach -> Color(0xFFF7E2D6)
        PillTone.Danger -> Color(0xFFF6DADA)
    }
    val borderColor = when (tone) {
        PillTone.Cream -> AppColors.border
        PillTone.Lavender -> AppColors.lavenderBorder
        PillTone.Peach -> AppColors.peachBorder
        PillTone.Danger -> AppColors.danger.copy(alpha = 0.5f)
    }
    val stitchColor = when (tone) {
        PillTone.Lavender -> AppColors.lavenderStitch
        else -> AppColors.stitch
    }

    Row(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = minHeight)
            .shadow(elevation = if (enabled) 2.5.dp else 0.dp, shape = shape, spotColor = AppColors.shadowWarm)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(top, bot)))
            .then(
                if (stitched) {
                    Modifier.drawBehind {
                        drawInsetStitch(
                            insetPx = 3.dp.toPx(),
                            cornerRadiusPx = 14.dp.toPx(),
                            color = stitchColor.copy(alpha = 0.75f),
                            strokeWidthPx = 0.9.dp.toPx()
                        )
                    }
                } else Modifier
            )
            .border(1.1.dp, borderColor, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * Tactile rounded-square icon button (Back arrow, Gear icon) with pillowy 3D cream/lavender bevel.
 */
@Composable
fun TactileIconSquareButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    lavender: Boolean = false,
    testTag: String? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(11.dp)
    val top = if (lavender) Color(0xFFF6F2FC) else Color(0xFFFFFDF8)
    val bot = if (lavender) Color(0xFFE4DCF3) else Color(0xFFF0E7D7)
    val borderColor = if (lavender) AppColors.lavenderBorder else AppColors.border

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 24.dp),
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .shadow(elevation = 2.5.dp, shape = shape, spotColor = AppColors.shadowWarm)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(top, bot)))
                .border(1.1.dp, borderColor, shape),
            contentAlignment = Alignment.Center,
            content = content
        )
    }
}

/**
 * Tactile stitched choice chip (Off / Rare / Normal / Often, Saver / Balanced / Lively, etc.).
 */
@Composable
fun StitchedChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    val top = if (selected) Color(0xFFEEE8F9) else Color(0xFFFFFDF8)
    val bot = if (selected) Color(0xFFDDD2F1) else Color(0xFFF2E9DA)
    val borderColor = if (selected) AppColors.lavenderBorder else AppColors.border
    val stitchColor = AppColors.lavenderStitch
    val textColor = if (selected) AppColors.lavenderInk else AppColors.onBackground

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 36.dp)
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
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = NunitoFontFamily,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = textColor,
            maxLines = 1
        )
    }
}

/**
 * Custom pillowy tactile toggle switch (warm beige OFF, plush lavender-indigo ON, glossy cream thumb).
 */
@Composable
fun TactileSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val trackW = 54.dp
    val trackH = 30.dp
    val thumbSize = 24.dp
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) trackW - thumbSize - 3.dp else 3.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "switchThumb"
    )
    val trackStart by animateColorAsState(
        targetValue = if (checked) AppColors.switchOnStart else Color(0xFFD5C9B6),
        label = "switchTrackStart"
    )
    val trackEnd by animateColorAsState(
        targetValue = if (checked) AppColors.switchOnEnd else AppColors.switchOff,
        label = "switchTrackEnd"
    )
    val trackBorder by animateColorAsState(
        targetValue = if (checked) Color(0xFF5D51A8) else Color(0xFFC5B6A0),
        label = "switchBorder"
    )

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 54.dp, minHeight = 48.dp)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 26.dp),
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) }
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = trackW, height = trackH)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(trackStart, trackEnd)))
                .border(1.1.dp, trackBorder, CircleShape)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = thumbOffset)
                    .size(thumbSize)
                    .shadow(3.dp, CircleShape, spotColor = Color(0x443B2E26))
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF3EBDD))))
                    .border(0.9.dp, Color(0xFFD8CBB8), CircleShape)
            )
        }
    }
}

/**
 * Custom tactile lavender-track slider with recessed beige groove, vertical tick marks,
 * and a circular stitched cream knob — matching Size, Opacity, and Bubble time in the reference UI.
 */
@Composable
fun TactileSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    tickCount: Int = 9
) {
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentRange by rememberUpdatedState(valueRange)
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    val trackUnfilled = Color(0xFFE6DAC7)
    val trackBorder = Color(0xFFCDBEA8)
    val fillStart = AppColors.sliderFillStart
    val fillEnd = AppColors.sliderFillEnd
    val tickColor = Color(0xFFB5A48F)
    val knobBorder = Color(0xFFCBBBA4)

    fun updateFromX(xPx: Float) {
        val pad = 13f
        val usable = (trackWidthPx - pad * 2f).coerceAtLeast(1f)
        val f = ((xPx - pad) / usable).coerceIn(0f, 1f)
        val r = currentRange
        currentOnChange(r.start + f * (r.endInclusive - r.start))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { offset -> updateFromX(offset.x) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset -> updateFromX(offset.x) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        updateFromX(change.position.x)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val knobR = 12.5.dp.toPx()
            val trackH = 10.dp.toPx()
            val trackLeft = knobR
            val trackRight = size.width - knobR
            val trackW = (trackRight - trackLeft).coerceAtLeast(1f)
            val cy = size.height / 2f
            val topY = cy - trackH / 2f
            val corner = CornerRadius(trackH / 2f, trackH / 2f)

            // Recessed track groove
            drawRoundRect(
                color = trackUnfilled,
                topLeft = Offset(trackLeft, topY),
                size = Size(trackW, trackH),
                cornerRadius = corner
            )

            // Lavender filled segment
            val fillW = (trackW * fraction).coerceAtLeast(0f)
            if (fillW > 1f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(fillStart, fillEnd),
                        startX = trackLeft,
                        endX = trackLeft + fillW
                    ),
                    topLeft = Offset(trackLeft, topY),
                    size = Size(fillW, trackH),
                    cornerRadius = corner
                )
            }

            // Track border
            drawRoundRect(
                color = trackBorder,
                topLeft = Offset(trackLeft, topY),
                size = Size(trackW, trackH),
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx())
            )

            // Subtle vertical tick marks
            val ticks = tickCount.coerceAtLeast(2)
            for (i in 0 until ticks) {
                val tx = trackLeft + (trackW * i / (ticks - 1).toFloat())
                val tickH = 4.5.dp.toPx()
                drawLine(
                    color = tickColor.copy(alpha = 0.65f),
                    start = Offset(tx, cy - tickH / 2f),
                    end = Offset(tx, cy + tickH / 2f),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // Circular pillowy cream knob with inner ring
            val kx = trackLeft + trackW * fraction
            drawCircle(
                color = Color(0x285B4631),
                radius = knobR + 0.5.dp.toPx(),
                center = Offset(kx, cy + 1.8.dp.toPx())
            )
            drawCircle(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFFFFFFFF), Color(0xFFF0E6D6)),
                    startY = cy - knobR,
                    endY = cy + knobR
                ),
                radius = knobR,
                center = Offset(kx, cy)
            )
            drawCircle(
                color = knobBorder,
                radius = knobR,
                center = Offset(kx, cy),
                style = Stroke(width = 1.2.dp.toPx())
            )
            drawCircle(
                color = Color(0xFFDCCEB9),
                radius = knobR - 3.5.dp.toPx(),
                center = Offset(kx, cy),
                style = Stroke(width = 0.9.dp.toPx())
            )
        }
    }
}

/**
 * Reusable section card compatible with existing screens (styled with StitchedCard).
 */
@Composable
internal fun PetSettingsCard(
    title: String? = null,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    StitchedCard(modifier = modifier.fillMaxWidth()) {
        if (title != null) {
            Text(
                text = title,
                fontFamily = NunitoFontFamily,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.onBackground
            )
        }
        if (subtitle != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontFamily = JakartaFontFamily,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                color = AppColors.textSecondary
            )
        }
        if (title != null || subtitle != null) Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
internal fun PetSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    testTag: String? = null,
    onValueChange: (Float) -> Unit
) {
    val ticks = if (steps > 0) (steps + 2).coerceIn(4, 15) else 9
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                fontFamily = NunitoFontFamily,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.onBackground
            )
            Text(
                text = valueText,
                fontFamily = NunitoFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.lavenderInk
            )
        }
        Spacer(Modifier.height(2.dp))
        TactileSlider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            tickCount = ticks,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
        )
    }
}

@Composable
internal fun PetSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    testTag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    RecessedSubCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = title,
                    fontFamily = NunitoFontFamily,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontFamily = JakartaFontFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 15.5.sp,
                        color = AppColors.textSecondary
                    )
                }
            }
            TactileSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
            )
        }
    }
}

/**
 * Collapsible stitched cream card with header summary, optional lavender pill badge,
 * and smooth animated expansion for Tab 2 utility sections.
 */
@Composable
internal fun ExpandableQuiltedSectionCard(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    testTag: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    StitchedCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 44.dp)
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
                .clickable(role = Role.Button, onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        fontFamily = NunitoFontFamily,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.onBackground,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!badgeText.isNullOrBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(AppColors.lavenderTop)
                                .border(1.dp, AppColors.lavenderBorder, CircleShape)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = badgeText,
                                fontFamily = NunitoFontFamily,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.lavenderInk,
                                maxLines = 1
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = summary,
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = AppColors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (expanded) "▲" else "▼",
                fontFamily = NunitoFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.lavenderInk,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
        androidx.compose.animation.AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                content = content
            )
        }
    }
}
