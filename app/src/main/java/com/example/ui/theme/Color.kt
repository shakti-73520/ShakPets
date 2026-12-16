/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Tactile Quilted Cream & Soft Lavender palette for the standalone Pet Companion UI.
 */
data class PetAppColors(
    val primary: Color,
    val secondary: Color,
    val background: Color,
    val backgroundDeep: Color,
    val headerBg: Color,
    val surface: Color,
    val card: Color,
    val cardBottom: Color,
    val recessed: Color,
    val onBackground: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val border: Color,
    val stitch: Color,
    val shadowWarm: Color,
    val lavenderTop: Color,
    val lavenderBottom: Color,
    val lavenderBorder: Color,
    val lavenderStitch: Color,
    val lavenderCrease: Color,
    val lavenderInk: Color,
    val peachTop: Color,
    val peachBottom: Color,
    val peachBorder: Color,
    val peachButton: Color,
    val switchOff: Color,
    val switchOnStart: Color,
    val switchOnEnd: Color,
    val sliderFillStart: Color,
    val sliderFillEnd: Color,
    val fill: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val info: Color
)

private val QuiltedLightColors = PetAppColors(
    primary = Color(0xFF7264BE),
    secondary = Color(0xFF5D50A8),
    background = Color(0xFFFAF5EC),
    backgroundDeep = Color(0xFFF3EBDC),
    headerBg = Color(0xFFF8F2E6),
    surface = Color(0xFFFCF8F0),
    card = Color(0xFFFCF8F0),
    cardBottom = Color(0xFFF4ECDE),
    recessed = Color(0xFFEAE0D0),
    onBackground = Color(0xFF3A2E26),
    textSecondary = Color(0xFF6B5D51),
    textMuted = Color(0xFF8C7D6E),
    border = Color(0xFFD7C8B3),
    stitch = Color(0xFFCBB89F),
    shadowWarm = Color(0x2268523A),
    lavenderTop = Color(0xFFEEE8F7),
    lavenderBottom = Color(0xFFDDD2EE),
    lavenderBorder = Color(0xFFB3A2D0),
    lavenderStitch = Color(0xFF9C89C2),
    lavenderCrease = Color(0xFFC7B8DE),
    lavenderInk = Color(0xFF473A6B),
    peachTop = Color(0xFFFCEAE0),
    peachBottom = Color(0xFFF4D9CA),
    peachBorder = Color(0xFFDFC0AE),
    peachButton = Color(0xFFFCF1EA),
    switchOff = Color(0xFFDDD2C1),
    switchOnStart = Color(0xFF877CD4),
    switchOnEnd = Color(0xFF6A5FB9),
    sliderFillStart = Color(0xFFD4C9EE),
    sliderFillEnd = Color(0xFFB2A2DC),
    fill = Color(0xFFF2EAD9),
    success = Color(0xFF3E8B5B),
    warning = Color(0xFFB66A1D),
    danger = Color(0xFFC54848),
    info = Color(0xFF5E6FD1)
)

val QuiltedPetColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF7264BE),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEAE2F6),
    onPrimaryContainer = Color(0xFF3F3263),
    secondary = Color(0xFF8D7B68),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF2E8D8),
    onSecondaryContainer = Color(0xFF42342A),
    tertiary = Color(0xFFD99A7E),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFFAF5EC),
    onBackground = Color(0xFF3A2E26),
    surface = Color(0xFFFCF8F0),
    onSurface = Color(0xFF3A2E26),
    surfaceVariant = Color(0xFFEFE6D7),
    onSurfaceVariant = Color(0xFF6B5D51),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFCF8F0),
    surfaceContainer = Color(0xFFF7F0E3),
    surfaceContainerHigh = Color(0xFFEFE6D7),
    surfaceContainerHighest = Color(0xFFE5DAC7),
    outline = Color(0xFFCBB89F),
    outlineVariant = Color(0xFFDFD2BE),
    error = Color(0xFFC54848),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFCE8E8),
    onErrorContainer = Color(0xFF7D2323)
)

val LocalAppColors = staticCompositionLocalOf { QuiltedLightColors }

object AppColors {
    val current: PetAppColors
        @Composable get() = LocalAppColors.current

    val primary: Color @Composable get() = LocalAppColors.current.primary
    val secondary: Color @Composable get() = LocalAppColors.current.secondary
    val background: Color @Composable get() = LocalAppColors.current.background
    val backgroundDeep: Color @Composable get() = LocalAppColors.current.backgroundDeep
    val headerBg: Color @Composable get() = LocalAppColors.current.headerBg
    val surface: Color @Composable get() = LocalAppColors.current.surface
    val card: Color @Composable get() = LocalAppColors.current.card
    val cardBottom: Color @Composable get() = LocalAppColors.current.cardBottom
    val recessed: Color @Composable get() = LocalAppColors.current.recessed
    val onBackground: Color @Composable get() = LocalAppColors.current.onBackground
    val textSecondary: Color @Composable get() = LocalAppColors.current.textSecondary
    val textMuted: Color @Composable get() = LocalAppColors.current.textMuted
    val border: Color @Composable get() = LocalAppColors.current.border
    val stitch: Color @Composable get() = LocalAppColors.current.stitch
    val shadowWarm: Color @Composable get() = LocalAppColors.current.shadowWarm
    val lavenderTop: Color @Composable get() = LocalAppColors.current.lavenderTop
    val lavenderBottom: Color @Composable get() = LocalAppColors.current.lavenderBottom
    val lavenderBorder: Color @Composable get() = LocalAppColors.current.lavenderBorder
    val lavenderStitch: Color @Composable get() = LocalAppColors.current.lavenderStitch
    val lavenderCrease: Color @Composable get() = LocalAppColors.current.lavenderCrease
    val lavenderInk: Color @Composable get() = LocalAppColors.current.lavenderInk
    val peachTop: Color @Composable get() = LocalAppColors.current.peachTop
    val peachBottom: Color @Composable get() = LocalAppColors.current.peachBottom
    val peachBorder: Color @Composable get() = LocalAppColors.current.peachBorder
    val peachButton: Color @Composable get() = LocalAppColors.current.peachButton
    val switchOff: Color @Composable get() = LocalAppColors.current.switchOff
    val switchOnStart: Color @Composable get() = LocalAppColors.current.switchOnStart
    val switchOnEnd: Color @Composable get() = LocalAppColors.current.switchOnEnd
    val sliderFillStart: Color @Composable get() = LocalAppColors.current.sliderFillStart
    val sliderFillEnd: Color @Composable get() = LocalAppColors.current.sliderFillEnd
    val fill: Color @Composable get() = LocalAppColors.current.fill
    val success: Color @Composable get() = LocalAppColors.current.success
    val warning: Color @Composable get() = LocalAppColors.current.warning
    val danger: Color @Composable get() = LocalAppColors.current.danger
    val info: Color @Composable get() = LocalAppColors.current.info
}

@Composable
internal fun ProvidePetAppColors(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalAppColors provides QuiltedLightColors,
        content = content
    )
}
