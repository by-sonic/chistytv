package ru.bysonic.chistytv.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

private fun scheme(p: Palette, dark: Boolean) = if (dark) {
  darkColorScheme(
    primary = p.accent, onPrimary = p.onAccent, primaryContainer = p.accentSoft, onPrimaryContainer = p.text,
    secondary = p.accent, onSecondary = p.onAccent,
    background = p.bg, onBackground = p.text, surface = p.surface, onSurface = p.text,
    surfaceVariant = p.sunken, onSurfaceVariant = p.text2,
    surfaceContainerLowest = p.bg, surfaceContainerLow = p.surface, surfaceContainer = p.surface,
    surfaceContainerHigh = p.surface, surfaceContainerHighest = p.sunken,
    outline = p.field, outlineVariant = p.line, error = p.fail,
  )
} else {
  lightColorScheme(
    primary = p.accent, onPrimary = p.onAccent, primaryContainer = p.accentSoft, onPrimaryContainer = p.text,
    secondary = p.accent, onSecondary = p.onAccent,
    background = p.bg, onBackground = p.text, surface = p.surface, onSurface = p.text,
    surfaceVariant = p.sunken, onSurfaceVariant = p.text2,
    surfaceContainerLowest = p.surface, surfaceContainerLow = p.surface, surfaceContainer = p.surface,
    surfaceContainerHigh = p.surface, surfaceContainerHighest = p.sunken,
    outline = p.field, outlineVariant = p.line, error = p.fail,
  )
}

/** Светлая или тёмная — как в системе телефона */
@Composable
fun ChistyTVTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
  val palette = if (dark) DarkPalette else LightPalette
  CompositionLocalProvider(LocalPalette provides palette) {
    MaterialTheme(colorScheme = scheme(palette, dark), typography = AppTypography, content = content)
  }
}
