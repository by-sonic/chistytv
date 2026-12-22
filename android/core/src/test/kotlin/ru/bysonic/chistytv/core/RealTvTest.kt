package ru.bysonic.chistytv.core

import dadb.AdbKeyPair
import dadb.Dadb
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Те же операции на настоящем adbd по сети — эмулятор Android TV 9 или живой телевизор:
 *   CHISTYTV_IT_ADB=127.0.0.1:15555 ./gradlew :core:test --tests '*RealTvTest*'
 * Без переменной тест пропускается. Нужен интернет: APK качаются с GitHub, как у пользователя.
 */
class RealTvTest {
  private class DadbAdb(private val dadb: Dadb) : Adb {
    override fun shell(command: String): String = dadb.shell(command).allOutput.trim()

    override fun push(source: File, remotePath: String) {
      // Права 0644 явно: на Windows у файлов нет unix-атрибутов, которые dadb читает по умолчанию
      dadb.push(source, remotePath, 420, source.lastModified())
    }
  }

  private val repo = File(System.getProperty("chistytv.repo"))
  private val db = Db.parse(File(repo, "data/packages.json").readText())
  private val lines = mutableListOf<Line>()
  private val text get() = lines.joinToString("\n") { it.text }

  @Before
  fun need() = assumeTrue("CHISTYTV_IT_ADB не задан — пропускаю тест на настоящем ТВ", target != null)

  private fun session(): TvSession {
    val net = HttpNet()
    val apks = ApkCache(File(workDir, "apk"), net, openAsset = { File(repo, "data/$it").inputStream() })
    return TvSession(DadbAdb(connection), db, workDir, apks, net, Output { lines += it; println("  ${it.tone} ${it.text}") })
  }

  @Test
  fun `сведения о телевизоре и платформа`() {
    val s = session()
    println("ТВ: ${s.info.title}, Android ${s.info.android} (SDK ${s.info.sdk}), ${s.info.abiList}, приложений ${s.info.installed.size}")
    assertTrue(s.info.sdk >= 21)
    assertTrue(s.info.installed.size > 20)
    assertTrue("Android TV распознан: ${s.platforms.map { it.id }}", s.platforms.any { it.id == "google" })
  }

  @Test
  fun `нет памяти — кэш чистится, ошибка понятная`() {
    val s = session()
    // Забиваем /data файлами — только на эмуляторе, живой телевизор так не мучаем
    assumeTrue("только на эмуляторе", s.adb.shell("getprop ro.kernel.qemu") == "1")
    val free = s.freeMb()
    assertTrue("stat -f отвечает: $free", free != null && free > 0)
    // Нужен настоящий APK: пустышку Android отвергает раньше, чем проверит место
    val apk = File(repo, "android/app/build/outputs/apk/release/app-release.apk")
    assumeTrue("нет собранного app-release.apk", apk.exists())
    val fill = "/data/local/tmp/chistytv-fill"
    try {
      s.adb.shell(
        "mkdir -p $fill; i=0; while [ \$(stat -f -c %a /data) -gt 270000 ]; do fallocate -l 1000000000 $fill/\$i || break; i=\$((i+1)); done; " +
          "while [ \$(stat -f -c %a /data) -gt 5000 ]; do fallocate -l 10000000 $fill/\$i || break; i=\$((i+1)); done",
      )
      assertTrue(!s.installApk(apk, "Тест"))
      assertTrue(text, text.contains("мало памяти") && text.contains("Удалите ненужные приложения"))
      assertTrue(text, text.contains("Тест не установился: Requested internal only, but not enough space") || text.contains("Не удалось передать"))
      assertTrue(text, !text.contains("ExceptionUtils"))
    } finally {
      s.adb.shell("rm -rf $fill")
    }
  }

  @Test
  fun `лаунчер убран мимо ЧистогоТВ — откат находит и возвращает`() {
    val s = session()
    assumeTrue("только на эмуляторе", s.adb.shell("getprop ro.kernel.qemu") == "1")
    val launcher = "com.google.android.tvlauncher"
    assertTrue("на чистом ТВ искать нечего: ${s.removedHome()}", s.removedHome().isEmpty())
    for (remove in listOf("pm uninstall -k --user 0 $launcher", "pm disable-user --user 0 $launcher")) {
      s.adb.shell(remove)
      assertEquals(remove, listOf(launcher), s.removedHome())
      s.restore()
      val now = s.refresh()
      assertTrue(text, launcher in now.installed && launcher !in now.disabled)
    }
  }

  @Test
  fun `чистка по настоящей базе и откат`() {
    val s = session()
    val recommended = s.plan().filter { it.action == "disable" }
    println("Рекомендовано к отключению: ${recommended.map { it.id }}")
    assumeTrue("на этой прошивке нечего отключать", recommended.isNotEmpty())
    val r = s.clean(recommended)
    val disabledNow = TvInfo.parsePackages(s.adb.shell("pm list packages -d"))
    assertTrue(text, recommended.all { it.id in disabledNow })
    assertEquals(recommended.size, r.disable!!.done.size)
    assertTrue("журнал на ТВ", s.adb.shell("cat ${TvStore.TV_JOURNAL}").contains(recommended[0].id))

    s.restore()
    val after = TvInfo.parsePackages(s.adb.shell("pm list packages -d"))
    assertTrue(text, recommended.none { it.id in after })
  }

  @Test
  fun `DNS включается с проверкой и выключается`() {
    val s = session()
    val r = s.enableDns()
    println("DNS: $r")
    assertTrue(r in setOf(TvSession.DnsResult.ENABLED, TvSession.DnsResult.ENABLED_UNCHECKED, TvSession.DnsResult.ROLLED_BACK))
    if (r != TvSession.DnsResult.ROLLED_BACK) assertTrue(s.dnsState().enabled)
    s.disableDns()
    assertTrue(!s.dnsState().enabled)
  }

  @Test
  fun `подходящий лаунчер ставится и назначается главным экраном`() {
    val s = session()
    if (!s.usesBundledLauncher && !s.launcherInstalled && ApkSources.abi(s.info) == "x86") {
      // У LTvLauncher нет x86-сборки: на x86-телевизоре честно объясняем, а не падаем молча
      assertTrue(!s.installLauncher())
      assertTrue(text, text.contains("нет сборки под процессор"))
      assumeTrue("LTvLauncher не ставится на x86 — главный экран проверяется на ARM-телевизоре", false)
    }
    if (!s.launcherInstalled) assertTrue(text, s.installLauncher())
    assertTrue(s.launcherInstalled)
    val home = s.makeLauncherHome()
    println("Главный экран: $home, фокус: ${s.focusedActivity()}")
    assertTrue(text, home != TvSession.HomeResult.NO_ACTIVITY)
  }

  @Test
  fun `SmartTube и Happ с GitHub, подписка уходит в Happ`() {
    val s = session()
    if (!s.smartTubeCurrent) assertTrue(text, s.installSmartTube())
    if (!s.happInstalled && ApkSources.abi(s.info) == "x86") {
      assertTrue(!s.installHapp())
      assertTrue(text, text.contains("нет сборки под процессор"))
      assumeTrue("У Happ нет x86-сборки — подписка проверяется на ARM-телевизоре", false)
    }
    if (!s.happInstalled) assertTrue(text, s.installHapp())
    assertTrue(s.smartTubeCurrent && s.happInstalled)
    assertEquals(text, TvSession.HappResult.Sent, s.sendHappSubscription("https://example.com/sub/chistytv-test"))
  }

  /** Журнал на настоящих pm и sh: обрыв связи, отказ, откат и отмена. Пакет — заставка, она есть в любом образе */
  @Test
  fun `журнал отката переживает обрыв связи`() {
    val pkg = "com.android.dreams.basic"
    val s = session()
    assumeTrue("только на эмуляторе", s.adb.shell("getprop ro.kernel.qemu") == "1")
    assumeTrue("нет $pkg", pkg in s.info.installed)
    s.adb.shell("rm -rf ${TvStore.TV_DIR}")
    val one = Db(packages = listOf(PackageEntry(id = pkg, action = "disable", title = "Заставка"), PackageEntry(id = "com.no.such.pkg", action = "disable", title = "Нет такого")))
    val root = Files.createTempDirectory("chistytv-journal").toFile()
    fun on(adb: Adb) = TvSession(adb, one, root, ApkCache(File(root, "apk"), HttpNet()), HttpNet(), Output { lines += it; println("  ${it.tone} ${it.text}") })
    fun off() = TvInfo.parsePackages(s.adb.shell("pm list packages -d"))
    try {
      val lossy = object : Adb by s.adb {
        override fun shell(command: String): String = s.adb.shell(command).also { if (command.startsWith("pm disable-user")) throw java.io.IOException("обрыв") }
      }
      assertTrue(runCatching { on(lossy).disable(one.packages.take(1)) }.isFailure)
      assertTrue("ТВ успел отключить", pkg in off())
      on(s.adb).restore()
      assertTrue(text, pkg !in off())

      // Отказ на несуществующем пакете в журнал не попадает, отключённый — в обоих журналах
      val t = on(s.adb)
      t.disable(one.packages)
      assertEquals(pkg, s.adb.shell("cat ${TvStore.TV_JOURNAL}"))
      assertEquals(listOf(pkg), t.store.recorded())
      // Невключённое остаётся в новом журнале, прежний отложен
      t.store.archiveJournal(listOf(pkg, "com.second.left"))
      assertEquals("$pkg\ncom.second.left", s.adb.shell("cat ${TvStore.TV_JOURNAL}"))
      t.store.forgetEverywhere(listOf(pkg))
      assertEquals(listOf("com.second.left"), t.store.recorded())
      t.store.forgetEverywhere(listOf("com.second.left"))
      assertEquals("", s.adb.shell("cat ${TvStore.TV_JOURNAL} 2>/dev/null"))
    } finally {
      s.adb.shell("pm enable $pkg")
      s.adb.shell("rm -rf ${TvStore.TV_DIR}")
    }
  }

  /** LeanKey с GitHub ставится и включается настоящим ime set, «Вернуть как было» отдаёт клавиатуру обратно */
  @Test
  fun `клавиатура LeanKey и откат`() {
    val s = session()
    assumeTrue("только на эмуляторе", s.adb.shell("getprop ro.kernel.qemu") == "1")
    val stock = s.currentKeyboard()
    try {
      assertEquals(text, TvSession.KeyboardResult.SWITCHED, s.installLeanKey())
      assertTrue(text, s.currentKeyboard().startsWith("${TvSession.LEANKEY_PACKAGE}/"))
      assertTrue(s.ourKeyboardIsDefault())
      assertEquals(text, true, s.restore().keyboard)
      assertEquals(stock, s.currentKeyboard())
    } finally {
      s.adb.shell("pm uninstall ${TvSession.LEANKEY_PACKAGE}")
      s.adb.shell("ime set '$stock'")
      s.adb.shell("rm -f ${TvStore.TV_KEYBOARD}")
    }
  }

  /** Встроенный Gboard (эмулятор Android TV): включается без файла, поверх системного ничего не ставится */
  @Test
  fun `клавиатура встроенный Gboard`() {
    val s = session()
    assumeTrue("Gboard на этом ТВ нет", s.gboardInstalled)
    val stock = s.currentKeyboard()
    try {
      // Сначала уводим клавиатуру на LeanKey, чтобы смена на Gboard была настоящей
      assertEquals(text, TvSession.KeyboardResult.SWITCHED, s.installLeanKey())
      assertEquals(text, TvSession.KeyboardResult.SWITCHED, s.installGboard(File("не нужен.apk")))
      assertTrue(text, s.currentKeyboard().startsWith("${TvSession.GBOARD_PACKAGE}/"))
      assertTrue(s.gboardInstalled)
    } finally {
      s.adb.shell("pm uninstall ${TvSession.LEANKEY_PACKAGE}")
      s.adb.shell("ime set '$stock'")
      s.adb.shell("rm -f ${TvStore.TV_KEYBOARD}")
    }
  }

  companion object {
    private val target: String? = System.getenv("CHISTYTV_IT_ADB")
    private val workDir: File by lazy { Files.createTempDirectory("chistytv-it").toFile() }

    private val connection: Dadb by lazy {
      val (host, port) = target!!.split(":").let { it[0] to (it.getOrNull(1)?.toInt() ?: 5555) }
      // Постоянный ключ, как ~/.android/adbkey у компьютера: «Всегда разрешать» на ТВ нажимается один раз
      val dir = File(System.getProperty("user.home"), ".chistytv").apply { mkdirs() }
      val priv = File(dir, "it-adbkey")
      val pub = File(dir, "it-adbkey.pub")
      if (!priv.exists() || !pub.exists()) AdbKeyPair.generate(priv, pub)
      Dadb.create(host, port, AdbKeyPair.read(priv, pub), connectTimeout = 10_000, socketTimeout = 120_000)
    }

    @JvmStatic
    @AfterClass
    fun close() {
      if (target != null) runCatching { connection.close() }
    }
  }
}
