package ru.bysonic.chistytv.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import ru.bysonic.chistytv.R

/** Golos Text (OFL): хорошо нарисованная кириллица, начертания вырезаны из вариативного шрифта */
val Golos = FontFamily(
  Font(R.font.golos_regular, FontWeight.Normal),
  Font(R.font.golos_medium, FontWeight.Medium),
  Font(R.font.golos_semibold, FontWeight.SemiBold),
  Font(R.font.golos_bold, FontWeight.Bold),
)

private fun s(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0) =
  TextStyle(fontFamily = Golos, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.em)

/** Шкала: 13 / 15 / 17 / 20 / 26 / 32. Соседние уровни различаются и размером, и весом */
val AppTypography = Typography(
  displaySmall = s(32, 38, FontWeight.Bold, -0.02),
  headlineSmall = s(26, 32, FontWeight.Bold, -0.015),
  titleLarge = s(20, 26, FontWeight.SemiBold, -0.01),
  titleMedium = s(17, 23, FontWeight.SemiBold),
  titleSmall = s(15, 21, FontWeight.SemiBold),
  bodyLarge = s(17, 26),
  bodyMedium = s(15, 22),
  bodySmall = s(13, 19),
  labelLarge = s(16, 20, FontWeight.SemiBold),
  labelMedium = s(13, 17, FontWeight.Medium),
  labelSmall = s(12, 16, FontWeight.Medium),
)
