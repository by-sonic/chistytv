package ru.bysonic.chistytv.ui

import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.bysonic.chistytv.MainViewModel
import ru.bysonic.chistytv.Screen
import ru.bysonic.chistytv.core.TvSession
import ru.bysonic.chistytv.ui.theme.C

@Composable
fun HomeScreen(vm: MainViewModel) {
  val info = vm.info ?: return
  val session = vm.session
  Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
      Spacer(Modifier.height(28.dp))
      // Телевизор: что подключено, без украшений
      Text("Подключено", style = MaterialTheme.typography.labelMedium, color = C.Ok)
      Spacer(Modifier.height(2.dp))
      Text(info.title, style = MaterialTheme.typography.headlineSmall, color = C.Text)
      Spacer(Modifier.height(6.dp))
      val facts = buildList {
        add("Android ${info.android}")
        addAll(vm.platformNames.ifEmpty { listOf("общие правила Android TV") })
        add("приложений ${info.installed.size}")
        if (info.disabled.isNotEmpty()) add("отключено ${info.disabled.size}")
      }
      Text(facts.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = C.TextDim)

      if (vm.lostConnection) {
        Spacer(Modifier.height(16.dp))
        Panel(Modifier.fillMaxWidth(), onClick = { vm.reconnectAfterLoss() }, border = C.Fail) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.WarningAmber, null, tint = C.Fail)
            Spacer(Modifier.width(12.dp))
            Text("Связь с телевизором пропала. Нажмите, чтобы переподключиться", color = C.Text, style = MaterialTheme.typography.bodyMedium)
          }
        }
      }

      Spacer(Modifier.height(28.dp))
      val plan = session?.plan().orEmpty()
      SectionTitle("Начните с чистки")
      RowGroup({
        ActionRow(
          Icons.Rounded.CleaningServices, "Убрать рекламу и мусор",
          planSummary(plan.count { it.action == "disable" }, plan.count { it.action == "ask" }),
        ) { vm.openClean() }
      })
      Spacer(Modifier.height(24.dp))
      SectionTitle("Ещё")
      RowGroup(
        {
            ActionRow(
              Icons.Rounded.SmartDisplay, "YouTube без тормозов", "SmartTube без рекламы и VPN Happ на телевизор",
              if (session?.smartTubeCurrent == true) "SmartTube уже стоит" else null,
            ) { vm.go(Screen.YouTube) }
          },
          {
            ActionRow(
              Icons.Rounded.Dashboard, "Новый главный экран",
              session?.launcherName?.let { "$it: без рекламных рядов" } ?: "Главный экран без рекламных рядов",
              if (session?.launcherInstalled == true) "Установлен" else null,
            ) { vm.go(Screen.Launcher) }
          },
          { ActionRow(Icons.Rounded.Keyboard, "Клавиатура", "Gboard или LeanKey вместо штатной: видно, какая кнопка выбрана") { vm.openKeyboard() } },
          { ActionRow(Icons.Rounded.Shield, "Блокировка рекламы через DNS", "AdGuard DNS режет рекламу и трекеры в приложениях") { vm.openDns() } },
      )
      Spacer(Modifier.height(24.dp))
      SectionTitle("Если что-то пошло не так")
      RowGroup(
          { ActionRow(Icons.Rounded.Replay, "Вернуть как было", "Включить всё, что менял ЧистыйТВ") { vm.openRestore() } },
          { ActionRow(Icons.Rounded.BugReport, "Отчёт о телевизоре", "Соберёт данные для разработчика") { vm.openReport() } },
      )
      Spacer(Modifier.height(20.dp))
      Hint(
        "Когда закончите, выключите на ТВ «Отладку по сети» и «Отладку по USB»: пока они включены, порт ${if (vm.connectTarget.endsWith(":5555")) "5555" else "отладки"} открыт для всей домашней сети.",
        Icons.Rounded.Shield, C.Warn,
      )
      Spacer(Modifier.height(16.dp))
      SecondaryButton("Отключиться", { vm.disconnect() }, Modifier.fillMaxWidth(), Icons.Rounded.LinkOff)
      Spacer(Modifier.height(20.dp))
    }
  }
}

/** Русские окончания: 1 сервис, 2 сервиса, 5 сервисов */
fun plural(n: Int, one: String, few: String, many: String): String {
  val m10 = n % 10
  val m100 = n % 100
  return when {
    m10 == 1 && m100 != 11 -> one
    m10 in 2..4 && m100 !in 12..14 -> few
    else -> many
  }
}

fun planSummary(ads: Int, apps: Int): String {
  val parts = buildList {
    if (ads > 0) add("$ads ${plural(ads, "рекламный сервис", "рекламных сервиса", "рекламных сервисов")}")
    if (apps > 0) add("$apps ${plural(apps, "лишнее приложение", "лишних приложения", "лишних приложений")}")
  }
  return if (parts.isEmpty()) "Известного мусора не видно, или он уже отключён" else "Нашёл " + parts.joinToString(" и ")
}

/** Пояснения к результатам — общие для экранов */
fun dnsText(r: TvSession.DnsResult): String = when (r) {
  TvSession.DnsResult.ENABLED -> "AdGuard DNS работает"
  TvSession.DnsResult.ENABLED_UNCHECKED -> "Включено без проверки"
  TvSession.DnsResult.ROLLED_BACK -> "Сеть не пропускает DNS-over-TLS, вернул как было"
  TvSession.DnsResult.TOO_OLD -> "Нужен Android 9 и новее"
}
