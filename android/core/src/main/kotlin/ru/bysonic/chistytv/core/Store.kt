package ru.bysonic.chistytv.core

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Бэкапы и журнал отката одного телевизора — в том же формате, что у chistytv.ps1:
 * <папка>/<Производитель-Модель>/disabled-by-chistytv.txt, по пакету в строке.
 *
 * Журнал дублируется на сам телевизор (/data/local/tmp/chistytv): тогда «Вернуть как было»
 * сработает и с другого телефона, и после переустановки приложения.
 */
class TvStore(root: File, info: TvInfo, private val adb: Adb, private val now: () -> Date = { Date() }) {
  val dir = File(root, info.key)
  val journal = File(dir, "disabled-by-chistytv.txt")

  private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(now())

  /**
   * Собираемся отключить пакет: запись в журнал на телефоне делаем до команды. Если связь оборвётся, ТВ мог
   * успеть её выполнить, и без записи «Вернуть как было» не узнает об этом пакете. Отказ прошивки — [forget].
   */
  fun intend(pkg: String) {
    if (pkg in localLines()) return
    dir.mkdirs()
    journal.appendText("$pkg\n")
  }

  fun record(pkg: String) {
    intend(pkg)
    // Имя пакета — только [\w.], в shell его можно подставлять как есть
    if (SAFE_PKG.matches(pkg)) adb.shell("mkdir -p $TV_DIR && echo $pkg >> $TV_JOURNAL")
  }

  /** Пакет не отключился: в журнале на телефоне ему не место. На телевизор такие записи не попадают */
  fun forget(pkg: String) = writeLocal(localLines() - pkg)

  /** Отключение отменили и подтвердили, что пакеты включены: убрать их из обоих журналов */
  fun forgetEverywhere(pkgs: Collection<String>) {
    writeLocal(localLines() - pkgs.toSet())
    val left = tvLines().filter { SAFE_PKG.matches(it) && it !in pkgs }
    if (left.isEmpty()) adb.shell("rm -f $TV_JOURNAL")
    else adb.shell("mkdir -p $TV_DIR && echo ${left.first()} > $TV_JOURNAL" + left.drop(1).joinToString("") { " && echo $it >> $TV_JOURNAL" })
  }

  private fun localLines(): List<String> =
    if (journal.exists()) journal.readText().removePrefix("\uFEFF").lines().map { it.trim() }.filter { it.isNotEmpty() } else emptyList()

  private fun writeLocal(lines: List<String>) {
    dir.mkdirs()
    if (lines.isEmpty()) journal.delete() else journal.writeText(lines.distinct().joinToString("\n", postfix = "\n"))
  }

  private fun tvLines(): List<String> = adb.shell("cat $TV_JOURNAL 2>/dev/null").lines().map { it.trim() }

  /** Всё, что отключал ЧистыйТВ: журнал на телефоне плюс журнал на телевизоре */
  fun recorded(): List<String> = (localLines() + tvLines()).filter { SAFE_PKG.matches(it) }.distinct()

  /**
   * После отката журнал не удаляем, а откладываем в сторону — как скрипт. Что не включилось ([left]), остаётся
   * в новом журнале: на телефоне — до обращения к ТВ, на телевизоре — одной командой, чтобы обрыв связи его не стёр.
   */
  fun archiveJournal(left: List<String> = emptyList()) {
    val s = stamp()
    if (journal.exists()) journal.renameTo(File(dir, "disabled-by-chistytv.txt.restored-$s"))
    writeLocal(left)
    adb.shell("mv $TV_JOURNAL $TV_JOURNAL.restored-$s 2>/dev/null" + left.filter { SAFE_PKG.matches(it) }.joinToString("") { "; echo $it >> $TV_JOURNAL" })
  }

  /** Настройка DNS до ЧистогоТВ: «Выключить» вернёт её. Хранится на ТВ — тот же файл читает скрипт. */
  fun saveDnsBefore(s: TvSession.DnsState) {
    if (!DNS_MODE.matches(s.mode) || !(s.spec == "null" || TvSession.DNS_HOST.matches(s.spec))) return
    adb.shell("mkdir -p $TV_DIR && echo '${s.mode} ${s.spec}' > $TV_DNS")
  }

  fun dnsBefore(): TvSession.DnsState? {
    val parts = adb.shell("cat $TV_DNS 2>/dev/null").trim().split(' ')
    if (parts.size != 2 || !DNS_MODE.matches(parts[0])) return null
    if (parts[1] != "null" && !TvSession.DNS_HOST.matches(parts[1])) return null
    return TvSession.DnsState(parts[0], parts[1])
  }

  fun clearDnsBefore() {
    adb.shell("rm -f $TV_DNS")
  }

  /** Клавиатура до ЧистогоТВ: «Вернуть как было» включит её. Хранится на ТВ — тот же файл читает скрипт. */
  fun saveKeyboardBefore(id: String) {
    if (!TvSession.IME_ID.matches(id)) return
    adb.shell("mkdir -p $TV_DIR && echo '$id' > $TV_KEYBOARD")
  }

  fun keyboardBefore(): String? = adb.shell("cat $TV_KEYBOARD 2>/dev/null").trim().takeIf { TvSession.IME_ID.matches(it) }

  fun clearKeyboardBefore() {
    adb.shell("rm -f $TV_KEYBOARD")
  }

  fun backup(info: TvInfo): File {
    val b = File(dir, stamp())
    b.mkdirs()
    File(b, "packages.txt").writeText(info.installed.joinToString("\n"))
    File(b, "disabled-before.txt").writeText(info.disabled.joinToString("\n"))
    File(b, "getprop.txt").writeText(adb.shell("getprop"))
    for (ns in listOf("global", "secure", "system")) File(b, "settings-$ns.txt").writeText(adb.shell("settings list $ns"))
    return b
  }

  companion object {
    const val TV_DIR = "/data/local/tmp/chistytv"
    const val TV_JOURNAL = "$TV_DIR/disabled-by-chistytv.txt"
    const val TV_DNS = "$TV_DIR/dns-before.txt"
    const val TV_KEYBOARD = "$TV_DIR/keyboard-before.txt"
    /** null — настройку ни разу не меняли */
    val DNS_MODE = Regex("^(off|opportunistic|hostname|null)$")
    val SAFE_PKG = Regex("^[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+$")
  }
}
