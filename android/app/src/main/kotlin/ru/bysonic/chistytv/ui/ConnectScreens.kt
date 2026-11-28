package ru.bysonic.chistytv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.bysonic.chistytv.MainViewModel
import ru.bysonic.chistytv.Screen
import ru.bysonic.chistytv.adb.FoundTv
import ru.bysonic.chistytv.adb.TvConnection
import ru.bysonic.chistytv.ui.theme.C
import ru.bysonic.chistytv.ui.theme.Golos

@Composable
fun SearchScreen(vm: MainViewModel) {
  var manual by remember { mutableStateOf(false) }
  Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
    TopBar("Поиск телевизора", onBack = { vm.stopScan(); vm.back() })
    if (vm.scanning) LinearProgressIndicator(Modifier.fillMaxWidth(), color = C.Accent, trackColor = C.Line)
    else HorizontalDivider(color = C.Line)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
      Spacer(Modifier.height(28.dp))
      Text(
        when {
          vm.scanning -> "Ищу телевизор в вашей Wi-Fi сети…"
          vm.found.isEmpty() -> "Телевизор не нашёлся"
          else -> "Выберите телевизор"
        },
        style = MaterialTheme.typography.headlineSmall,
        color = C.Text,
      )
      if (vm.scannedNets.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Text("Сеть ${vm.scannedNets.joinToString()}", style = MaterialTheme.typography.bodyMedium, color = C.TextDim)
      }
      Spacer(Modifier.height(20.dp))

      val pairing = vm.found.filter { it.kind == FoundTv.Kind.PAIRING }
      val tvs = vm.found.filter { it.kind != FoundTv.Kind.PAIRING }
      if (tvs.isNotEmpty() || pairing.isNotEmpty()) {
        val rows = mutableListOf<@Composable () -> Unit>()
        tvs.forEach { tv ->
          rows += {
            FoundTvRow(tv) {
              if (tv.kind == FoundTv.Kind.WIRELESS_DEBUG) vm.connect(tv.address, tls = true) else vm.connect(tv.address)
            }
          }
        }
        if (pairing.isNotEmpty()) {
          rows += {
            ActionRow(Icons.Rounded.Key, "Телевизор ждёт код", "На экране ТВ открыто «Подключить по коду»: введите шесть цифр") { vm.go(Screen.Pair) }
          }
        }
        RowGroup(*rows.toTypedArray())
        Spacer(Modifier.height(16.dp))
      }

      if (!vm.scanning && vm.found.isEmpty()) {
        SectionTitle("Проверьте")
        Panel(Modifier.fillMaxWidth()) {
          listOf(
            "Телевизор включён и в той же Wi-Fi сети, что телефон.",
            "На ТВ включена «Отладка по USB» и «Отладка по сети» (или ADB Mode в сервисном меню).",
            "В роутере нет «изоляции клиентов», и это не гостевая сеть.",
            "Android 11 и новее без «Отладки по сети»: подключитесь по коду.",
          ).forEachIndexed { i, s ->
            Row(Modifier.padding(vertical = 4.dp)) {
              Text("${i + 1}.", style = MaterialTheme.typography.bodyMedium, color = C.TextMuted, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(24.dp))
              Text(s, style = MaterialTheme.typography.bodyMedium, color = C.Text)
            }
          }
        }
        Spacer(Modifier.height(16.dp))
      }
      if (vm.vpnActive) {
        Hint("На телефоне включён VPN. Если телевизор не находится, выключите VPN на время настройки.", Icons.Rounded.VpnLock, C.Warn)
        Spacer(Modifier.height(16.dp))
      }
    }
    BottomActions {
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SecondaryButton("Ввести IP", { manual = true }, Modifier.weight(1f), Icons.Rounded.Edit)
        SecondaryButton("По коду", { vm.go(Screen.Pair) }, Modifier.weight(1f), Icons.Rounded.Key)
      }
      if (!vm.scanning) PrimaryButton("Искать снова", { vm.startScan() }, Modifier.fillMaxWidth(), Icons.Rounded.Refresh)
    }
  }
  if (manual) ManualIpDialog(onDismiss = { manual = false }) { manual = false; vm.connect(it) }
}

@Composable
private fun FoundTvRow(tv: FoundTv, onClick: () -> Unit) {
  // mDNS-имя беспроводной отладки — «adb-<серийный номер>-<случайный хвост>»: показываем только серийник
  val wireless = tv.kind == FoundTv.Kind.WIRELESS_DEBUG
  val serial = if (wireless) tv.name.removePrefix("adb-").substringBeforeLast('-') else ""
  ActionRow(
    Icons.Rounded.Tv,
    when {
      wireless -> "Беспроводная отладка (Android 11+)"
      tv.name.isNotBlank() -> tv.name
      else -> "Телевизор с отладкой по сети"
    },
    tv.address + if (serial.isNotBlank()) ", $serial" else "",
    "Подключить",
    onClick,
  )
}

@Composable
private fun ManualIpDialog(onDismiss: () -> Unit, onConnect: (String) -> Unit) {
  var ip by rememberSaveable { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = C.Surface,
    title = { Text("IP-адрес телевизора", color = C.Text, style = MaterialTheme.typography.titleLarge) },
    text = {
      Column {
        Text("На ТВ: Настройки → Сеть → ваша сеть. Порт можно не писать, по умолчанию 5555.", style = MaterialTheme.typography.bodyMedium, color = C.TextDim)
        Spacer(Modifier.height(12.dp))
        AppTextField(ip, { ip = it }, "192.168.1.50", KeyboardType.Uri, label = "Адрес")
      }
    },
    confirmButton = { TextButton({ if (ip.isNotBlank()) onConnect(ip) }) { Text("Подключить", color = C.Accent, style = MaterialTheme.typography.labelLarge) } },
    dismissButton = { TextButton(onDismiss) { Text("Отмена", color = C.TextDim, style = MaterialTheme.typography.labelLarge) } },
  )
}

/** Поле ввода: подпись над полем видна всегда, плейсхолдер — только пример значения */
@Composable
fun AppTextField(
  value: String,
  onChange: (String) -> Unit,
  placeholder: String,
  keyboard: KeyboardType = KeyboardType.Text,
  modifier: Modifier = Modifier,
  label: String? = null,
  trailing: (@Composable () -> Unit)? = null,
) {
  Column(modifier.fillMaxWidth()) {
    if (label != null) {
      Text(label, style = MaterialTheme.typography.labelMedium, color = C.TextDim)
      Spacer(Modifier.height(6.dp))
    }
    OutlinedTextField(
      value = value,
      onValueChange = onChange,
      placeholder = { Text(placeholder, color = C.TextMuted, style = MaterialTheme.typography.bodyLarge) },
      singleLine = true,
      textStyle = MaterialTheme.typography.bodyLarge,
      keyboardOptions = KeyboardOptions(keyboardType = keyboard),
      shape = ControlShape,
      trailingIcon = trailing,
      colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = C.Accent,
        unfocusedBorderColor = C.Field,
        focusedTextColor = C.Text,
        unfocusedTextColor = C.Text,
        cursorColor = C.Accent,
        focusedContainerColor = C.Surface,
        unfocusedContainerColor = C.Surface,
      ),
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

/** Шесть клеток для кода, как в банковских приложениях */
@Composable
fun CodeInput(code: String, onChange: (String) -> Unit, length: Int = 6) {
  BasicTextField(
    value = code,
    onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(length)) },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    singleLine = true,
    decorationBox = {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        repeat(length) { i ->
          val ch = code.getOrNull(i)?.toString().orEmpty()
          val active = i == code.length
          Box(
            Modifier
              .weight(1f)
              .aspectRatio(0.82f)
              .clip(ControlShape)
              .background(C.Surface)
              .border(if (active) 2.dp else 1.dp, if (active) C.Accent else C.Field, ControlShape),
            contentAlignment = Alignment.Center,
          ) {
            Text(ch, style = TextStyle(fontFamily = Golos, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = C.Text))
          }
        }
      }
    },
  )
}

@Composable
fun PairScreen(vm: MainViewModel) {
  val found = vm.found
  val pairSvc = found.firstOrNull { it.kind == FoundTv.Kind.PAIRING }
  val connectSvc = found.firstOrNull { it.kind == FoundTv.Kind.WIRELESS_DEBUG }
  var pairAddr by rememberSaveable { mutableStateOf(pairSvc?.address.orEmpty()) }
  var connectAddr by rememberSaveable { mutableStateOf(connectSvc?.address.orEmpty()) }
  var code by rememberSaveable { mutableStateOf("") }
  LaunchedEffect(pairSvc, connectSvc) {
    if (pairAddr.isBlank() && pairSvc != null) pairAddr = pairSvc.address
    if (connectAddr.isBlank() && connectSvc != null) connectAddr = connectSvc.address
  }
  Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
    TopBar("Подключение по коду", onBack = { vm.back() })
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
      Spacer(Modifier.height(8.dp))
      Hint("Для Android 11 и новее без «Отладки по сети». На ТВ: «Для разработчиков» → «Беспроводная отладка» → включить → «Подключить по коду».", Icons.Rounded.WifiFind)
      Spacer(Modifier.height(20.dp))
      Text("Код с экрана телевизора", style = MaterialTheme.typography.labelMedium, color = C.TextDim)
      Spacer(Modifier.height(6.dp))
      CodeInput(code, { code = it })
      Spacer(Modifier.height(20.dp))
      AppTextField(pairAddr, { pairAddr = it }, "192.168.1.50:37123", KeyboardType.Uri, label = "IP-адрес и порт из окна с кодом")
      if (pairSvc != null) Text("Нашёл автоматически", style = MaterialTheme.typography.bodySmall, color = C.Ok, modifier = Modifier.padding(top = 4.dp))
      Spacer(Modifier.height(16.dp))
      AppTextField(connectAddr, { connectAddr = it }, "192.168.1.50:41235", KeyboardType.Uri, label = "IP-адрес и порт с главного экрана отладки")
      Text(
        if (connectSvc != null) "Нашёл автоматически" else "Там другой порт, не как у окна с кодом. Можно оставить пустым: найду сам.",
        style = MaterialTheme.typography.bodySmall,
        color = if (connectSvc != null) C.Ok else C.TextDim,
        modifier = Modifier.padding(top = 4.dp),
      )
      vm.pairError?.let {
        Spacer(Modifier.height(16.dp))
        Hint(it, Icons.Rounded.WarningAmber, C.Fail)
      }
      Spacer(Modifier.height(16.dp))
    }
    BottomActions {
      PrimaryButton(
        "Подключить",
        { vm.pairAndConnect(pairAddr, code, connectAddr) },
        Modifier.fillMaxWidth(),
        icon = Icons.Rounded.Link,
        enabled = code.length == 6 && pairAddr.isNotBlank(),
        loading = vm.pairing,
      )
      if (code.length < 6 || pairAddr.isBlank()) {
        Text("Введите шесть цифр кода и адрес из окна с кодом", style = MaterialTheme.typography.bodySmall, color = C.TextDim, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
      }
    }
  }
}

@Composable
fun ConnectingScreen(vm: MainViewModel) {
  val error = vm.connectError
  Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
    TopBar("Подключение", onBack = { vm.back() })
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
      TvConfirmIllustration(Modifier.fillMaxWidth().aspectRatio(1.5f))
      if (error == null) {
        Text("Подтвердите на телевизоре", style = MaterialTheme.typography.headlineSmall, color = C.Text)
        Spacer(Modifier.height(10.dp))
        Text(
          "Появится окно «Разрешить отладку?». Отметьте «Всегда разрешать» и нажмите «ОК» пультом: тогда в следующий раз спрашивать не будет.",
          style = MaterialTheme.typography.bodyLarge,
          color = C.TextDim,
        )
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(Modifier.size(20.dp), color = C.Accent, strokeWidth = 2.dp)
          Spacer(Modifier.width(12.dp))
          Text("Подключаюсь к ${vm.connectTarget}", style = MaterialTheme.typography.bodyMedium, color = C.TextDim)
        }
        Spacer(Modifier.height(6.dp))
        Text("Жду подтверждения до ${TvConnection.CONFIRM_SECONDS} секунд", style = MaterialTheme.typography.bodySmall, color = C.TextMuted, modifier = Modifier.padding(start = 32.dp))
      } else {
        Text("Не получилось", style = MaterialTheme.typography.headlineSmall, color = C.Text)
        Spacer(Modifier.height(12.dp))
        Hint(error, Icons.Rounded.WarningAmber, C.Fail)
      }
    }
    BottomActions {
      if (error != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          SecondaryButton("Назад", { vm.back() }, Modifier.weight(1f))
          PrimaryButton("Ещё раз", { vm.retryConnect() }, Modifier.weight(1f), Icons.Rounded.Refresh)
        }
      } else {
        SecondaryButton("Отмена", { vm.back() }, Modifier.fillMaxWidth())
      }
    }
  }
}
