package ru.bysonic.chistytv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Баги, найденные при проверке в декабре 2026: каждый тест сначала падал на версии 1.0.12. */
class AuditTest {
  private val repo = File(System.getProperty("chistytv.repo"))
  private val testDb = Db.parse(File(repo, "test/fixtures/packages.json").readText())
  private val realDb = Db.parse(File(repo, "data/packages.json").readText())
  private val stock = listOf("com.gathin.tvhome", "com.test.stock", "com.test.wraith")
  private val installed = listOf("com.android.settings", "com.test.patchwall", "com.test.ads", "com.test.analytics", "com.test.okko")

  private class Run(val session: TvSession, val lines: MutableList<Line>) {
    val text: String get() = lines.joinToString("\n") { "${it.tone} ${it.text}" }
  }

  private fun run(tv: Adb, root: File = Files.createTempDirectory("chistytv-audit").toFile(), db: Db = testDb, net: Net = StubNet()): Run {
    val lines = mutableListOf<Line>()
    val apks = ApkCache(File(root, "apk"), net, emptyMap()) { File(repo, "data/$it").inputStream() }
    return Run(TvSession(tv, db, root, apks, net, Output { lines += it }, sleep = {}), lines)
  }

  /** Телевизор выполнил команду, но ответ не дошёл: Wi-Fi пропал. Дальше связи нет. */
  private class LosesReply(private val tv: FakeTv, private val on: (String) -> Boolean) : Adb by tv {
    var lost = false
    override fun shell(command: String): String {
      if (lost) throw IOException("связь с телевизором потеряна")
      val r = tv.shell(command)
      if (on(command)) {
        lost = true
        throw IOException("связь с телевизором потеряна")
      }
      return r
    }
  }

  private fun attempt(block: () -> Unit) = try { block() } catch (_: IOException) { }

  // ─── Полнота отката ─────────────────────────────────────────────────

  @Test
  fun `связь пропала сразу после отключения — откат знает об этом пакете`() {
    val tv = FakeTv(installed)
    val root = Files.createTempDirectory("chistytv-audit").toFile()
    val r = run(LosesReply(tv) { it == "pm disable-user --user 0 com.test.ads" }, root)
    attempt { r.session.clean(r.session.plan().filter { it.action == "disable" }) }
    assertEquals("ТВ команду выполнил", listOf("com.test.ads"), tv.disabled)
    val again = run(tv, root)
    again.session.restore()
    assertTrue("после переподключения пакет включён обратно:\n${again.text}", tv.disabled.isEmpty())
  }

  @Test
  fun `отказ прошивки не оставляет пакет в журнале`() {
    val tv = FakeTv(installed).apply { protectedPkgs += "com.test.ads" }
    val r = run(tv)
    r.session.clean(r.session.plan().filter { it.action == "disable" })
    assertEquals(listOf("com.test.analytics"), r.session.store.recorded())
  }

  @Test
  fun `всё защищено прошивкой — не пишем «Готово», раз ничего не отключилось`() {
    val tv = FakeTv(installed).apply { protectedPkgs += installed }
    val r = run(tv)
    r.session.clean(r.session.plan().filter { it.action == "disable" })
    assertFalse(r.text, r.text.contains("Готово"))
    assertTrue(r.text, r.text.contains("Ничего не отключено"))
  }

  @Test
  fun `связь пропала, когда журнал откладывался — невключённое не забыто`() {
    val tv = FakeTv(installed)
    val root = Files.createTempDirectory("chistytv-audit").toFile()
    val r = run(tv, root)
    r.session.clean(r.session.plan().filter { it.action == "disable" })
    tv.refuseEnable += "com.test.ads"
    val lossy = run(LosesReply(tv) { it.startsWith("mv ") }, root)
    attempt { lossy.session.restore() }
    assertEquals(listOf("com.test.ads"), tv.disabled)
    assertTrue("в журнале осталось невключённое", "com.test.ads" in run(tv, root).session.store.recorded())
  }

  @Test
  fun `вернуть как было возвращает и DNS`() {
    val tv = FakeTv(installed).apply { dnsMode = "hostname"; dnsSpec = "dns.google" }
    val r = run(tv)
    assertEquals(TvSession.DnsResult.ENABLED, r.session.enableDns())
    r.session.restore()
    assertEquals("hostname dns.google", "${tv.dnsMode} ${tv.dnsSpec}")
    assertFalse(r.text, r.text.contains("нет журнала"))
    // AdGuard, который человек настроил сам, — его выбор
    val own = FakeTv(installed).apply { dnsMode = "hostname"; dnsSpec = TvSession.ADGUARD_DNS }
    run(own).session.restore()
    assertEquals(TvSession.ADGUARD_DNS, own.dnsSpec)
  }

  @Test
  fun `связь пропала при проверке DNS — говорим, что он уже включён и не проверен`() {
    val tv = FakeTv(installed)
    val r = run(LosesReply(tv) { it.contains("sslip.io") })
    attempt { r.session.enableDns() }
    assertEquals(TvSession.ADGUARD_DNS, tv.dnsSpec)
    assertTrue(r.text, r.text.contains("не успел проверить"))
    // Прежняя настройка записана на телевизоре, и откат её вернёт
    run(tv).session.restore()
    assertEquals("opportunistic null", "${tv.dnsMode} ${tv.dnsSpec}")
  }

  @Test
  fun `откат не включает Mi TV+, который человек отключил сам`() {
    val tv = FakeTv(listOf("com.google.android.tvlauncher", "com.mitv.tvhome.mitvplus")).apply { disabled += "com.mitv.tvhome.mitvplus" }
    val r = run(tv, db = realDb)
    r.session.restore()
    assertEquals(r.text, listOf("com.mitv.tvhome.mitvplus"), tv.disabled)
  }

  @Test
  fun `откат не назначает главным заводское меню`() {
    // Кандидаты на «Домой» из отчёта с Xiaomi MiTV-MOSR1: com.duokan.factorytest/.FactoryLauncher
    val ours = TvSession.LAUNCHER_PACKAGE
    val tv = FakeTv(listOf(ours, "com.duokan.factorytest", "com.mitv.tvhome")).apply {
      thirdParty += ours
      homeApps += listOf("com.duokan.factorytest/.FactoryLauncher", "com.mitv.tvhome/.MainActivity", "$ours/.MainActivity")
      home = "$ours/.MainActivity"
    }
    run(tv).session.restore()
    assertEquals("com.mitv.tvhome/.MainActivity", tv.home)
  }

  // ─── Главный экран ──────────────────────────────────────────────────

  @Test
  fun `связь пропала посреди жёсткого способа — лаунчер не остаётся отключённым без парного пакета`() {
    // launcherx без setupwraith — перезагрузка по кругу; setupwraith без launcherx безвреден
    val tv = FakeTv(installed + stock)
    val r = run(LosesReply(tv) { it.startsWith("pm disable-user") })
    attempt { r.session.disableStockLauncher() }
    assertEquals(listOf("com.test.wraith"), tv.disabled)
  }

  @Test
  fun `жёсткий способ отменён — в журнале и отчёте следов нет`() {
    val tv = FakeTv(installed + stock).apply { protectedPkgs += "com.test.wraith" }
    val r = run(tv)
    assertEquals(TvSession.HardResult.REVERTED, r.session.disableStockLauncher())
    assertTrue(tv.disabled.isEmpty())
    assertEquals(emptyList<String>(), r.session.store.recorded())
    assertFalse(r.session.report("тест", emptyList()).full.contains("Включились снова"))
  }

  @Test
  fun `медленный телевизор — новый главный экран открылся не за три секунды`() {
    val tv = FakeTv(installed + stock).apply { homeWorks = true; homeSlowChecks = 1 }
    val r = run(tv)
    assertEquals(r.text, TvSession.HomeResult.OPENS, r.session.makeLauncherHome())
  }

  @Test
  fun `Android 6 — нет утилиты cmd, не советуем повторять без конца`() {
    val tv = FakeTv(installed + "com.leanbitlab.ltvL").apply { props["ro.build.version.sdk"] = "23"; props["ro.build.version.release"] = "6.0" }
    val r = run(tv)
    r.session.makeLauncherHome()
    assertFalse(r.text, r.text.contains("попробуйте снова"))
    assertTrue(r.text, r.text.contains("Android 6.0") && r.text.contains("«Домой»"))
  }

  // ─── Клавиатура ─────────────────────────────────────────────────────

  @Test
  fun `клавиатура появляется в системе не сразу после установки`() {
    val tv = FakeTv(installed + listOf("ru.yandex.androidkeyboard.tv", TvSession.LEANKEY_PACKAGE)).apply { lateIme = TvSession.LEANKEY_PACKAGE; lateImeCalls = 2 }
    val r = run(tv)
    assertEquals(r.text, TvSession.KeyboardResult.SWITCHED, r.session.installLeanKey())
  }

  // ─── Сообщения и отчёт ──────────────────────────────────────────────

  @Test
  fun `Android 6 не даёт отключать — не отправляем в DNS, которого там нет`() {
    val tv = FakeTv(installed, refuse = true).apply { props["ro.build.version.sdk"] = "23"; props["ro.build.version.release"] = "6.0" }
    val r = run(tv)
    r.session.clean(r.session.plan())
    assertTrue(r.text, r.text.contains("в роутере"))
  }

  @Test
  fun `подсказка про рекламные ряды — не ошибка и в отчёт не идёт`() {
    val r = run(FakeTv(installed))
    r.session.clean(r.session.plan())
    val hint = r.lines.single { it.text.contains("рисует сам штатный лаунчер") }
    assertTrue(hint.tone.name, hint.tone !in setOf(Tone.WARN, Tone.FAIL))
  }

  private fun cinemaReport(): TvReport {
    val tv = FakeTv(listOf("com.google.android.tvlauncher", "com.miui.tv.analytics", "ru.ivi.client")).apply {
      thirdParty += "ru.ivi.client"
      homeApps += "com.google.android.tvlauncher/.MainActivity"
    }
    val r = run(tv, db = realDb)
    r.session.clean(r.session.plan())
    return r.session.report("тест", listOf("Не применилось: ru.ivi.client"))
  }

  @Test
  fun `отчёт не называет приложения человека`() {
    val rep = cinemaReport()
    assertFalse(rep.full, rep.full.contains("ru.ivi.client"))
    assertTrue(rep.full, rep.full.contains("com.miui.tv.analytics") && rep.full.contains("и ещё 1 из ваших приложений"))
  }

  @Test
  fun `краткий отчёт называет главный экран и что отключено`() {
    val body = java.net.URLDecoder.decode(cinemaReport().url(2000), "UTF-8")
    assertTrue(body, body.contains("Краткий отчёт"))
    assertTrue(body, body.contains("**Главный экран:** com.google.android.tvlauncher/.MainActivity"))
    assertTrue(body, body.contains("**Отключил ЧистыйТВ:** com.miui.tv.analytics"))
  }
}
