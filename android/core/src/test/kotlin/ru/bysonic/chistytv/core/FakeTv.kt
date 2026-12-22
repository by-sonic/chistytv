package ru.bysonic.chistytv.core

import java.io.File

/**
 * Фейковый телевизор — перенос test/fake-adb.ps1: понимает те же команды и так же отвечает.
 * Состояние меняется, как на настоящем ТВ, а все команды записываются для проверок.
 */
class FakeTv(
  installed: List<String>,
  var refuse: Boolean = false,
  var homeWorks: Boolean = false,
  var wifiOwner: String = "",
  var dotBlocked: Boolean = false,
  var offline: Boolean = false,
  val props: MutableMap<String, String> = mutableMapOf(
    "ro.product.manufacturer" to "Xiaomi", "ro.product.brand" to "Xiaomi", "ro.product.model" to "MiTV-TEST",
    "ro.build.version.release" to "11", "ro.build.version.sdk" to "30", "ro.product.cpu.abi" to "armeabi-v7a",
    "ro.product.cpu.abilist" to "armeabi-v7a,armeabi",
  ),
) : Adb {
  val installed = installed.toMutableList()
  val disabled = mutableListOf<String>()
  val started = mutableListOf<String>()
  val commands = mutableListOf<String>()
  val pushed = mutableListOf<String>()
  var home = ""
  /** Медленный ТВ: новый главный экран открывается только к такой-то проверке */
  var homeSlowChecks = 0
  private var homeChecks = 0
  /** Клавиатура по умолчанию и службы клавиатур по пакетам */
  var ime = "ru.yandex.androidkeyboard.tv/com.android.inputmethod.latin.LatinIME"
  val imes = mutableMapOf(
    "ru.yandex.androidkeyboard.tv" to "ru.yandex.androidkeyboard.tv/com.android.inputmethod.latin.LatinIME",
    TvSession.LEANKEY_PACKAGE to "${TvSession.LEANKEY_PACKAGE}/com.liskovsoft.leankeyboard.ime.LeanbackImeService",
    TvSession.GBOARD_PACKAGE to "${TvSession.GBOARD_PACKAGE}/com.android.inputmethod.latin.LatinIME",
  )
  /** Прошивка не даёт сменить клавиатуру через ime set */
  var refuseIme = false
  /** Медленный ТВ: система видит новую клавиатуру только с такого-то запроса списка */
  var lateIme: String? = null
  var lateImeCalls = 0
  private var imeListCalls = 0
  /** Какой пакет появится после pm install */
  var nextInstall = "com.installed.by.test"
  var dnsMode = "opportunistic"
  var dnsSpec = "null"
  /** Файлы в /data/local/tmp — для журнала ЧистогоТВ на самом телевизоре */
  val files = mutableMapOf<String, String>()
  /** DNS: что ТВ уже искал (кэш), какие имена пинговали, и «Android 9 не перепроверяет сеть сразу» */
  val dnsCache = mutableSetOf<String>()
  val pinged = mutableListOf<String>()
  var staleValidated = false
  private val dnsBroken get() = dotBlocked && dnsMode == "hostname"

  /** Отчёт: сторонние приложения человека и кто отвечает на HOME */
  val thirdParty = mutableSetOf<String>()
  val homeApps = mutableListOf<String>()

  /** Удалено для пользователя: pm uninstall -k --user 0, в списке -u остаётся */
  val removed = mutableListOf<String>()

  /** Пакеты, которые прошивка не даёт включить обратно */
  val refuseEnable = mutableSetOf<String>()
  /** Пакеты из списка защищённых у производителя (Яндекс ТВ 2025–2026) */
  val protectedPkgs = mutableSetOf<String>()
  /** Homatics на Android 14: «pm disable-user --user 0» запрещён, без --user 0 работает */
  var userFlagIllegal = false
  var freeMb: Long? = null
  var cacheMb: Long = 0
  var needMb: Long? = null
  var trimmed = false

  override fun push(source: File, remotePath: String) {
    pushed += remotePath
  }

  override fun shell(command: String): String {
    commands += command
    val c = command.trim()
    // Утилита cmd появилась в Android 7
    if (c.startsWith("cmd ") && (props["ro.build.version.sdk"]?.toIntOrNull() ?: 0) < 24) return "/system/bin/sh: cmd: not found"
    Regex("^getprop (\\S+)$").find(c)?.let { return props[it.groupValues[1]].orEmpty() }
    if (c == "getprop") return props.entries.joinToString("\n") { "[${it.key}]: [${it.value}]" }
    if (c == "pm list packages") return installed.joinToString("\n") { "package:$it" }
    if (c == "pm list packages -e") return (installed - disabled.toSet()).joinToString("\n") { "package:$it" }
    if (c == "pm list packages -d") return disabled.joinToString("\n") { "package:$it" }
    if (c == "pm list packages -s") return (installed - thirdParty).joinToString("\n") { "package:$it" }
    if (c == "pm list packages -3") return thirdParty.joinToString("\n") { "package:$it" }
    if (c == "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME") {
      // Как настоящий Android: экран, назначенный set-home-activity, побеждает остальных
      return "priority=0 preferredOrder=0\n" + (if (home.isNotEmpty()) home else homeApps.joinToString("\n"))
    }
    if (c == "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME") {
      // Отключённые пакеты в кандидаты не попадают
      return "priority=0 preferredOrder=0\n" + homeApps.filter { it.substringBefore('/') !in disabled }.joinToString("\n")
    }
    if (c == "pm list packages -u") return (installed + removed).joinToString("\n") { "package:$it" }
    Regex("^dumpsys package (\\S+)$").find(c)?.let {
      return "User 0: installed=true enabled=" + if (it.groupValues[1] in disabled) "3" else "0"
    }
    Regex("^pm disable-user --user 0 (\\S+)$").find(c)?.let {
      val p = it.groupValues[1]
      if (refuse) return "java.lang.SecurityException: Shell cannot change component state for $p"
      if (userFlagIllegal) return "Warning! This command is illegal!"
      if (p in protectedPkgs) return "Exception occurred while executing 'disable-user':\njava.lang.SecurityException: Cannot disable a protected package: $p\n\tat com.android.server.pm.PackageManagerService.setEnabledSetting(PackageManagerService.java:21580)"
      if (p !in installed) return "Error: Unknown package: $p"
      if (p !in disabled) disabled += p
      return "Package $p new state: disabled-user"
    }
    Regex("^pm disable-user (\\S+)$").find(c)?.let {
      val p = it.groupValues[1]
      if (p !in installed) return "Error: Unknown package: $p"
      if (p !in disabled) disabled += p
      return "Package $p new state: disabled-user"
    }
    Regex("^pm enable (\\S+)$").find(c)?.let {
      val p = it.groupValues[1]
      // Как настоящий Android: удалённому для пользователя отвечает «enabled», а он так и не появляется
      if (p in removed) return "Package $p new state: enabled"
      if (p !in installed) return "Error: Unknown package: $p"
      if (p in refuseEnable) return "java.lang.SecurityException: Shell cannot change component state for $p"
      disabled.remove(p)
      return "Package $p new state: enabled"
    }
    Regex("^cmd package install-existing (\\S+)$").find(c)?.let {
      val p = it.groupValues[1]
      if (removed.remove(p)) installed += p
      if (p !in installed) return "Failure [Package $p doesn't exist]"
      // Как на настоящем ТВ: «установлен» отвечает, даже если пакет так и остался отключённым
      return "Package $p installed for user: 0"
    }
    // Память: freeMb свободно, cacheMb освобождает pm trim-caches, needMb нужно для установки
    if (c == "stat -f -c '%a %S' /data") return freeMb?.let { "${it * 256} 4096" }.orEmpty()
    if (c.startsWith("pm trim-caches ")) {
      freeMb = (freeMb ?: 0) + cacheMb
      cacheMb = 0
      trimmed = true
      return ""
    }
    if (c.startsWith("pm install -r ") && needMb != null && (freeMb ?: 0) < needMb!!) {
      return "\nException occurred while executing:\nandroid.os.ParcelableException: java.io.IOException: Requested internal only, but not enough space\n" +
        "\tat android.util.ExceptionUtils.wrap(ExceptionUtils.java:34)\n\tat com.android.server.pm.PackageInstallerService.createSession(PackageInstallerService.java:536)"
    }
    if (c.startsWith("pm install -r ")) {
      if (nextInstall !in installed) installed += nextInstall
      return "Success"
    }
    Regex("^cmd package resolve-activity .*-p (\\S+)").find(c)?.let {
      val p = it.groupValues[1]
      return if (p in installed) "priority=0 preferredOrder=0\n$p/$p.MainActivity" else "No activity found"
    }
    Regex("^cmd package set-home-activity (\\S+)").find(c)?.let {
      home = it.groupValues[1]
      return "Success"
    }
    if (c.startsWith("input keyevent")) return ""
    if (c == "dumpsys activity activities") {
      var top = "com.google.android.apps.tv.launcherx/.StockActivity"
      if (homeChecks++ < homeSlowChecks) return "  topResumedActivity=ActivityRecord{1a2b u0 $top t12}"
      if (homeWorks && home.isNotEmpty()) top = home
      if (home.isNotEmpty() && "com.test.stock" in disabled) top = home
      return "  topResumedActivity=ActivityRecord{1a2b u0 $top t12}"
    }
    if (c.startsWith("dumpsys wifi")) return wifiOwner
    if (c.startsWith("am start ")) {
      started += c
      return "Starting: Intent { act=android.intent.action.VIEW }"
    }
    // Клавиатуры: у каждого установленного пакета-клавиатуры своя служба, как в «ime list -a -s»
    if (c == "settings get secure default_input_method") return ime
    if (c == "ime list -a -s") {
      val late = lateIme.takeIf { imeListCalls++ < lateImeCalls }
      return imes.filterKeys { it in installed && it != late }.values.joinToString("\n")
    }
    Regex("^ime enable '([^']+)'$").find(c)?.let { return "Input method ${it.groupValues[1]}: now enabled" }
    Regex("^ime set '([^']+)'$").find(c)?.let {
      val id = it.groupValues[1]
      if (refuseIme || id !in imes.filterKeys { p -> p in installed }.values) return "Unknown input method $id cannot be selected for user #0"
      ime = id
      return "Input method $id selected for user #0"
    }
    if (c.startsWith("settings list")) return "a=1"
    if (c.startsWith("settings get global private_dns_mode")) return dnsMode
    if (c.startsWith("settings get global private_dns_specifier")) return dnsSpec
    Regex("^settings put global private_dns_mode (\\S+)").find(c)?.let { dnsMode = it.groupValues[1]; return "" }
    Regex("^settings put global private_dns_specifier (\\S+)").find(c)?.let { dnsSpec = it.groupValues[1]; return "" }
    if (c.startsWith("settings delete global private_dns_specifier")) {
      dnsSpec = "null"
      return ""
    }
    if (c.startsWith("settings delete global private_dns_mode")) {
      dnsMode = "null"
      return ""
    }
    Regex("^ping -c 1 -W 2 (\\S+) 2>&1$").find(c)?.let {
      val host = it.groupValues[1]
      pinged += host
      // dotBlocked: провайдер режет порт 853 — с частным DNS имена перестают находиться.
      // Но то, что ТВ уже искал, приходит из кэша — так ведёт себя настоящий Android 9
      if (offline || (dnsBroken && host !in dnsCache)) return "ping: unknown host $host"
      dnsCache += host
      return "PING $host (142.250.74.35) 56(84) bytes of data.\n64 bytes from 142.250.74.35: icmp_seq=1 ttl=117 time=12 ms"
    }
    if (c == "dumpsys connectivity") {
      // Android 10+: при сломанном частном DNS сеть теряет VALIDATED (Android 9 не успевает — staleValidated)
      val caps = if (offline || (dnsBroken && !staleValidated)) "INTERNET&NOT_RESTRICTED" else "INTERNET&NOT_RESTRICTED&VALIDATED"
      return "Active default network: 100\n  NetworkAgentInfo{network{100}  nc{[ Transports: WIFI Capabilities: $caps Unwanted: ]} }"
    }
    // Файлы ЧистогоТВ на телевизоре: цепочки mkdir / echo > / echo >> / mv — как их выполнит sh
    if (c.startsWith("mkdir -p ") || c.startsWith("mv ")) {
      for (step in c.split(Regex(" && |; "))) {
        Regex("^echo '?([^' ]+(?: [^' ]+)*)'? (>>?) (\\S+)$").find(step)?.let {
          val (text, mode, file) = it.destructured
          files[file] = (if (mode == ">>") files[file].orEmpty() else "") + "$text\n"
        }
        Regex("^mv (\\S+) (\\S+) 2>/dev/null$").find(step)?.let {
          val (from, to) = it.destructured
          files.remove(from)?.let { v -> files[to] = v }
        }
      }
      return ""
    }
    Regex("^rm -f (\\S+)$").find(c)?.let {
      files.remove(it.groupValues[1])
      return ""
    }
    if (c.startsWith("rm ")) return ""
    Regex("^cat (\\S+) 2>/dev/null$").find(c)?.let { return files[it.groupValues[1]].orEmpty().trim() }
    return "unknown shell command: $c"
  }
}
