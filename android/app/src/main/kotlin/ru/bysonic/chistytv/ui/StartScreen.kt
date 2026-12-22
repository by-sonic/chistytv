package ru.bysonic.chistytv.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import ru.bysonic.chistytv.BuildConfig
import ru.bysonic.chistytv.MainViewModel
import ru.bysonic.chistytv.Screen
import ru.bysonic.chistytv.ui.theme.C

/** Как включить отладку — коротко по docs/ADB.md */
private data class Guide(val tab: String, val steps: List<String>, val note: String? = null)

private val guides = listOf(
  Guide(
    "Android TV",
    listOf(
      "Настройки → Система → Об устройстве",
      "7 раз нажмите «Сборка» — появится «Вы стали разработчиком»",
      "Назад → «Для разработчиков» → включите «Отладка по USB» и «Отладка по сети», если есть",
      "Нажмите «Найти телевизор» и подтвердите на ТВ «Разрешить отладку?» — отметьте «Всегда»",
    ),
    "Android 11+ без «Отладки по сети»: включите «Беспроводная отладка» и выберите в приложении «Подключение по коду». На части Xiaomi вместо «Сборки» нажимайте «Версия ядра».",
  ),
  Guide(
    "Яндекс ТВ",
    listOf(
      "Настройки → Настройки устройства → Об устройстве → 7 раз «Сборка» → «Для разработчиков» → «Отладка по USB»",
      "Нет пункта? Родной пульт ТВ: зажмите «Меню» ~1 сек, затем быстро ← ↑ ← ↑ и «Назад»",
      "Other options → ADB → On (или DEBUG → ADB ENABLE). Не открылось — попробуйте «Меню» → 1147 или «Источник» → 2580",
      "Меню с пульта не открывается: поставьте с флешки FactoryMenu (4PDA, версия под ваш Android) → DEBUG → ADB ENABLE",
      "Окна «Разрешить отладку?» нет — выключите ТВ из розетки на 10 секунд и подключитесь снова",
    ),
    "В сервисном меню не трогайте ничего, кроме ADB: остальные пункты могут дать чёрный экран. Подробно — docs/ADB.md на GitHub.",
  ),
  Guide(
    "Салют ТВ",
    listOf(
      "На ТВ: Настройки → Об устройстве — запишите ID устройства",
      "Sber Studio под тем же Сбер ID: Настройки сервисов → SmartApp → Мои устройства → добавьте и включите ADB",
      "Перезагрузите телевизор и нажмите «Найти телевизор»",
    ),
    "Sber SBX на Android 13: «Номер сборки» ×7 → «Отладка по Wi-Fi»; порт закрывается после каждой перезагрузки.",
  ),
  Guide(
    "Samsung, LG",
    listOf(
      "Tizen, webOS и VIDAA — это не Android: с ними ЧистыйТВ не работает",
      "Для YouTube без тормозов проще всего недорогая приставка на Android TV или VPN на роутере",
    ),
  ),
)

@Composable
fun StartScreen(vm: MainViewModel) {
  var tab by remember { mutableIntStateOf(0) }
  Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
      Spacer(Modifier.height(32.dp))
      Text("ЧистыйТВ", style = MaterialTheme.typography.displaySmall, color = C.Text)
      Spacer(Modifier.height(4.dp))
      Text("Чистка телевизора с телефона", style = MaterialTheme.typography.titleMedium, color = C.TextDim)
      Spacer(Modifier.height(16.dp))
      Text(
        "Уберёт рекламу и слежку, поставит YouTube без тормозов и чистый главный экран. Ничего не удаляется: всё возвращается одной кнопкой.",
        style = MaterialTheme.typography.bodyLarge,
        color = C.TextDim,
      )

      UpdateCard(vm)

      vm.lastTv?.let { (address, name) ->
        Spacer(Modifier.height(24.dp))
        Panel(Modifier.fillMaxWidth(), onClick = { vm.reconnectLast() }, padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.History, null, tint = C.TextDim, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
              Text("Продолжить с $name", style = MaterialTheme.typography.titleMedium, color = C.Text)
              Text(address, style = MaterialTheme.typography.bodySmall, color = C.TextDim)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.TextMuted)
          }
        }
      }

      Spacer(Modifier.height(28.dp))
      SectionTitle("Как включить отладку на телевизоре")
      Panel(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
          guides.forEachIndexed { i, g ->
            val on = i == tab
            // Вкладка: подпись и полоска акцента под выбранной, шириной с подпись
            Column(Modifier.clickable { tab = i }.padding(horizontal = 8.dp).padding(top = 14.dp).width(IntrinsicSize.Max)) {
              Text(g.tab, style = MaterialTheme.typography.titleSmall, color = if (on) C.Text else C.TextDim)
              Spacer(Modifier.height(10.dp))
              Box(Modifier.fillMaxWidth().height(2.dp).background(if (on) C.Accent else Color.Transparent))
            }
          }
        }
        HorizontalDivider(color = C.Line)
        AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "guide") { t ->
          Column(Modifier.padding(16.dp)) {
            guides[t].steps.forEachIndexed { i, s ->
              Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                Text("${i + 1}.", style = MaterialTheme.typography.bodyMedium, color = C.TextMuted, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(24.dp))
                Text(s, style = MaterialTheme.typography.bodyMedium, color = C.Text)
              }
            }
            guides[t].note?.let {
              Spacer(Modifier.height(8.dp))
              Text(it, style = MaterialTheme.typography.bodySmall, color = C.TextDim)
            }
          }
        }
      }

      if (vm.discovery.vpnActive()) {
        Spacer(Modifier.height(14.dp))
        Hint("На телефоне включён VPN. ЧистыйТВ попробует обойти его для домашней сети, но если телевизор не найдётся, выключите VPN на время настройки.", Icons.Rounded.VpnLock, C.Warn)
      }

      Spacer(Modifier.height(8.dp))
      var keyReset by remember { mutableStateOf(0) }
      Text(
        when (keyReset) {
          0 -> "Сбросить ключ подключения"
          1 -> "Точно сбросить? Телевизоры снова спросят «Разрешить отладку?»"
          else -> "Ключ сброшен. Старый отзовите на ТВ: «Для разработчиков» → «Отозвать авторизации отладки»."
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (keyReset == 1) C.Warn else C.TextDim,
        textDecoration = if (keyReset < 2) TextDecoration.Underline else null,
        modifier = Modifier
          .clickable(enabled = keyReset < 2) {
            if (keyReset == 1) vm.resetAdbKey()
            keyReset++
          }
          .padding(vertical = 12.dp),
      )
      Text(
        "Телефон и телевизор должны быть в одной Wi-Fi сети. Приложение говорит только с вашим ТВ и скачивает программы с их официальных страниц на GitHub.",
        style = MaterialTheme.typography.bodySmall,
        color = C.TextMuted,
      )
      val checking = vm.update is MainViewModel.Update.Checking
      Text(
        when (vm.update) {
          MainViewModel.Update.Checking -> "Версия ${BuildConfig.VERSION_NAME}. Проверяю обновления…"
          MainViewModel.Update.UpToDate -> "Версия ${BuildConfig.VERSION_NAME}, новее нет"
          else -> "Версия ${BuildConfig.VERSION_NAME}. Проверить обновления"
        },
        style = MaterialTheme.typography.bodySmall,
        color = C.TextDim,
        textDecoration = if (checking) null else TextDecoration.Underline,
        modifier = Modifier.clickable(enabled = !checking) { vm.checkUpdate(byHand = true) }.padding(vertical = 14.dp),
      )
      Spacer(Modifier.height(16.dp))
    }
    BottomActions {
      PrimaryButton("Найти телевизор", { vm.go(Screen.Search); vm.startScan() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Search)
    }
  }
}

/** Новая версия приложения: видно на стартовом экране, пока телевизор не подключён и ничего не прервётся */
@Composable
private fun UpdateCard(vm: MainViewModel) {
  val state = vm.update
  val context = LocalContext.current
  val release = when (state) {
    is MainViewModel.Update.Available -> state.release
    is MainViewModel.Update.Installing -> state.release
    is MainViewModel.Update.Failed -> state.release
    else -> null
  }
  if (release == null) {
    if (state is MainViewModel.Update.Failed) {
      Spacer(Modifier.height(20.dp))
      Hint(state.text, Icons.Rounded.WarningAmber, C.Warn)
    }
    return
  }
  val installing = state is MainViewModel.Update.Installing
  Spacer(Modifier.height(24.dp))
  Panel(Modifier.fillMaxWidth(), border = C.Accent) {
    Text("Вышла версия ${release.version}", style = MaterialTheme.typography.titleMedium, color = C.Text)
    Spacer(Modifier.height(4.dp))
    Text(
      when (state) {
        is MainViewModel.Update.Installing -> "Скачиваю и проверяю. Потом Android спросит, обновить ли приложение: после установки откройте ЧистыйТВ снова."
        is MainViewModel.Update.Failed -> state.text
        else -> "У вас ${BuildConfig.VERSION_NAME}. Скачаю с GitHub, проверю подпись и передам Android. На телевизоре ничего не изменится."
      },
      style = MaterialTheme.typography.bodyMedium,
      color = if (state is MainViewModel.Update.Failed) C.Fail else C.TextDim,
    )
    Spacer(Modifier.height(14.dp))
    PrimaryButton(if (state is MainViewModel.Update.Failed) "Попробовать ещё раз" else "Обновить", { vm.installUpdate(release) }, Modifier.fillMaxWidth(), Icons.Rounded.Download, enabled = !installing, loading = installing)
    Text(
      "Что нового",
      style = MaterialTheme.typography.bodyMedium,
      color = C.TextDim,
      textDecoration = TextDecoration.Underline,
      modifier = Modifier
        .clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        .padding(vertical = 14.dp),
    )
  }
}
