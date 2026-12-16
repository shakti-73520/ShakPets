/*
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

val LocalIsDarkTheme = staticCompositionLocalOf { false }

@Composable
fun AntiGemPetTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalIsDarkTheme provides false) {
        ProvidePetAppColors {
            MaterialTheme(
                colorScheme = QuiltedPetColorScheme,
                typography = Typography,
                content = content
            )
        }
    }
}
