package ru.bysonic.chistytv.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ru.bysonic.chistytv.MainViewModel
import ru.bysonic.chistytv.Screen
import ru.bysonic.chistytv.core.ApkSources
import ru.bysonic.chistytv.core.PackageEntry
import ru.bysonic.chistytv.core.TvSession
import ru.bysonic.chistytv.ui.theme.C

/** Общий каркас экрана действия: шапка, прокручиваемое содержимое, кнопка снизу */
@Composable
private fun ActionScaffold(title: String, vm: MainViewModel, bottom: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
  Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
    TopBar(title, onBack = { vm.back() })
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
      Spacer(Modifier.height(4.dp))
      content()
    }
    if (bottom != null) BottomActions(bottom)
  }
}

// ─── Чистка ─────────────────────────────────────────────────────────────

@Composable
fun CleanScreen(vm: MainViewModel) {
  val done = vm.cleanResult
  val recommended = vm.plan.filter { it.action == "disable" }
  val optional = vm.plan.filter { it.action == "ask" }
  val chosen = vm.plan.count { vm.selection[it.id] == true }
  ActionScaffold("Чистка", vm, bottom = {
    when {
      done != null -> {
        if (done.homeHint) SecondaryButton("Новый главный экран", { vm.go(Screen.Launcher) }, Modifier.fillMaxWidth(), Icons.Rounded.Dashboard)
        PrimaryButton("Готово", { vm.back() }, Modifier.fillMaxWidth(), Icons.Rounded.CheckCircle)
      }
      vm.plan.isEmpty() -> PrimaryButton("Назад", { vm.back() }, Modifier.fillMaxWidth())
      else -> PrimaryButton(if (chosen > 0) "Отключить $chosen" else "Ничего не выбрано", { vm.runClean() }, Modifier.fillMaxWidth(), Icons.Rounded.CleaningServices, enabled = chosen > 0 && !vm.busy, loading = vm.busy)
    }
  }) {
    Intro("Приложения не удаляются, а отключаются — всё возвращается кнопкой «Вернуть как было». Перед изменениями сохраню бэкап списка приложений и настроек.")
    if (vm.plan.isEmpty()) {
      Hint("Известного мусора не нашёл — или он уже отключён. Для редкой модели можно пройтись глубже с ИИ-ассистентом: PROMPT.md в репозитории.")
      return@ActionScaffold
    }
    if (done == null && !vm.busy) {
      if (recommended.isNotEmpty()) {
        SectionTitle("Безопасно отключить: реклама, слежка, фон (${recommended.size})")
        PackageList(recommended, vm)
        Spacer(Modifier.height(20.dp))
      }
      if (optional.isNotEmpty()) {
        SectionTitle("Ваши приложения: отметьте ненужные (${optional.size})")
        PackageList(optional, vm)
        Spacer(Modifier.height(20.dp))
      }
    }
    // Подсказку про лаунчер показываем карточкой ниже, в журнале она бы повторялась
    LogPanel(if (done?.homeHint == true) vm.log.filterNot { it.text.startsWith("Ряды с рекламой") } else vm.log, vm.busy)
    if (done?.homeHint == true) {
      Spacer(Modifier.height(12.dp))
      Hint("Ряды с рекламой на главном экране рисует сам штатный лаунчер — его не трогаем, иначе ТВ останется без главного экрана. Уберёт их «Новый главный экран».", Icons.Rounded.Dashboard)
    }
    Spacer(Modifier.height(12.dp))
  }
}

@Composable
private fun PackageList(items: List<PackageEntry>, vm: MainViewModel) {
  Panel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 6.dp)) {
    items.forEachIndexed { i, e ->
      val checked = vm.selection[e.id] == true
      Row(
        Modifier
          .fillMaxWidth()
          .clickable { vm.selection[e.id] = !checked }
          .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Checkbox(checked, { vm.selection[e.id] = it }, colors = CheckboxDefaults.colors(checkedColor = C.Accent, uncheckedColor = C.Field, checkmarkColor = C.OnAccent))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
          Text(e.title, style = MaterialTheme.typography.titleSmall, color = C.Text)
          if (e.note.isNotBlank()) Text(e.note, style = MaterialTheme.typography.bodySmall, color = C.TextDim)
          Text(e.id, style = MaterialTheme.typography.labelSmall, color = C.TextMuted, fontFamily = FontFamily.Monospace)
        }
      }
      if (i < items.lastIndex) HorizontalDivider(Modifier.padding(start = 60.dp), color = C.Line)
    }
  }
}

// ─── YouTube ────────────────────────────────────────────────────────────

@Composable
fun YouTubeScreen(vm: MainViewModel) {
  val s = vm.session ?: return
  @Suppress("UNUSED_VARIABLE") val tick = vm.info // перерисовать, когда обновятся сведения о ТВ
  val context = LocalContext.current
  var sub by rememberSaveable { mutableStateOf("") }
  var code by rememberSaveable { mutableStateOf("") }
  ActionScaffold("YouTube без тормозов", vm) {
    Intro("SmartTube — открытый клиент YouTube для ТВ: без рекламы, со SponsorBlock и 4K. Без VPN YouTube в России тормозит — поставим Happ и добавим вашу подписку.")

    StepCard(
      1, "SmartTube", if (s.smartTubeCurrent) "Установлен" else if (s.smartTubeInstalled.isNotEmpty()) "Старая сборка — не обновляется" else "Не установлен", s.smartTubeCurrent,
      if (s.smartTubeCurrent) null else { { PrimaryButton("Установить с GitHub", { vm.installSmartTube() }, Modifier.fillMaxWidth(), Icons.Rounded.Download, enabled = !vm.busy, loading = vm.busy) } },
    )
    Spacer(Modifier.height(12.dp))
    StepCard(
      2, "VPN-клиент Happ", if (s.happInstalled) "Установлен" else "Не установлен", s.happInstalled,
      if (s.happInstalled) null else { { PrimaryButton("Установить с GitHub", { vm.installHapp() }, Modifier.fillMaxWidth(), Icons.Rounded.Download, enabled = !vm.busy, loading = vm.busy) } },
    )
    Spacer(Modifier.height(12.dp))
    StepCard(3, "Подписка VPN", if (vm.happResult == TvSession.HappResult.Sent || vm.webImportSent) "Отправлена в Happ" else "Ссылка из вашего VPN-бота", vm.happResult == TvSession.HappResult.Sent || vm.webImportSent) {
      AppTextField(sub, { sub = it }, "https://…", KeyboardType.Uri, trailing = {
        IconButton({
          val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
          clip.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.let { sub = it.trim() }
        }) { Icon(Icons.Rounded.ContentPaste, "Вставить", tint = C.TextDim) }
      })
      Spacer(Modifier.height(10.dp))
      Row(
        Modifier.clip(ControlShape).clickable {
          context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(VPN_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(Icons.Rounded.VpnKey, null, tint = C.Info, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Нет VPN? $VPN_NAME, есть бесплатный пробный период", style = MaterialTheme.typography.bodyMedium, color = C.Info, textDecoration = TextDecoration.Underline)
      }
      Spacer(Modifier.height(12.dp))
      PrimaryButton("Отправить в Happ", { vm.sendSubscription(sub) }, Modifier.fillMaxWidth(), Icons.Rounded.Send, enabled = sub.isNotBlank() && s.happInstalled && !vm.busy)
      if (!s.happInstalled) Text("Сначала установите Happ", style = MaterialTheme.typography.bodySmall, color = C.TextMuted, modifier = Modifier.padding(top = 6.dp))
    }

    AnimatedVisibility(vm.happResult is TvSession.HappResult.Rejected && !vm.webImportSent) {
      Column {
        Spacer(Modifier.height(12.dp))
        Panel(Modifier.fillMaxWidth(), border = C.Warn) {
          Text("Запасной способ Happ для ТВ", style = MaterialTheme.typography.titleMedium, color = C.Text)
          Spacer(Modifier.height(6.dp))
          Text("В Happ на телевизоре выберите «Web Import» — появится код из пяти латинских букв или цифр. Ссылка подписки при этом пройдёт через сервер Happ (check.happ.su).", style = MaterialTheme.typography.bodyMedium, color = C.TextDim)
          Spacer(Modifier.height(12.dp))
          AppTextField(code, { code = it }, "Код с экрана Happ", KeyboardType.Ascii)
          Spacer(Modifier.height(12.dp))
          PrimaryButton("Отправить через сервер Happ", { vm.webImport(code, sub) }, Modifier.fillMaxWidth(), enabled = TvSession.happCode(code) != null && !vm.busy)
        }
      }
    }
    Spacer(Modifier.height(16.dp))
    LogPanel(vm.log, vm.busy)
    Spacer(Modifier.height(16.dp))
  }
}

@Composable
private fun StepCard(n: Int, title: String, status: String, done: Boolean, content: (@Composable ColumnScope.() -> Unit)? = null) {
  Panel(Modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(
        Modifier
          .size(28.dp)
          .clip(CircleShape)
          .then(if (done) Modifier.background(C.Accent) else Modifier.border(1.5.dp, C.Field, CircleShape)),
        contentAlignment = Alignment.Center,
      ) {
        if (done) Icon(Icons.Rounded.Check, null, tint = C.OnAccent, modifier = Modifier.size(18.dp))
        else Text("$n", style = MaterialTheme.typography.labelMedium, color = C.TextDim)
      }
      Spacer(Modifier.width(12.dp))
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = C.Text)
        Text(status, style = MaterialTheme.typography.bodySmall, color = if (done) C.Ok else C.TextDim)
      }
    }
    if (content != null) {
      Spacer(Modifier.height(14.dp))
      content()
    }
  }
}

// ─── Главный экран ──────────────────────────────────────────────────────

@Composable
fun LauncherScreen(vm: MainViewModel) {
  val s = vm.session ?: return
  var confirm by remember { mutableStateOf(false) }
  val home = vm.homeResult
  ActionScaffold("Новый главный экран", vm, bottom = {
    when {
      home == TvSession.HomeResult.OPENS || vm.hardResult == TvSession.HardResult.DONE -> PrimaryButton("Готово", { vm.back() }, Modifier.fillMaxWidth(), Icons.Rounded.CheckCircle)
      home == TvSession.HomeResult.STUBBORN -> SecondaryButton("Проверить кнопку «Домой»", { vm.checkHomeAgain() }, Modifier.fillMaxWidth(), enabled = !vm.busy)
      else -> PrimaryButton(if (s.launcherInstalled) "Сделать главным экраном" else "Установить и сделать главным", { vm.makeHome() }, Modifier.fillMaxWidth(), Icons.Rounded.Dashboard, enabled = !vm.busy, loading = vm.busy)
    }
  }) {
    Intro("${s.launcherName} — главный экран без рекламных рядов и рекомендаций. Штатный главный экран не удаляется и не отключается, пока вы сами не попросите.")
    LogPanel(vm.log, vm.busy)
    if (home == TvSession.HomeResult.STUBBORN && vm.hardResult == null) {
      Spacer(Modifier.height(14.dp))
      Hint(s.launcherHomeHint, Icons.Rounded.Dashboard)
      val stock = vm.stockLaunchers
      if (stock.isNotEmpty()) {
        Spacer(Modifier.height(14.dp))
        Panel(Modifier.fillMaxWidth(), border = C.Warn) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.WarningAmber, null, tint = C.Warn)
            Spacer(Modifier.width(10.dp))
            Text("Жёсткий способ", style = MaterialTheme.typography.titleMedium, color = C.Text)
          }
          Spacer(Modifier.height(8.dp))
          Text("Отключить штатный лаунчер. Обратимо через «Вернуть как было». Если «Домой» всё равно не откроет ${s.launcherName}, верну штатный сам.", style = MaterialTheme.typography.bodyMedium, color = C.TextDim)
          Spacer(Modifier.height(8.dp))
          stock.forEach { Text("•  ${it.title} (${it.id})", style = MaterialTheme.typography.bodySmall, color = C.TextDim) }
          Spacer(Modifier.height(12.dp))
          SecondaryButton("Отключить штатный лаунчер", { confirm = true }, Modifier.fillMaxWidth(), color = C.Warn, enabled = !vm.busy)
        }
      }
    }
    Spacer(Modifier.height(16.dp))
  }
  if (confirm) {
    AlertDialog(
      onDismissRequest = { confirm = false },
      containerColor = C.Surface,
      title = { Text("Отключить штатный лаунчер?", color = C.Text) },
      text = { Text("Лаунчер и его парные пакеты отключатся вместе. Если пакет владеет сохранённой сетью Wi-Fi, ничего не трону — иначе ТВ потеряет Wi-Fi.", color = C.TextDim) },
      confirmButton = { TextButton({ confirm = false; vm.disableStock() }) { Text("Отключить", color = C.Warn) } },
      dismissButton = { TextButton({ confirm = false }) { Text("Отмена", color = C.TextDim) } },
    )
  }
}

// ─── DNS ────────────────────────────────────────────────────────────────

@Composable
fun DnsScreen(vm: MainViewModel) {
  val enabled = vm.dnsEnabled
  ActionScaffold("Блокировка через DNS", vm, bottom = {
    when (enabled) {
      true -> SecondaryButton("Выключить AdGuard DNS", { vm.disableDns() }, Modifier.fillMaxWidth(), enabled = !vm.busy)
      false -> PrimaryButton("Включить AdGuard DNS", { vm.enableDns() }, Modifier.fillMaxWidth(), Icons.Rounded.Shield, enabled = !vm.busy, loading = vm.busy)
      null -> {}
    }
  }) {
    Intro("Режет рекламу и трекеры во всех приложениях телевизора. Рекламу внутри YouTube не убирает — для неё SmartTube. После включения проверю, что интернет на ТВ работает, и если нет — сразу верну как было.")
    Panel(Modifier.fillMaxWidth()) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(if (enabled == true) C.Ok else C.TextMuted))
        Spacer(Modifier.width(12.dp))
        Text(
          when (enabled) {
            true -> "Частный DNS включён"
            false -> "Частный DNS выключен"
            null -> "Проверяю…"
          },
          style = MaterialTheme.typography.titleMedium, color = C.Text,
        )
      }
      vm.dnsResult?.let {
        Spacer(Modifier.height(6.dp))
        Text(dnsText(it), style = MaterialTheme.typography.bodySmall, color = if (it == TvSession.DnsResult.ENABLED) C.Ok else C.Warn)
      }
    }
    Spacer(Modifier.height(14.dp))
    LogPanel(vm.log.filter { it.text.isNotBlank() }, vm.busy)
    Spacer(Modifier.height(16.dp))
  }
}

// ─── Клавиатура ─────────────────────────────────────────────────────────

/** Понятное имя клавиатуры по её id «пакет/служба» */
fun keyboardName(id: String): String = when (id.substringBefore('/')) {
  TvSession.GBOARD_PACKAGE -> "Gboard"
  TvSession.LEANKEY_PACKAGE -> "LeanKey"
  "ru.yandex.androidkeyboard.tv" -> "Клавиатура Яндекса"
  "" -> "—"
  else -> id.substringBefore('/')
}

@Composable
fun KeyboardScreen(vm: MainViewModel) {
  val s = vm.session ?: return
  @Suppress("UNUSED_VARIABLE") val tick = vm.info // перерисовать, когда обновятся сведения о ТВ
  val context = LocalContext.current
  val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.installGboard(uri) }
  val now = vm.keyboardNow
  val onGboard = now.startsWith("${TvSession.GBOARD_PACKAGE}/")
  val onLeanKey = now.startsWith("${TvSession.LEANKEY_PACKAGE}/")
  ActionScaffold("Клавиатура", vm) {
    Intro("Поставлю клавиатуру, в которой хорошо видно выбранную кнопку, с русской раскладкой, и сделаю её основной. Штатная не удаляется и не отключается: вернуть её можно в «Вернуть как было».")
    if (now.isNotEmpty()) {
      Text("Сейчас: ${keyboardName(now)}", style = MaterialTheme.typography.titleSmall, color = C.TextDim)
      Spacer(Modifier.height(12.dp))
    }

    StepCard(
      1, "Gboard от Google",
      when {
        onGboard -> "Включена"
        s.gboardInstalled -> "Есть на телевизоре"
        else -> "Скачайте APK — проверю подпись Google"
      },
      onGboard,
      if (onGboard) null else {
        {
          if (s.gboardInstalled) {
            PrimaryButton("Включить Gboard", { vm.installGboard(null) }, Modifier.fillMaxWidth(), Icons.Rounded.Keyboard, enabled = !vm.busy, loading = vm.busy)
          } else {
            Text(
              "Лучшая клавиатура для ТВ, но для телевизоров без Google её нет ни в одном магазине. Откройте APKMirror, выберите последнюю версию «Gboard (Android TV)», вариант APK (не BUNDLE) для ${ApkSources.abi(s.info)}, скачайте на телефон и выберите файл здесь.",
              style = MaterialTheme.typography.bodySmall, color = C.TextDim,
            )
            Spacer(Modifier.height(10.dp))
            SecondaryButton("Открыть APKMirror", {
              context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TvSession.GBOARD_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }, Modifier.fillMaxWidth(), Icons.Rounded.OpenInNew)
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Выбрать скачанный APK", {
              pick.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
            }, Modifier.fillMaxWidth(), Icons.Rounded.FolderOpen, enabled = !vm.busy, loading = vm.busy)
          }
        }
      },
    )
    Spacer(Modifier.height(12.dp))
    StepCard(
      2, "LeanKey", if (onLeanKey) "Включена" else if (s.leanKeyInstalled) "Установлена" else "Если Gboard не подходит",
      onLeanKey,
      if (onLeanKey) null else {
        {
          Text(
            "Открытая клавиатура для ТВ от автора SmartTube. Работает без сервисов Google, ставится сразу; подпись автора проверяю.",
            style = MaterialTheme.typography.bodySmall, color = C.TextDim,
          )
          Spacer(Modifier.height(10.dp))
          SecondaryButton(if (s.leanKeyInstalled) "Включить LeanKey" else "Установить LeanKey", { vm.installLeanKey() }, Modifier.fillMaxWidth(), Icons.Rounded.Download, enabled = !vm.busy)
        }
      },
    )
    Spacer(Modifier.height(16.dp))
    LogPanel(vm.log, vm.busy)
    Spacer(Modifier.height(16.dp))
  }
}

// ─── Откат ──────────────────────────────────────────────────────────────

@Composable
fun RestoreScreen(vm: MainViewModel) {
  val r = vm.restoreResult
  ActionScaffold("Вернуть как было", vm, bottom = {
    if (r != null) PrimaryButton("Готово", { vm.back() }, Modifier.fillMaxWidth(), Icons.Rounded.CheckCircle)
    else PrimaryButton("Включить всё обратно", { vm.runRestore() }, Modifier.fillMaxWidth(), Icons.Rounded.Replay, enabled = vm.restorableKnown && (vm.journal.isNotEmpty() || vm.ourHome || vm.ourKeyboard || vm.ourDns) && !vm.busy, loading = vm.busy)
  }) {
    Intro("Включу всё, что отключал ЧистыйТВ — с этого телефона, с другого или скриптом с компьютера: журнал хранится и на самом телевизоре.")
    if (r == null && !vm.busy && vm.restorableKnown) {
      if (vm.ourHome) {
        Hint("Кнопка «Домой» открывает главный экран ЧистогоТВ. Верну штатный, а новый останется в списке приложений.")
        Spacer(Modifier.height(10.dp))
      }
      if (vm.ourKeyboard) {
        Hint("Клавиатуру по умолчанию менял ЧистыйТВ. Верну прежнюю, а новая останется установленной.")
        Spacer(Modifier.height(10.dp))
      }
      if (vm.ourDns) {
        Hint("AdGuard DNS включал ЧистыйТВ. Верну настройку DNS, которая была до него.")
        Spacer(Modifier.height(10.dp))
      }
      if (vm.journal.isEmpty()) { if (!vm.ourHome && !vm.ourKeyboard && !vm.ourDns) Hint("ЧистыйТВ на этом телевизоре ещё ничего не отключал.") }
      else {
        SectionTitle("Отключено ЧистымТВ (${vm.journal.size})")
        Panel(Modifier.fillMaxWidth()) {
          vm.journal.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = C.TextDim, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 3.dp)) }
        }
      }
      Spacer(Modifier.height(14.dp))
    }
    LogPanel(if (r == null && !vm.busy && vm.restorableKnown) emptyList() else vm.log, vm.busy)
    Spacer(Modifier.height(16.dp))
  }
}

// ─── Отчёт ──────────────────────────────────────────────────────────────

@Composable
fun ReportScreen(vm: MainViewModel) {
  val r = vm.tvReport
  val context = LocalContext.current
  var note by remember { mutableStateOf<String?>(null) }
  fun copy(text: String) {
    val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clip.setPrimaryClip(android.content.ClipData.newPlainText("Отчёт ЧистогоТВ", text))
  }
  ActionScaffold("Отчёт о телевизоре", vm, bottom = {
    if (r != null) {
      PrimaryButton("Открыть issue на GitHub", {
        copy(r.full)
        val opened = runCatching {
          context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        note = if (opened) "Полный отчёт в буфере обмена. Если GitHub покажет краткий отчёт или пустое описание, вставьте полный отчёт в поле описания." else "Браузер не открылся. Отчёт в буфере обмена: пришлите его в Telegram @sonic_h1."
      }, Modifier.fillMaxWidth(), Icons.Rounded.BugReport)
      SecondaryButton("Скопировать для Telegram @sonic_h1", {
        copy(r.full)
        note = "Скопировано. Отправьте в Telegram @sonic_h1."
      }, Modifier.fillMaxWidth())
    }
  }) {
    Intro("Модель, сборка, системные пакеты и что не получилось. IP, MAC, серийный номер и ваши приложения в отчёт не попадают. Ничего не уйдёт, пока вы сами не нажмёте кнопку на GitHub.")
    note?.let { Hint(it) ; Spacer(Modifier.height(10.dp)) }
    if (r == null) LogPanel(vm.log, vm.busy)
    else Panel(Modifier.fillMaxWidth()) {
      Text(r.full, style = MaterialTheme.typography.bodySmall, color = C.TextDim, fontFamily = FontFamily.Monospace)
    }
    Spacer(Modifier.height(16.dp))
  }
}

const val VPN_NAME = "RoseVPN"
const val VPN_URL = "https://t.me/rosevpnru_bot"
