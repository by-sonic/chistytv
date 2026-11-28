package ru.bysonic.chistytv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Те же сценарии, что test/run-tests.ps1 у скрипта, на том же фейковом телевизоре и той же тестовой базе. */
class TvSessionTest {
  private val repo = File(System.getProperty("chistytv.repo"))
  private val db = Db.parse(File(repo, "test/fixtures/packages.json").readText())

  // Как в run-tests.ps1: что взять из базы для сценариев
  private val safe = db.packages.filter { it.action == "disable" && it.platform == "xiaomi" }.take(2).map { it.id }
  private val ask = db.packages.filter { it.action == "ask" && it.platform == "any" }.take(1).map { it.id }
  private val keep = db.packages.filter { it.action == "keep" }.take(1).map { it.id }
  private val detect = db.platforms.first { it.id == "xiaomi" }.detectPackages.take(1)
  private val installed = listOf("com.android.settings", "com.android.systemui") + safe + ask + keep + detect + listOf("com.unknown.app")

  private class Run(val session: TvSession, val lines: MutableList<Line>, val root: File) {
    val text: String get() = lines.joinToString("\n") { it.text }
  }

  private fun run(tv: Adb, net: Net = StubNet(), database: Db = db): Run {
    val lines = mutableListOf<Line>()
    val root = Files.createTempDirectory("chistytv-test").toFile()
    val s = TvSession(tv, database, root, ApkCache(File(root, "apk"), net, emptyMap()) { File(repo, "data/$it").inputStream() }, net, Output { lines += it }, sleep = {})
    return Run(s, lines, root)
  }

  /** «-Yes» у скрипта: рекомендованное отключаем, необязательное не трогаем */
  private fun TvSession.cleanDefaults() = clean(plan().filter { it.action == "disable" })

  @Test
  fun `в базе есть данные для теста`() {
    assertTrue(safe.isNotEmpty() && ask.isNotEmpty() && keep.isNotEmpty())
  }

  @Test
  fun `1 чистка отключает только рекомендованное и пишет журнал и бэкап`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    val result = r.session.cleanDefaults()
    assertTrue("рекомендованные отключены", tv.disabled.containsAll(safe))
    assertTrue("необязательные не тронуты без вопроса", ask.none { it in tv.disabled })
    assertTrue("keep и неизвестные не тронуты", keep[0] !in tv.disabled && "com.unknown.app" !in tv.disabled && "com.android.settings" !in tv.disabled)
    assertTrue("журнал отката записан", r.session.store.journal.readText().lines().contains(safe[0]))
    assertTrue("журнал продублирован на телевизор", tv.files[TvStore.TV_JOURNAL].orEmpty().contains(safe[0]))
    assertTrue("бэкап сделан", File(result.backup, "packages.txt").exists())
    assertTrue("подсказали про рекламные ряды штатного лаунчера", r.text.contains("рисует сам штатный лаунчер"))
  }

  @Test
  fun `2 откат включает всё обратно`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    r.session.cleanDefaults()
    val restored = r.session.restore()
    assertTrue(r.text, tv.disabled.isEmpty())
    assertEquals(safe.toSet(), restored.restored.toSet())
    assertTrue("журнал отложен в сторону", r.session.store.dir.listFiles()!!.any { it.name.startsWith("disabled-by-chistytv.txt.restored-") })
  }

  @Test
  fun `2б откат по журналу на телевизоре — с другого телефона`() {
    val tv = FakeTv(installed)
    run(tv).session.cleanDefaults()
    // Новый телефон: своего журнала нет, но на ТВ он остался
    val other = run(tv)
    other.session.restore()
    assertTrue(other.text, tv.disabled.isEmpty())
  }

  @Test
  fun `2в не включилось — остаётся в журнале, без «всё включено»`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    r.session.cleanDefaults()
    tv.refuseEnable += safe[0]
    val res = r.session.restore()
    assertEquals(listOf(safe[0]), res.failed)
    assertFalse(r.text, r.text.contains("Все отключённые ЧистымТВ приложения включены"))
    assertTrue(r.text, r.text.contains("Не включилось: ${safe[0]}"))
    assertEquals("в журнале на телефоне — только невключённое", listOf(safe[0]), r.session.store.journal.readLines().filter { it.isNotBlank() })
    assertEquals("и на телевизоре", safe[0], tv.files[TvStore.TV_JOURNAL].orEmpty().trim())

    // Прошивка смилостивилась — второй откат добивает остаток
    tv.refuseEnable.clear()
    val again = r.session.restore()
    assertEquals(listOf(safe[0]), again.restored)
    assertTrue(tv.disabled.isEmpty())
    assertTrue(r.text, r.text.contains("Все отключённые ЧистымТВ приложения включены"))
  }

  @Test
  fun `2г пакета больше нет на ТВ — не ошибка`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    r.session.cleanDefaults()
    tv.installed.remove(safe[0]) // обновление прошивки убрало пакет
    tv.disabled.remove(safe[0])
    val res = r.session.restore()
    assertTrue(r.text, res.failed.isEmpty())
    assertTrue(r.text, r.text.contains("больше нет") && r.text.contains("Все отключённые ЧистымТВ приложения включены"))
  }

  @Test
  fun `2д лаунчер убран мимо ЧистогоТВ — журнала нет, а вернуть надо`() {
    val tv = FakeTv(installed + listOf("com.leanbitlab.ltvL", "com.cvte.tv.launcher.saturn.skin"))
    tv.removed += listOf("com.cvte.tv.launcher.highend", "com.gathin.tvhome")
    tv.disabled += "com.cvte.tv.launcher.saturn.skin"
    val r = run(tv)
    assertEquals(setOf("com.cvte.tv.launcher.highend", "com.cvte.tv.launcher.saturn.skin"), r.session.removedHome().toSet())
    val res = r.session.restore()
    assertTrue(r.text, res.failed.isEmpty() && "com.cvte.tv.launcher.highend" in tv.installed && tv.disabled.isEmpty())
    assertTrue(r.text, r.text.contains("убранный не через ЧистыйТВ"))
  }

  @Test
  fun `Grundig - вернуть штатный экран и только записанные в журнал сервисы`() {
    val adRows = "com.mediatek.android.leanbacklauncher.partnercustomizer"
    val home = "com.google.android.tvlauncher"
    val cast = "com.google.android.apps.mediashell"
    val tv = FakeTv(listOf(adRows, home, cast)).apply { disabled += listOf(adRows, home, cast) }
    val session = run(tv, database = Db.parse(File(repo, "data/packages.json").readText())).session
    session.store.record(cast)
    assertEquals(setOf(home, cast), session.restore().restored.toSet())
    assertEquals(setOf(adRows), tv.disabled.toSet())
    session.store.record(adRows)
    assertEquals(listOf(adRows), session.restore().restored)
    assertTrue(tv.disabled.isEmpty())
  }

  @Test
  fun `2е лаунчер CVTE под защитой, даже если база просит отключить`() {
    assertTrue(Protect.isProtected("com.cvte.tv.launcher.highend"))
  }

  private fun reportTv() = FakeTv(installed + listOf("com.cvte.unknown.service", "com.leanbitlab.ltvL", "com.gathin.tvhome", "com.secret.bank")).apply {
    props["ro.build.fingerprint"] = "MediaTek/m7332_eu/m7332_eu:11/PPR2/builder:userdebug/dev-keys"
    props["ro.serialno"] = "SERIAL-12345"
    thirdParty += listOf("com.secret.bank", "com.leanbitlab.ltvL", "com.gathin.tvhome")
    homeApps += listOf("com.cvte.tv.launcher.highend/.Main", "com.leanbitlab.ltvL/.MainActivity", "com.gathin.tvhome/.MainActivity", "com.secret.bank/.Home")
  }

  @Test
  fun `отчёт — модель, сборка и пакеты не из базы`() {
    val tv = reportTv()
    val r = run(tv)
    val rep = r.session.report("приложение 1.0.5", emptyList())
    assertTrue(rep.full, rep.full.contains("MiTV-TEST") && rep.full.contains("m7332_eu") && rep.full.contains("приложение 1.0.5"))
    assertTrue("незнакомый пакет в отчёте", rep.full.contains("com.cvte.unknown.service"))
    assertFalse("пакет из базы не нужен", rep.full.contains("\n${safe[0]}\n"))
    assertTrue(rep.full.contains("com.gathin.tvhome/.MainActivity"))
    assertTrue("сторонний лаунчер ЧистогоТВ виден", rep.full.contains("com.leanbitlab.ltvL/.MainActivity"))
    assertTrue("короткий текст без списка пакетов", !rep.short.contains("com.cvte.unknown.service") && rep.short.contains("Что случилось"))
  }

  @Test
  fun `отчёт — ничего личного`() {
    val tv = reportTv()
    val rep = run(tv).session.report("скрипт", listOf(
      "Не подключился к 192.168.1.13:5555 с MAC 8c:35:92:28:64:87",
      "Подписка https://sub.example.com/abc123?token=SECRET не принята",
      "Журнала нет: C:\\Users\\Иван Петров\\AppData\\work (ни на ТВ)",
    ))
    for (bad in listOf("com.secret.bank", "SERIAL-12345", "192.168", "8c:35", "SECRET", "abc123", "Иван", "Петров")) {
      assertFalse("в отчёт попало: $bad\n${rep.full}", rep.full.contains(bad))
    }
    assertTrue(rep.full, rep.full.contains("<ip>") && rep.full.contains("<mac>") && rep.full.contains("<ссылка>") && rep.full.contains("<папка>"))
  }

  @Test
  fun `отчёт — адрес укладывается в предел GitHub`() {
    val cyr = "ошибка ".repeat(25)
    val full = TvReport("Отчёт: ТВ", "x".repeat(500), "y".repeat(500))
    assertTrue(full.url().contains("x".repeat(500)))
    val long = TvReport("Отчёт: ТВ", cyr.repeat(30), "короткий")
    assertTrue("не влез полный — короткий", long.url().length <= TvReport.MAX_URL && long.url().endsWith(java.net.URLEncoder.encode("короткий", "UTF-8")))
    val tv = reportTv()
    val problems = List(14) { "Длинное сообщение об ошибке. ".repeat(15) } +
      "Подписка https://sub.example.com/abc?token=SECRET на 192.168.1.13:5555 не принята"
    val report = run(tv).session.report("приложение 1.0.8", problems)
    val url = report.url(2000)
    val body = java.net.URLDecoder.decode(url.substringAfter("&body="), "UTF-8")
    assertTrue(url, url.length <= 2000)
    assertTrue(body, body.contains("Краткий отчёт") && body.contains("приложение 1.0.8") && body.contains("Что случилось"))
    assertTrue(body, body.contains("<ссылка>") && body.contains("<ip>"))
    assertFalse(body, body.contains("SECRET") || body.contains("192.168.1.13") || body.contains("Длинное сообщение"))
    assertEquals("ADB <ip>, <ip>, MAC <mac>", TvReport.scrub("ADB [2001:db8::1234]:5555, fe80::1%wlan0, MAC 8c:35:92:28:64:87"))
  }

  @Test
  fun `3 прошивка запрещает отключение — понятное сообщение`() {
    val tv = FakeTv(installed, refuse = true)
    val r = run(tv)
    val result = r.session.cleanDefaults()
    assertTrue(r.text, r.text.contains("Прошивка не даёт отключать"))
    assertTrue(result.disable!!.refused)
  }

  @Test
  fun `3б защищённые пакеты — по имени и без «прошивка не даёт»`() {
    val tv = FakeTv(installed).apply { protectedPkgs += installed }
    val r = run(tv)
    val result = r.session.cleanDefaults()
    assertTrue(r.text, r.text.contains("прошивка защищает этот пакет"))
    assertFalse(r.text, r.text.contains("Прошивка не даёт отключать"))
    assertFalse(r.text, r.text.contains("\tat com.android"))
    assertFalse(result.disable!!.refused)
  }

  @Test
  fun `3в Homatics — без --user 0, если с ним «command is illegal»`() {
    val tv = FakeTv(installed).apply { userFlagIllegal = true }
    val r = run(tv)
    val result = r.session.cleanDefaults()
    assertFalse(r.text, result.disable!!.refused)
    assertTrue(r.text, safe.all { it in tv.disabled })
  }

  @Test
  fun `отчёт — пакет включился снова мимо ЧистогоТВ`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    r.session.cleanDefaults()
    tv.disabled.remove(safe[0])
    val rep = r.session.report("приложение", emptyList())
    assertTrue(rep.full, rep.full.contains("Включились снова (не через ЧистыйТВ):** ${safe[0]}"))
  }

  @Test
  fun `4 подписка уходит в Happ через happ add`() {
    val tv = FakeTv(installed + listOf("su.happ.proxyutility", "org.smarttube.stable"))
    val r = run(tv)
    assertTrue(r.session.happInstalled && r.session.smartTubeCurrent)
    assertEquals(TvSession.HappResult.Sent, r.session.sendHappSubscription("https://example.com/sub/abc123"))
    assertEquals(1, tv.started.count { it.contains("happ://add/https://example.com/sub/abc123") })
    r.session.sendHappSubscription("https://example.com/sub?id=1&lang=ru")
    assertEquals("ссылка с & в параметрах проходит", 1, tv.started.count { it.contains("-p su.happ.proxyutility -d 'happ://add/https://example.com/sub?id=1&lang=ru'") })
  }

  @Test
  fun `5 подозрительная ссылка отвергается`() {
    val tv = FakeTv(installed + "su.happ.proxyutility")
    val r = run(tv)
    assertEquals(TvSession.HappResult.BadUrl, r.session.sendHappSubscription("https://x.com/'; reboot"))
    assertTrue(r.text.contains("не похоже на ссылку"))
    assertTrue(tv.started.isEmpty())
  }

  @Test
  fun `6 DNS включается`() {
    val tv = FakeTv(installed)
    assertEquals(TvSession.DnsResult.ENABLED, run(tv).session.enableDns())
    assertEquals("hostname", tv.dnsMode)
    assertEquals("dns.adguard-dns.com", tv.dnsSpec)
  }

  @Test
  fun `6б провайдер режет DNS-over-TLS — откат сам`() {
    val tv = FakeTv(installed, dotBlocked = true)
    val r = run(tv)
    assertEquals(TvSession.DnsResult.ROLLED_BACK, r.session.enableDns())
    assertEquals("opportunistic", tv.dnsMode)
    assertEquals("null", tv.dnsSpec)
    assertTrue("объяснили причину", r.text.contains("порт 853"))
  }

  @Test
  fun `6б2 Android 9 — ответ из кэша DNS не обманывает проверку`() {
    // Android 9: сеть не перепроверяется сразу, а имя, которое ТВ уже искал, находится из кэша
    val tv = FakeTv(installed, dotBlocked = true).apply { staleValidated = true }
    tv.props["ro.build.version.sdk"] = "28"
    val r = run(tv)
    assertEquals(r.text, TvSession.DnsResult.ROLLED_BACK, r.session.enableDns())
    val after = tv.pinged.drop(1)
    assertTrue("после смены DNS спрашиваем только свежие имена: $after", after.none { it == "connectivitycheck.gstatic.com" })
  }

  @Test
  fun `6б3 Android 10+ — без VALIDATED не считаем, что работает`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    // Имена находятся, но Android говорит, что сеть не проверена — значит, интернета нет
    val lying = object : Adb by tv {
      override fun shell(command: String): String =
        if (command == "dumpsys connectivity") tv.shell(command).replace("&VALIDATED", "") else tv.shell(command)
    }
    val s = TvSession(lying, db, r.root, ApkCache(File(r.root, "apk"), StubNet()), StubNet(), Output { r.lines += it }, sleep = {})
    assertEquals(r.text, TvSession.DnsResult.ROLLED_BACK, s.enableDns())
  }

  @Test
  fun `6б4 свой частный DNS — откат и «выключить» возвращают его, а не opportunistic`() {
    val tv = FakeTv(installed, dotBlocked = true).apply { dnsMode = "hostname"; dnsSpec = "dns.google" }
    // Свой DNS работал — 853 закрыт только для AdGuard: имитируем, что сломан именно новый
    val r = run(tv)
    val broken = object : Adb by tv {
      override fun shell(command: String): String {
        if (command.startsWith("ping") && tv.dnsSpec == "dns.google") { val was = tv.dotBlocked; tv.dotBlocked = false; val o = tv.shell(command); tv.dotBlocked = was; return o }
        return tv.shell(command)
      }
    }
    val s = TvSession(broken, db, r.root, ApkCache(File(r.root, "apk"), StubNet()), StubNet(), Output { r.lines += it }, sleep = {})
    assertEquals(r.text, TvSession.DnsResult.ROLLED_BACK, s.enableDns())
    assertEquals("hostname", tv.dnsMode)
    assertEquals("dns.google", tv.dnsSpec)
    assertTrue(r.text, r.text.contains("частный DNS dns.google"))

    // Работающий AdGuard и «Выключить»: возвращается свой DNS
    tv.dotBlocked = false
    assertEquals(TvSession.DnsResult.ENABLED, s.enableDns())
    assertEquals(TvSession.DnsState("hostname", "dns.google"), s.store.dnsBefore())
    s.disableDns()
    assertEquals("hostname", tv.dnsMode)
    assertEquals("dns.google", tv.dnsSpec)
    assertEquals("запись о прежнем DNS убрана", null, s.store.dnsBefore())
  }

  @Test
  fun `6б5 DNS ни разу не настраивали — «выключить» возвращает как было`() {
    val tv = FakeTv(installed).apply { dnsMode = "null"; dnsSpec = "null" }
    val r = run(tv)
    assertEquals(TvSession.DnsResult.ENABLED, r.session.enableDns())
    r.session.disableDns()
    assertEquals("null", tv.dnsMode)
    assertEquals("null", tv.dnsSpec)
  }

  @Test
  fun `6в нет интернета — включаем без проверки и предупреждаем`() {
    val tv = FakeTv(installed, offline = true)
    val r = run(tv)
    assertEquals(TvSession.DnsResult.ENABLED_UNCHECKED, r.session.enableDns())
    assertTrue(r.text.contains("нет интернета"))
  }

  @Test
  fun `6г DNS на Android 8 не включаем`() {
    val tv = FakeTv(installed)
    tv.props["ro.build.version.sdk"] = "26"
    assertEquals(TvSession.DnsResult.TOO_OLD, run(tv).session.enableDns())
    assertEquals("opportunistic", tv.dnsMode)
  }

  @Test
  fun `7 главный экран — прошивка слушается set-home-activity`() {
    val tv = FakeTv(installed + listOf("com.gathin.tvhome", "com.leanbitlab.ltvL"), homeWorks = true)
    val r = run(tv)
    assertEquals(TvSession.HomeResult.OPENS, r.session.makeLauncherHome())
    assertEquals("com.gathin.tvhome/com.gathin.tvhome.MainActivity", tv.home)
    assertTrue(r.text.contains("открывает CleanYourTV Launcher"))
    assertTrue("старый лаунчер остался установлен", "com.leanbitlab.ltvL" in tv.installed)
  }

  @Test
  fun `8 главный экран — прошивка упрямится, штатный лаунчер без согласия цел`() {
    val tv = FakeTv(installed + listOf("com.gathin.tvhome", "com.test.launcher"))
    val r = run(tv)
    assertEquals(TvSession.HomeResult.STUBBORN, r.session.makeLauncherHome())
    assertTrue(r.text.contains("Главный экран по умолчанию"))
    assertTrue(tv.disabled.isEmpty())
  }

  @Test
  fun `9 жёсткий режим — парный пакет владеет Wi-Fi, ничего не отключаем`() {
    val tv = FakeTv(installed + listOf("com.gathin.tvhome", "com.test.stock", "com.test.wraith"), wifiOwner = "cname=com.test.wraith")
    val r = run(tv)
    r.session.makeLauncherHome()
    assertEquals(TvSession.HardResult.WIFI_OWNER, r.session.disableStockLauncher())
    assertTrue(r.text.contains("потеряет Wi-Fi"))
    assertTrue(tv.disabled.isEmpty())
  }

  @Test
  fun `10 жёсткий режим — лаунчер отключается вместе с парным пакетом`() {
    val tv = FakeTv(installed + listOf("com.gathin.tvhome", "com.test.stock", "com.test.wraith"))
    val r = run(tv)
    assertEquals(listOf("com.test.stock", "com.test.wraith"), r.session.stockLaunchers().map { it.id })
    r.session.makeLauncherHome()
    assertEquals(TvSession.HardResult.DONE, r.session.disableStockLauncher())
    assertTrue(tv.disabled.containsAll(listOf("com.test.stock", "com.test.wraith")))
    assertTrue(r.text.contains("Готово"))
  }

  @Test
  fun `неподтверждённый откат сохраняет журнал и показывает как повторить восстановление`() {
    val tv = FakeTv(installed + listOf("com.gathin.tvhome", "com.test.stock", "com.test.wraith"))
    val unreadableHome = object : Adb by tv {
      override fun shell(command: String): String =
        if (command == "dumpsys activity activities") "" else tv.shell(command)
    }
    val r = run(unreadableHome)
    tv.refuseEnable += "com.test.wraith"
    assertEquals(TvSession.HardResult.RESTORE_PENDING, r.session.disableStockLauncher())
    assertEquals(listOf("com.test.wraith"), tv.disabled)
    assertTrue("com.test.wraith" in r.session.store.recorded())
    assertTrue(r.text.contains("Вернуть как было"))
    assertFalse(r.text.contains("Штатные пакеты снова включены"))
  }

  @Test
  fun `12 пустое пояснение — без висящего тире`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    r.session.cleanDefaults()
    assertFalse(r.text, Regex(" — ?$", RegexOption.MULTILINE).containsMatchIn(r.text))
    assertFalse(db.packages.any { Regex(" — ?$").containsMatchIn(it.label) })
  }

  // ─── То, чего не было в скрипте ─────────────────────────────────────

  @Test
  fun `платформа по производителю и пакетам`() {
    val tv = FakeTv(listOf("com.test.yandex.launcher"))
    val pls = run(tv).session.platforms.map { it.id }
    assertEquals(listOf("xiaomi", "yandex"), pls)
  }

  @Test
  fun `имя папки ТВ как у скрипта — и с кириллицей`() {
    fun info(m: String, model: String) = TvInfo(m, m, model, "9", 28, "", "", emptySet(), emptySet())
    assertEquals("Xiaomi-MiTV-MSSP0", info("Xiaomi", "MiTV-MSSP0").key)
    assertEquals("Hartens-HTY-24HDR06B-S2", info("Hartens", "HTY-24HDR06B-S2").key)
    assertEquals("Яндекс-ТВ_43", info("Яндекс", "ТВ 43").key)
    assertEquals("sdk_google_atv_x86", info("unknown", "sdk_google_atv_x86").title)
  }

  /** Регулярки ядра должны работать и на Android (ICU): там нет, например, флага (?U) */
  @Test
  fun `регулярки ядра без конструкций, которых нет на Android`() {
    val src = File(repo, "android/core/src/main/kotlin").walk().filter { it.extension == "kt" }
      .joinToString("\n") { f -> f.readLines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") }.joinToString("\n") }
    for (bad in listOf("(?U)", "(?u)", "(?<")) assertFalse("в ядре есть $bad", src.contains(bad))
  }

  @Test
  fun `мусор в выводе pm не становится пакетом`() {
    val p = TvInfo.parsePackages("package:com.a.b\nWARNING: linker: something\n\npackage:com.c.d \nError: oops")
    assertEquals(setOf("com.a.b", "com.c.d"), p)
  }

  @Test
  fun `установка Happ — передача файла и pm install`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    assertTrue(r.session.installHapp())
    assertEquals(listOf("/data/local/tmp/chistytv.apk"), tv.pushed)
    assertTrue(tv.commands.contains("pm install -r /data/local/tmp/chistytv.apk"))
    assertTrue(tv.commands.contains("rm -f /data/local/tmp/chistytv.apk"))
    assertTrue(r.text.contains("Happ установлен"))
  }

  // 12б из run-tests.ps1: мало памяти на ТВ
  private fun apk1Mb(r: Run) = File(r.root, "test.apk").apply { writeBytes(ByteArray(1024 * 1024)) } // нужно около 3×1 + 50 = 53 МБ

  @Test
  fun `мало памяти заранее — кэш очищен и установлено`() {
    val tv = FakeTv(installed).apply { freeMb = 40; cacheMb = 500; needMb = 100 }
    val r = run(tv)
    assertTrue(r.session.installApk(apk1Mb(r), "SmartTube"))
    assertTrue(tv.trimmed)
    assertTrue(r.text, r.text.contains("мало памяти") && r.text.contains("SmartTube установлен"))
  }

  @Test
  fun `не хватило при установке — кэш очищен, вторая попытка удалась`() {
    val tv = FakeTv(installed).apply { freeMb = 60; cacheMb = 500; needMb = 100 }
    val r = run(tv)
    assertTrue(r.session.installApk(apk1Mb(r), "SmartTube"))
    assertTrue(tv.trimmed)
    assertTrue(r.text, r.text.contains("пробую ещё раз") && r.text.contains("SmartTube установлен"))
  }

  @Test
  fun `места нет совсем — подсказка, без стектрейса`() {
    val tv = FakeTv(installed).apply { freeMb = 40; cacheMb = 5; needMb = 100 }
    val r = run(tv)
    assertFalse(r.session.installApk(apk1Mb(r), "SmartTube"))
    assertTrue(r.text, r.text.contains("not enough space") && r.text.contains("Удалите ненужные приложения") && r.text.contains("свободно 45 МБ"))
    assertFalse(r.text, r.text.contains("ExceptionUtils"))
    assertEquals("кэш уже очищен заранее — повторно не ставим", 1, tv.commands.count { it.startsWith("pm install") })
  }

  @Test
  fun `ошибка pm — коротко, без стектрейса`() {
    assertEquals("Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]", TvSession.shortError("Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]"))
    // Как печатает Android 9 на эмуляторе: пустая строка, заголовок, исключение и стектрейс
    val pm9 = "\nException occurred while executing:\nandroid.os.ParcelableException: java.io.IOException: Requested internal only, but not enough space\n" +
      "\tat android.util.ExceptionUtils.wrap(ExceptionUtils.java:34)\nCaused by: java.io.IOException: Requested internal only, but not enough space"
    assertEquals("Requested internal only, but not enough space", TvSession.shortError(pm9))
    assertEquals("Error: что-то ещё", TvSession.shortError("Error: что-то ещё\n\tat x.y(Z.java:1)"))
  }

  @Test
  fun `обычная установка не трогает кэш`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    assertTrue(r.session.installApk(apk1Mb(r), "SmartTube"))
    assertFalse(tv.trimmed)
    assertFalse(r.text.contains("Кэш"))
  }

  @Test
  fun `SmartTube — подсказка, что реклама уходит только в нём`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    assertTrue(r.session.installSmartTube())
    assertTrue(r.text, r.text.contains("только в SmartTube"))
  }

  @Test
  fun `CleanYourTV ставится из комплекта без сети на минимальном Android 8`() {
    val tv = FakeTv(installed + "com.leanbitlab.ltvL")
    tv.props["ro.build.version.sdk"] = "26"
    val net = StubNet(fail = true)
    val r = run(tv, net)
    assertFalse(r.session.launcherInstalled)
    assertTrue(r.session.installLauncher())
    assertTrue(tv.commands.contains("pm install -r /data/local/tmp/chistytv.apk"))
    assertTrue(net.downloaded.isEmpty())
    assertTrue(File(r.root, "apk").listFiles().orEmpty().isEmpty())
  }

  @Test
  fun `подмена встроенного APK останавливает установку до передачи на ТВ`() {
    val dir = Files.createTempDirectory("launcher").toFile()
    val cache = ApkCache(dir, StubNet(), openAsset = { "bad".byteInputStream() })
    org.junit.Assert.assertThrows(IOException::class.java) {
      cache.installBundledLauncher { error("Подменённый файл передан на установку") }
    }
    assertTrue(dir.listFiles().orEmpty().isEmpty())
  }

  @Test
  fun `если ADB потерял данные об экране жёсткий способ не предлагается`() {
    val tv = FakeTv(installed + "com.gathin.tvhome")
    val offline = object : Adb by tv {
      override fun shell(command: String): String =
        if (command == "dumpsys activity activities") "adb.exe: device offline" else tv.shell(command)
    }
    val r = run(offline)
    org.junit.Assert.assertThrows(IOException::class.java) { r.session.makeLauncherHome() }
    assertTrue(tv.disabled.isEmpty())
    assertFalse(r.text.contains("Прошивка всё равно открывает"))
  }

  @Test
  fun `LTvLauncher — сборка под процессор телевизора`() {
    val net = StubNet(
      api = """{"tag_name":"v1.4","assets":[{"name":"LtvLauncher-v1.4-arm64-v8a-release.apk","browser_download_url":"https://x/arm64.apk"},
        {"name":"LtvLauncher-v1.4-armeabi-v7a-release.apk","browser_download_url":"https://x/v7a.apk"},
        {"name":"LtvLauncher-v1.4-universal-release.apk","browser_download_url":"https://x/u.apk"}]}""",
    )
    val tv = FakeTv(installed + "com.leanbitlab.ltvL", homeWorks = true)
    tv.props["ro.build.version.sdk"] = "25"
    val r = run(tv, net)
    assertTrue(r.session.launcherInstalled)
    assertTrue(r.session.installLauncher())
    assertEquals(TvSession.HomeResult.OPENS, r.session.makeLauncherHome())
    assertTrue(tv.home.startsWith("com.leanbitlab.ltvL/"))
    assertEquals(listOf("https://x/v7a.apk"), net.downloaded)
  }

  @Test
  fun `нет связи с GitHub — берём сохранённый APK`() {
    val tv = FakeTv(installed)
    val net = StubNet(fail = true)
    val r = run(tv, net)
    File(r.root, "apk").mkdirs()
    File(r.root, "apk/happ-Happ.apk").writeText("старый apk")
    assertTrue(r.session.installHapp())
    assertTrue(r.text.contains("Нет связи с GitHub"))
  }

  @Test
  fun `запасной импорт Happ сохраняет код получателя и отправляет ссылку в base64`() {
    val net = StubNet()
    val r = run(FakeTv(installed), net)
    for (input in listOf("1234", "X12345", "12/345", "12Ж34")) {
      assertFalse(input, r.session.happWebImport(input, "https://example.com/s"))
    }
    assertTrue(net.posted.isEmpty())
    for ((input, uid) in listOf("QWET5" to "QWET5", "qW-eT5" to "qWeT5", "12 345" to "12345")) {
      assertTrue(input, r.session.happWebImport(input, "https://example.com/s"))
      assertEquals("https://check.happ.su/sendtv/$uid", net.posted.last().first)
      assertEquals("""{"data":"aHR0cHM6Ly9leGFtcGxlLmNvbS9z"}""", net.posted.last().second)
    }
    assertEquals(3, net.posted.size)
  }

  @Test
  fun `откат без журнала возвращает штатный главный экран после мягкого способа`() {
    val launcher = TvSession.LAUNCHER_PACKAGE
    val tv = FakeTv(installed + listOf("com.test.stock", launcher))
    tv.thirdParty += launcher
    tv.homeApps += listOf("com.test.stock/.Home", "$launcher/$launcher.MainActivity", "com.android.tv.settings/.system.FallbackHome")
    tv.home = "$launcher/$launcher.MainActivity"
    val r = run(tv)
    val res = r.session.restore()
    assertEquals(true, res.home)
    assertEquals("com.test.stock/.Home", tv.home)
    assertFalse("не пишем, что возвращать нечего", r.text.contains("нет журнала"))
    assertFalse(r.session.ourLauncherIsHome())
  }

  @Test
  fun `откат после жёсткого способа сначала включает штатный лаунчер, потом отдаёт ему «Домой»`() {
    val launcher = TvSession.LAUNCHER_PACKAGE
    val tv = FakeTv(installed + listOf("com.test.stock", "com.test.wraith", launcher))
    tv.thirdParty += launcher
    tv.homeApps += listOf("com.test.stock/.Home", "$launcher/$launcher.MainActivity")
    val r = run(tv)
    r.session.makeLauncherHome()
    assertEquals(TvSession.HardResult.DONE, r.session.disableStockLauncher())
    assertTrue("com.test.stock" in tv.disabled)
    val res = r.session.restore()
    assertTrue("com.test.stock" !in tv.disabled)
    assertEquals(true, res.home)
    assertEquals("com.test.stock/.Home", tv.home)
  }

  @Test
  fun `откат не трогает главный экран, если «Домой» и так штатный`() {
    val tv = FakeTv(installed)
    tv.homeApps += "com.test.stock/.Home"
    val r = run(tv)
    r.session.cleanDefaults()
    val res = r.session.restore()
    assertEquals(null, res.home)
    assertFalse(tv.commands.any { it.startsWith("cmd package set-home-activity") })
  }

  private val leanKeyRelease = """{"tag_name":"6.1.31","assets":[{"name":"LeanKeyboard_v6.1.31_playstore_r.apk","browser_download_url":"https://github.com/yuliskov/LeanKeyboard/releases/download/6.1.31/LeanKeyboard_v6.1.31_playstore_r.apk"}]}"""
  private val yandexIme = "ru.yandex.androidkeyboard.tv/com.android.inputmethod.latin.LatinIME"

  @Test
  fun `клавиатура — LeanKey ставится, включается, откат возвращает Яндекс`() {
    val tv = FakeTv(installed + "ru.yandex.androidkeyboard.tv")
    tv.nextInstall = TvSession.LEANKEY_PACKAGE
    val net = StubNet(leanKeyRelease)
    val r = run(tv, net)
    assertEquals(TvSession.KeyboardResult.SWITCHED, r.session.installLeanKey())
    assertTrue(net.downloaded.single().endsWith("LeanKeyboard_v6.1.31_playstore_r.apk"))
    assertTrue(tv.ime.startsWith("${TvSession.LEANKEY_PACKAGE}/"))
    assertEquals(yandexIme, tv.files[TvStore.TV_KEYBOARD]?.trim())
    assertTrue(r.session.ourKeyboardIsDefault())
    // Клавиатуры в журнале отключённого нет, но откат всё равно доступен и возвращает прежнюю
    val res = r.session.restore()
    assertEquals(true, res.keyboard)
    assertEquals(yandexIme, tv.ime)
    assertFalse(r.text.contains("нет журнала"))
    assertFalse(TvStore.TV_KEYBOARD in tv.files)
    assertTrue("Яндекс-клавиатура не отключалась", "ru.yandex.androidkeyboard.tv" !in tv.disabled)
  }

  @Test
  fun `клавиатура — LeanKey, потом Gboard, откат возвращает самую первую`() {
    val tv = FakeTv(installed + listOf("ru.yandex.androidkeyboard.tv", TvSession.GBOARD_PACKAGE))
    tv.nextInstall = TvSession.LEANKEY_PACKAGE
    val r = run(tv, StubNet(leanKeyRelease))
    r.session.installLeanKey()
    // Gboard уже стоит (Google TV) — файл не нужен
    assertEquals(TvSession.KeyboardResult.SWITCHED, r.session.installGboard(null))
    assertTrue(tv.ime.startsWith("${TvSession.GBOARD_PACKAGE}/"))
    assertEquals(yandexIme, tv.files[TvStore.TV_KEYBOARD]?.trim())
    r.session.restore()
    assertEquals(yandexIme, tv.ime)
  }

  @Test
  fun `клавиатура — встроенный Gboard не переустанавливаем, только включаем`() {
    val tv = FakeTv(installed + listOf("ru.yandex.androidkeyboard.tv", TvSession.GBOARD_PACKAGE))
    val r = run(tv)
    val file = File.createTempFile("gboard", ".apk").apply { writeText("что угодно") }
    assertEquals(TvSession.KeyboardResult.SWITCHED, r.session.installGboard(file))
    assertFalse(tv.commands.any { it.startsWith("pm install") })
    assertTrue(tv.ime.startsWith("${TvSession.GBOARD_PACKAGE}/"))
  }

  @Test
  fun `клавиатура — чужой файл вместо Gboard не ставится`() {
    val tv = FakeTv(installed)
    val r = run(tv)
    val junk = File.createTempFile("gboard", ".apk").apply { writeText("не zip") }
    assertEquals(TvSession.KeyboardResult.BAD_FILE, r.session.installGboard(junk))
    assertFalse(tv.commands.any { it.startsWith("pm install") })
    assertTrue(r.text.contains("это не APK"))
  }

  @Test
  fun `клавиатура — прошивка не даёт сменить, подсказываем путь в настройках`() {
    val tv = FakeTv(installed + listOf("ru.yandex.androidkeyboard.tv", TvSession.LEANKEY_PACKAGE))
    tv.refuseIme = true
    val r = run(tv)
    assertEquals(TvSession.KeyboardResult.NOT_SWITCHED, r.session.installLeanKey())
    assertEquals(yandexIme, tv.ime)
    assertTrue(r.text.contains("Текущая клавиатура"))
    assertFalse("нечего возвращать — откат клавиатуру не трогает", r.session.ourKeyboardIsDefault())
    assertEquals(null, r.session.restore().keyboard)
  }

  @Test
  fun `откат без журнала — честно говорим`() {
    val r = run(FakeTv(installed))
    assertFalse(r.session.restore().hadJournal)
    assertTrue(r.text.contains("нет журнала"))
  }
}

/** Сеть для тестов: качает «APK» без интернета и запоминает запросы */
class StubNet(private val api: String = "{}", private val fail: Boolean = false) : Net {
  val downloaded = mutableListOf<String>()
  val posted = mutableListOf<Pair<String, String>>()

  override fun text(url: String): String {
    if (fail) throw IOException("нет сети")
    return api
  }

  override fun download(url: String, dest: File) {
    if (fail) throw IOException("нет сети")
    downloaded += url
    dest.writeText("apk")
  }

  override fun postJson(url: String, body: String): Int {
    posted += url to body
    return 200
  }
}
