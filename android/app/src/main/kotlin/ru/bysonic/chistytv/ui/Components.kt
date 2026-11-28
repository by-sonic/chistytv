package ru.bysonic.chistytv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.bysonic.chistytv.core.Line
import ru.bysonic.chistytv.core.Tone
import ru.bysonic.chistytv.ui.theme.C
import ru.bysonic.chistytv.ui.theme.LocalPalette

/** Радиусы: 10 — кнопки и поля, 14 — панели */
val ControlShape = RoundedCornerShape(10.dp)
val PanelShape = RoundedCornerShape(14.dp)

@Composable
fun AppBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
  Box(modifier.fillMaxSize().background(C.Bg), content = content)
}

/** Главное действие экрана: залито акцентом. Во время работы — спиннер и прежняя подпись */
@Composable
fun PrimaryButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  enabled: Boolean = true,
  loading: Boolean = false,
) {
  Button(
    onClick = onClick,
    modifier = modifier.heightIn(min = 52.dp),
    enabled = enabled && !loading,
    shape = ControlShape,
    colors = ButtonDefaults.buttonColors(
      containerColor = C.Accent,
      contentColor = C.OnAccent,
      // Во время работы кнопка остаётся своего цвета, недоступная — читаемая, без прозрачности
      disabledContainerColor = if (loading) C.Accent else C.Sunken,
      disabledContentColor = if (loading) C.OnAccent else C.TextMuted,
    ),
    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
  ) {
    if (loading) {
      CircularProgressIndicator(Modifier.size(18.dp), color = C.OnAccent, strokeWidth = 2.dp)
      Spacer(Modifier.width(10.dp))
    } else if (icon != null) {
      Icon(icon, null, modifier = Modifier.size(20.dp))
      Spacer(Modifier.width(10.dp))
    }
    Text(text, style = MaterialTheme.typography.labelLarge)
  }
}

/** Второстепенное действие: рамка и текст. color — для предупреждающих действий */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color = C.Text, enabled: Boolean = true) {
  OutlinedButton(
    onClick = onClick,
    modifier = modifier.heightIn(min = 52.dp),
    enabled = enabled,
    shape = ControlShape,
    border = BorderStroke(1.dp, if (enabled) (if (color == C.Text) C.Field else color) else C.Line),
    colors = ButtonDefaults.outlinedButtonColors(contentColor = color, disabledContentColor = C.TextMuted),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
  ) {
    if (icon != null) {
      Icon(icon, null, modifier = Modifier.size(20.dp))
      Spacer(Modifier.width(8.dp))
    }
    Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
  }
}

/** Плоская панель: фон чуть светлее страницы и тонкая рамка. border — цвет рамки для выделенного состояния */
@Composable
fun Panel(
  modifier: Modifier = Modifier,
  border: Color? = null,
  padding: PaddingValues = PaddingValues(16.dp),
  onClick: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(
    modifier
      .clip(PanelShape)
      .background(C.Surface)
      .border(1.dp, border ?: C.Line, PanelShape)
      .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
      .padding(padding),
    content = content,
  )
}

/** Строка действия в списке: значок, название, пояснение, состояние справа */
@Composable
fun ActionRow(icon: ImageVector, title: String, subtitle: String, status: String? = null, onClick: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .heightIn(min = 64.dp)
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(icon, null, tint = C.TextDim, modifier = Modifier.size(24.dp))
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = C.Text)
      Spacer(Modifier.height(2.dp))
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = C.TextDim)
      if (status != null) {
        Spacer(Modifier.height(4.dp))
        Text(status, style = MaterialTheme.typography.labelMedium, color = C.Accent)
      }
    }
    Spacer(Modifier.width(8.dp))
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.TextMuted, modifier = Modifier.size(24.dp))
  }
}

/** Список строк в одной панели, с разделителями между ними */
@Composable
fun RowGroup(vararg rows: @Composable () -> Unit) {
  Panel(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
    rows.forEachIndexed { i, row ->
      row()
      if (i < rows.lastIndex) HorizontalDivider(Modifier.padding(start = 56.dp), color = C.Line)
    }
  }
}

/** Шапка экрана с кнопкой «назад» */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    if (onBack != null) {
      IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад", tint = C.Text) }
      Spacer(Modifier.width(4.dp))
    } else {
      Spacer(Modifier.width(16.dp))
    }
    Text(title, style = MaterialTheme.typography.titleLarge, color = C.Text)
  }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
  Text(text, style = MaterialTheme.typography.titleSmall, color = C.TextDim, modifier = modifier.padding(start = 2.dp, bottom = 8.dp))
}

/** Пояснение под шапкой экрана действия */
@Composable
fun Intro(text: String) {
  Text(text, style = MaterialTheme.typography.bodyLarge, color = C.TextDim)
  Spacer(Modifier.height(20.dp))
}

/** Значки журнала — те же, что печатает скрипт для компьютера */
@Composable
private fun toneMark(t: Tone): Pair<String, Color> = when (t) {
  Tone.OK -> "✔" to C.Ok
  Tone.WARN -> "!" to C.Warn
  Tone.FAIL -> "✖" to C.Fail
  Tone.HINT -> "›" to C.Info
  Tone.INFO -> " " to C.TextMuted
}

/** Журнал операции: строки появляются по мере работы, как в окне скрипта */
@Composable
fun LogPanel(lines: List<Line>, busy: Boolean, modifier: Modifier = Modifier) {
  AnimatedVisibility(lines.isNotEmpty() || busy, enter = fadeIn() + expandVertically()) {
    Column(
      modifier
        .fillMaxWidth()
        .clip(PanelShape)
        .background(C.Sunken)
        .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
      Text("Журнал", style = MaterialTheme.typography.labelMedium, color = C.TextMuted)
      Spacer(Modifier.height(6.dp))
      lines.forEach { l ->
        val (mark, color) = toneMark(l.tone)
        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
          Text(mark, color = color, fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(18.dp))
          Text(
            l.text,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            color = when (l.tone) {
              Tone.INFO -> C.TextDim
              Tone.FAIL -> C.Fail
              else -> C.Text
            },
          )
        }
      }
      if (busy) {
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(Modifier.size(14.dp), color = C.Accent, strokeWidth = 2.dp)
          Spacer(Modifier.width(8.dp))
          Text("работаю с телевизором…", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = C.TextDim)
        }
      }
    }
  }
}

/** Рисунок телевизора с окном «Разрешить отладку?» — чтобы было понятно, что искать на экране ТВ */
@Composable
fun TvConfirmIllustration(modifier: Modifier = Modifier) {
  val t = rememberInfiniteTransition(label = "tv")
  val blink by t.animateFloat(0.45f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "ok")
  val p = LocalPalette.current
  Box(modifier, contentAlignment = Alignment.Center) {
    Canvas(Modifier.fillMaxSize()) {
      val w = size.width
      val h = size.height
      val tvW = w * 0.86f
      val tvH = tvW * 0.58f
      val left = (w - tvW) / 2
      val top = (h - tvH) / 2 - h * 0.04f
      val stroke = 2.dp.toPx()
      drawRoundRect(p.surface, Offset(left, top), Size(tvW, tvH), CornerRadius(16f))
      drawRoundRect(p.field, Offset(left, top), Size(tvW, tvH), CornerRadius(16f), style = Stroke(stroke))
      // подставка
      drawRoundRect(p.field, Offset(w / 2 - tvW * 0.14f, top + tvH + 10f), Size(tvW * 0.28f, stroke * 2), CornerRadius(4f))
      // окно-диалог
      val dW = tvW * 0.6f
      val dH = tvH * 0.58f
      val dl = (w - dW) / 2
      val dt = top + (tvH - dH) / 2
      drawRoundRect(p.sunken, Offset(dl, dt), Size(dW, dH), CornerRadius(10f))
      drawRoundRect(p.text, Offset(dl + dW * 0.08f, dt + dH * 0.15f), Size(dW * 0.58f, dH * 0.08f), CornerRadius(4f))
      drawRoundRect(p.text3, Offset(dl + dW * 0.08f, dt + dH * 0.31f), Size(dW * 0.8f, dH * 0.05f), CornerRadius(3f))
      drawRoundRect(p.text3, Offset(dl + dW * 0.08f, dt + dH * 0.41f), Size(dW * 0.55f, dH * 0.05f), CornerRadius(3f))
      // флажок «Всегда»
      drawRoundRect(p.accent, Offset(dl + dW * 0.08f, dt + dH * 0.55f), Size(dH * 0.11f, dH * 0.11f), CornerRadius(3f))
      drawRoundRect(p.text2, Offset(dl + dW * 0.08f + dH * 0.16f, dt + dH * 0.58f), Size(dW * 0.4f, dH * 0.05f), CornerRadius(3f))
      // «Отмена» и мигающая «ОК»
      drawRoundRect(p.line, Offset(dl + dW * 0.28f, dt + dH * 0.75f), Size(dW * 0.3f, dH * 0.15f), CornerRadius(6f))
      drawRoundRect(p.accent.copy(alpha = blink), Offset(dl + dW * 0.62f, dt + dH * 0.75f), Size(dW * 0.3f, dH * 0.15f), CornerRadius(6f))
    }
  }
}

/** Подсказка или предупреждение: значок цвета смысла, текст основного цвета */
@Composable
fun Hint(text: String, icon: ImageVector = Icons.Rounded.Info, color: Color = C.Info, modifier: Modifier = Modifier) {
  Row(
    modifier
      .fillMaxWidth()
      .clip(ControlShape)
      .background(C.Sunken)
      .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Icon(icon, null, tint = color, modifier = Modifier.size(20.dp).padding(top = 1.dp))
    Spacer(Modifier.width(12.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium, color = C.Text)
  }
}

@Composable
fun Centered(text: String, modifier: Modifier = Modifier) {
  Text(text, modifier = modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = C.TextDim)
}

/** Колонка кнопок внизу экрана: всегда видна, над системной панелью */
@Composable
fun BottomActions(content: @Composable ColumnScope.() -> Unit) {
  Column(
    Modifier.fillMaxWidth().background(C.Bg).padding(horizontal = 20.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    content = content,
  )
}
