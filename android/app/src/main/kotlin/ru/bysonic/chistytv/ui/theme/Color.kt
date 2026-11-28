package ru.bysonic.chistytv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Цвета по ролям. Тёплые нейтральные, один акцент — для действий и того, что уже сделано.
 * Контраст: основной и вторичный текст ≥ 4.5:1 к фону и панели, рамки полей и флажков ≥ 3:1.
 */
@Immutable
data class Palette(
  val bg: Color,
  /** Панель со списком или блоком */
  val surface: Color,
  /** Утопленный фон: журнал, подсказка, неактивная кнопка */
  val sunken: Color,
  /** Разделители и рамки панелей */
  val line: Color,
  /** Рамки полей, флажков, второстепенных кнопок */
  val field: Color,
  val text: Color,
  val text2: Color,
  val text3: Color,
  val accent: Color,
  val onAccent: Color,
  val accentSoft: Color,
  val ok: Color,
  val warn: Color,
  val fail: Color,
  val info: Color,
)

val LightPalette = Palette(
  bg = Color(0xFFF3F2EE),
  surface = Color(0xFFFFFFFF),
  sunken = Color(0xFFEAE8E2),
  line = Color(0xFFDDDAD2),
  field = Color(0xFF8B877E),
  text = Color(0xFF1D1C19),
  text2 = Color(0xFF55524B),
  text3 = Color(0xFF6C6961),
  accent = Color(0xFF1A6A4B),
  onAccent = Color(0xFFFFFFFF),
  accentSoft = Color(0xFFDCEDE4),
  ok = Color(0xFF1A6A4B),
  warn = Color(0xFF8A5300),
  fail = Color(0xFFB3261E),
  info = Color(0xFF2D5C8A),
)

val DarkPalette = Palette(
  bg = Color(0xFF131412),
  surface = Color(0xFF1C1D1A),
  sunken = Color(0xFF252622),
  line = Color(0xFF33342F),
  field = Color(0xFF75766E),
  text = Color(0xFFECEBE6),
  text2 = Color(0xFFB3B1A8),
  text3 = Color(0xFF8F8D85),
  accent = Color(0xFF5FC594),
  onAccent = Color(0xFF0B1F15),
  accentSoft = Color(0xFF1E3329),
  ok = Color(0xFF5FC594),
  warn = Color(0xFFE5A845),
  fail = Color(0xFFF28B82),
  info = Color(0xFF8AB4F8),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

/** Короткий доступ к цветам текущей темы: C.Text, C.Accent… */
object C {
  val Bg: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.bg
  val Surface: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surface
  val Sunken: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.sunken
  val Line: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.line
  val Field: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.field
  val Text: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.text
  val TextDim: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.text2
  val TextMuted: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.text3
  val Accent: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accent
  val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.onAccent
  val AccentSoft: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accentSoft
  val Ok: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.ok
  val Warn: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.warn
  val Fail: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.fail
  val Info: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.info
}
