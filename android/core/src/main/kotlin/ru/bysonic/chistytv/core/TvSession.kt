package ru.bysonic.chistytv.core

import java.io.File
import java.io.IOException
import java.util.Base64
import kotlin.random.Random

/**
 * Всё, что ЧистыйТВ делает с телевизором, — перенос src/main.ps1 один в один:
 * те же команды, те же проверки и защита, те же тексты. Вопросы скрипта («Д/н», номера)
 * здесь — параметры: их задаёт экран приложения.
 */
class TvSession(
  val adb: Adb,
  val db: Db,
  private val storeRoot: File,
  private val apks: ApkCache,
  private val net: Net,
  var out: Output = Output.None,
  private val sleep: (Long) -> Unit = { Thread.sleep(it) },
  private val random: Random = Random.Default,
) {
  val planner = Planner(db)

  var info: TvInfo = TvInfo.read(adb)
    private set

  val store: TvStore get() = TvStore(storeRoot, info, adb)

  fun refresh(): TvInfo = TvInfo.read(adb).also { info = it }

  val platforms: List<Platform> get() = planner.platforms(info)

  fun plan(): List<PackageEntry> = planner.plan(info)

  // ─── Чистка и откат ─────────────────────────────────────────────────

  data class DisableResult(val done: List<PackageEntry>, val failed: List<Pair<PackageEntry, String>>, val refused: Boolean, val notApplied: List<PackageEntry>)

  fun disable(entries: List<PackageEntry>): DisableResult {
    val done = mutableListOf<PackageEntry>()
    val failed = mutableListOf<Pair<PackageEntry, String>>()
    var protected = 0
    val store = store
    for (e in entries) {
      // Обрыв связи (исключение ниже) оставит запись: ТВ мог успеть отключить пакет
      store.intend(e.id)
      // По одному пакету на вызов: в цепочке команд pm может молча остановиться после первой
      var r = adb.shell("pm disable-user --user 0 ${e.id}")
      // Прошивка Homatics на Android 14 отвечает «This command is illegal!» на --user 0, а без него отключает
      if (ILLEGAL.containsMatchIn(r)) r = adb.shell("pm disable-user ${e.id}")
      if (r.isBlank() || ADB_OFFLINE.containsMatchIn(r)) throw IOException("Команда отключения ${e.id} не подтверждена через ADB. Проверьте соединение с телевизором.")
      if (DISABLED.containsMatchIn(r)) {
        store.record(e.id)
        out.ok("${e.title} (${e.id})")
        done += e
      } else if (PROTECTED.containsMatchIn(r)) {
        store.forget(e.id)
        // Производитель внёс пакет в список защищённых: shell его не отключит, остальным это не мешает
        out.warn("${e.title} (${e.id}): прошивка защищает этот пакет, отключить его нельзя.")
        failed += e to r
        protected++
      } else {
        store.forget(e.id)
        out.warn("${e.id}: ${shortError(r)}")
        failed += e to r
      }
    }
    val now = TvInfo.parsePackages(adb.shell("pm list packages -d"))
    val notApplied = entries.filter { it.id !in now }
    val refused = done.isEmpty() && entries.size > protected
    if (refused) {
      out.fail("Прошивка не даёт отключать пакеты. " + if (info.sdk >= PRIVATE_DNS_SDK) "Тогда остаётся блокировка рекламы через DNS." else ROUTER_DNS_HINT)
    } else if (notApplied.isNotEmpty()) {
      out.warn("Не применилось: ${notApplied.joinToString(", ") { it.id }}")
    }
    return DisableResult(done, failed, refused, notApplied)
  }

  data class CleanResult(val backup: File?, val disable: DisableResult?, val homeHint: Boolean)

  /** Чистка: бэкап, отключение выбранного, подсказка про рекламные ряды штатного лаунчера */
  fun clean(selected: List<PackageEntry>): CleanResult {
    if (selected.isEmpty()) {
      out.ok("Известного мусора не нашёл — или он уже отключён.")
      return CleanResult(null, null, false)
    }
    val backup = store.backup(info)
    out.ok("Бэкап: ${backup.name}")
    val r = disable(selected)
    refresh()
    if (r.done.isEmpty()) {
      if (!r.refused) out.info("Ничего не отключено.")
    } else {
      out.ok("Готово. Перезагрузите телевизор и проверьте, что всё нужное работает.")
      out.hint("Что-то сломалось — откройте ЧистыйТВ и выберите «Вернуть как было».")
    }
    // Чистка убирает рекламные сервисы и слежку, но ряды «рекомендаций» на главном экране рисует сам
    // штатный лаунчер. Его не отключаем — иначе ТВ останется без главного экрана.
    val hint = info.installed.none { it in KNOWN_LAUNCHERS }
    if (hint) {
      // Это подсказка, а не сбой: в «Что не получилось» отчёта она попадать не должна
      out.hint(
        "Ряды с рекламой на главном экране рисует сам штатный лаунчер — чистка его не трогает, иначе ТВ " +
          "останется без главного экрана. Чтобы убрать и их, выберите «Новый главный экран без рекламных рядов».",
      )
    }
    return CleanResult(backup, r, hint)
  }

  /** home, keyboard и dns: null — менять не пришлось, true — вернули штатное, false — не вышло */
  data class RestoreResult(
    val restored: List<String>,
    val failed: List<String>,
    val hadJournal: Boolean,
    val home: Boolean? = null,
    val keyboard: Boolean? = null,
    val dns: Boolean? = null,
  )

  /**
   * Штатный лаунчер, удалённый или отключённый мимо ЧистогоТВ (вручную, ассистентом): в журнале его нет.
   * Отключённое прошивкой (enabled=2) не трогаем: только то, что отключил человек (enabled=3).
   */
  fun removedHome(): List<String> {
    fun list(command: String) = TvInfo.parsePackages(adb.shell(command))
      .filter { TvStore.SAFE_PKG.matches(it) && it !in KNOWN_LAUNCHERS && HOME_NAME.containsMatchIn(it) && "updater" !in it }
      // У сервисов рекламных рядов и каналов (Mi TV+) тоже бывает launcher или tvhome в имени
      .filterNot { p -> db.entry(p)?.let { it.action == "disable" || it.group == "streaming" } == true }
    val now = list("pm list packages").toSet()
    return list("pm list packages -u").filter { it !in now } +
      list("pm list packages -d").filter { "enabled=3" in adb.shell("dumpsys package $it") }
  }

  fun restore(): RestoreResult {
    val store = store
    val recorded = store.recorded()
    val home = removedHome() - recorded.toSet()
    if (home.isNotEmpty()) out.info("Нашёл штатный главный экран, убранный не через ЧистыйТВ: ${home.joinToString(", ")}")
    val pkgs = recorded + home
    if (pkgs.isEmpty()) {
      // Мягкий способ «Нового главного экрана» и смена клавиатуры ничего не отключают и в журнал не попадают
      val homeBack = restoreStockHome()
      val keyboardBack = restoreKeyboard()
      val dnsBack = restoreDns()
      if (homeBack == null && keyboardBack == null && dnsBack == null) out.warn("Для этого телевизора нет журнала ЧистогоТВ — возвращать нечего.")
      return RestoreResult(emptyList(), emptyList(), false, homeBack, keyboardBack, dnsBack)
    }
    val present = TvInfo.parsePackages(adb.shell("pm list packages"))
    val answers = pkgs.associateWith { p ->
      // Удалённому для пользователя pm enable отвечает «enabled», а на ТВ он так и не появляется: сначала вернуть
      val back = if (p in present) "" else adb.shell("cmd package install-existing $p")
      "$back\n" + adb.shell("pm enable $p")
    }
    // Ответ pm — не доказательство: смотрим, что на самом деле стало на телевизоре
    val now = refresh()
    val ok = mutableListOf<String>()
    val bad = mutableListOf<String>()
    for ((p, r) in answers) {
      when {
        p in now.installed && p !in now.disabled -> { out.ok(p); ok += p }
        // Обновление прошивки убрало пакет совсем — включать нечего
        p !in now.installed && GONE.containsMatchIn(r) -> out.info("$p: такого приложения на телевизоре больше нет")
        else -> { out.warn("$p: ${shortError(r)}"); bad += p }
      }
    }
    // Журнал откладываем в сторону, а то, что не включилось, остаётся в новом журнале — чтобы повторить
    store.archiveJournal(bad)
    if (bad.isEmpty()) {
      out.ok("Все отключённые ЧистымТВ приложения включены. Перезагрузите телевизор.")
    } else {
      out.warn("Не включилось: ${bad.joinToString(", ")}. Они остались в журнале — перезагрузите телевизор и нажмите «Вернуть как было» ещё раз.")
    }
    // Штатный лаунчер уже включён выше — теперь можно отдать ему кнопку «Домой»
    return RestoreResult(ok, bad, true, restoreStockHome(), restoreKeyboard(), restoreDns())
  }

  private fun homeComponents(command: String): List<String> = adb.shell(command).lines().map { it.trim() }
    .filter { Regex("^[\\w.]+/[\\w.$]+$").matches(it) }

  /** «Домой» сейчас открывает лаунчер, который поставил ЧистыйТВ (set-home-activity из «Нового главного экрана») */
  fun ourLauncherIsHome(): Boolean =
    homeComponents("cmd package resolve-activity $HOME_ARGS").lastOrNull()?.substringBefore('/') in KNOWN_LAUNCHERS

  /**
   * Вернуть кнопку «Домой» штатному главному экрану. Наш лаунчер не удаляем: его можно открыть из приложений.
   * null — менять было нечего, true — вернули, false — не получилось.
   */
  fun restoreStockHome(): Boolean? {
    if (!ourLauncherIsHome()) return null
    val system = TvInfo.parsePackages(adb.shell("pm list packages -s")).toSet()
    val enabled = TvInfo.parsePackages(adb.shell("pm list packages -e")).toSet()
    val candidates = homeComponents("cmd package query-activities $HOME_ARGS").distinct().filter {
      val p = it.substringBefore('/')
      p in system && p in enabled && p !in KNOWN_LAUNCHERS && !NOT_HOME.containsMatchIn(it)
    }
    val known = db.packages.filter { it.launcher }.map { it.id }
    val stock = candidates.firstOrNull { it.substringBefore('/') in known } ?: candidates.firstOrNull()
    if (stock == null) {
      out.warn("Не нашёл штатный главный экран: «Домой» пока открывает лаунчер ЧистогоТВ.")
      out.hint(STOCK_HOME_HINT)
      return false
    }
    val r = adb.shell("cmd package set-home-activity $stock")
    if (ourLauncherIsHome()) {
      out.warn("Не удалось вернуть штатный главный экран: ${shortError(r)}")
      out.hint(STOCK_HOME_HINT)
      return false
    }
    out.ok("Кнопка «Домой» снова открывает штатный главный экран (${stock.substringBefore('/')}).")
    return true
  }

  // ─── Установка приложений ───────────────────────────────────────────

  /** Свободно во внутренней памяти (/data), МБ. stat -f есть в toybox с Android 6; нет ответа — null */
  fun freeMb(): Long? {
    val m = Regex("^(\\d+) (\\d+)$").find(adb.shell("stat -f -c '%a %S' /data")) ?: return null
    return m.groupValues[1].toLong() * m.groupValues[2].toLong() / (1024 * 1024)
  }

  /** pm trim-caches: система освобождает место за счёт кэша приложений. Данные и настройки не трогаются. */
  private fun clearTvCache() {
    val before = freeMb()
    adb.shell("pm trim-caches 999G")
    val after = freeMb()
    if (before != null && after != null) out.info("Кэш приложений очищен: свободно $after МБ (было $before МБ).")
  }

  /** Передать и поставить; ошибка передачи — строка с «push: » */
  private fun sendApk(file: File, remote: String): String {
    try {
      adb.push(file, remote)
    } catch (e: Exception) {
      adb.shell("rm -f $remote")
      return "push: ${e.message}"
    }
    val r = adb.shell("pm install -r $remote")
    adb.shell("rm -f $remote")
    return r
  }

  fun installApk(file: File, label: String): Boolean {
    // push + pm install: на Android 14 «adb install» может зависнуть, ожидая подтверждения на экране
    val remote = "/data/local/tmp/chistytv.apk"
    // Место с запасом: APK лежит во временной папке, при установке копируется и распаковывается
    val needMb = (file.length() * 3 + 1024 * 1024 - 1) / (1024 * 1024) + 50
    var trimmed = false
    val free = freeMb()
    if (free != null && free < needMb) {
      out.warn("На телевизоре мало памяти: свободно $free МБ, для $label нужно около $needMb МБ. Очищаю кэш приложений…")
      clearTvCache()
      trimmed = true
    }
    var r = sendApk(file, remote)
    if (NO_SPACE.containsMatchIn(r) && !trimmed) {
      out.warn("На телевизоре не хватило памяти — очищаю кэш приложений и пробую ещё раз…")
      clearTvCache()
      r = sendApk(file, remote)
    }
    if (r.contains("Success")) {
      out.ok("$label установлен")
      return true
    }
    if (r.startsWith("push: ")) out.fail("Не удалось передать $label: ${shortError(r.removePrefix("push: "))}")
    else out.fail("$label не установился: ${shortError(r)}")
    if (NO_SPACE.containsMatchIn(r)) {
      val now = freeMb()?.let { "свободно $it МБ, " }.orEmpty()
      out.hint("Во внутренней памяти телевизора не хватает места даже после очистки кэша (${now}нужно около $needMb МБ).")
      out.hint("Удалите ненужные приложения: Настройки → Приложения (обычно больше всего весят игры и онлайн-кинотеатры), и попробуйте снова.")
    }
    if (r.contains("VERIFICATION_FAILURE")) out.hint("Прошивка запрещает установку сторонних приложений по ADB.")
    if (r.contains("NO_MATCHING_ABIS")) out.hint("У $label нет сборки под процессор этого телевизора (${info.abiList}).")
    if (r.contains("OLDER_SDK")) out.hint("Эта версия $label не поддерживает Android ${info.android}: нужна версия постарше.")
    if (r.contains("VERSION_DOWNGRADE")) out.hint("На телевизоре уже стоит более новая версия $label.")
    return false
  }

  // ─── YouTube: SmartTube + Happ ──────────────────────────────────────

  /** Какая сборка SmartTube стоит: новая, старая (после смены ключа не обновляется) или никакой */
  val smartTubeInstalled: List<String> get() = SMARTTUBE_PACKAGES.filter { it in info.installed }

  val smartTubeCurrent: Boolean get() = smartTubeInstalled.any { it == "org.smarttube.stable" || it == "org.smarttube.beta" }

  val happInstalled: Boolean get() = HAPP_PACKAGE in info.installed

  fun installSmartTube(): Boolean {
    val old = smartTubeInstalled
    if (!smartTubeCurrent && old.isNotEmpty()) {
      out.warn("Стоит старая сборка SmartTube (${old.joinToString(", ")}): после смены ключа разработчика она не обновляется. Поставлю новую рядом, старую потом можно удалить.")
    }
    val apk = apks.get("smarttube", out) { ApkSources.smartTube(info) }
    return installApk(apk, "SmartTube").also {
      refresh()
      if (it) out.hint("Реклама убирается только в SmartTube: в обычном приложении YouTube она останется. Смотрите через SmartTube.")
    }
  }

  fun installHapp(): Boolean {
    val apk = apks.get("happ", out) { ApkSources.happ }
    return installApk(apk, "Happ").also { refresh() }
  }

  sealed interface HappResult {
    data object Sent : HappResult
    data object BadUrl : HappResult
    data class Rejected(val reason: String) : HappResult
  }

  fun sendHappSubscription(sub: String): HappResult {
    if (!isSubscriptionUrl(sub)) {
      out.fail("Это не похоже на ссылку подписки.")
      return HappResult.BadUrl
    }
    val r = adb.shell("am start -a android.intent.action.VIEW -p $HAPP_PACKAGE -d 'happ://add/$sub'")
    if (!Regex("Error|Exception|unable to resolve", RegexOption.IGNORE_CASE).containsMatchIn(r)) {
      out.ok("Подписка отправлена в Happ. На телевизоре подтвердите добавление и разрешите VPN-подключение.")
      out.hint("В Happ выберите сервер (лучше «Автовыбор») и включите VPN, затем откройте SmartTube.")
      return HappResult.Sent
    }
    val reason = r.lines().firstOrNull { Regex("Error|Exception", RegexOption.IGNORE_CASE).containsMatchIn(it) } ?: r
    out.warn("Happ не принял ссылку напрямую: $reason")
    return HappResult.Rejected(reason)
  }

  /** Официальный способ Happ для ТВ: «Web Import» на телевизоре показывает 5-значный код. Ссылка идёт через check.happ.su */
  fun happWebImport(input: String, sub: String): Boolean {
    // Код часто вводят с пробелом или дефисом, как он разбит на экране
    val code = happCode(input)
    if (code == null) {
      out.fail("Введите 5 символов (латинские буквы или цифры) с экрана «Web Import» в Happ.")
      return false
    }
    if (!isSubscriptionUrl(sub)) {
      out.fail("Это не похоже на ссылку подписки.")
      return false
    }
    val data = Base64.getEncoder().encodeToString(sub.toByteArray())
    return try {
      val status = net.postJson("https://check.happ.su/sendtv/$code", "{\"data\":\"$data\"}")
      if (status in 200..299) {
        out.ok("Отправлено. Подтвердите добавление подписки в Happ на телевизоре.")
        true
      } else {
        out.fail("Сервер Happ не принял код: HTTP $status")
        false
      }
    } catch (e: Exception) {
      out.fail("Сервер Happ не принял код: ${e.message}")
      false
    }
  }

  // ─── DNS ────────────────────────────────────────────────────────────

  data class DnsState(val mode: String, val spec: String) {
    /** Включён именно AdGuard DNS (свой частный DNS пользователя — не наш, его не трогаем) */
    val enabled get() = mode == "hostname" && spec == ADGUARD_DNS

    /** Как сказать человеку, что стоит */
    val title: String get() = when (mode) {
      "hostname" -> "частный DNS $spec"
      "off" -> "частный DNS выключен"
      else -> "автоматический режим"
    }
  }

  fun dnsState(): DnsState = DnsState(
    adb.shell("settings get global private_dns_mode").trim(),
    adb.shell("settings get global private_dns_specifier").trim(),
  )

  /** Вернуть настройку DNS в точности: и режим, и сервер; чего не было — удалить */
  private fun putDns(s: DnsState) {
    if (s.mode in listOf("off", "opportunistic", "hostname")) adb.shell("settings put global private_dns_mode ${s.mode}")
    else adb.shell("settings delete global private_dns_mode")
    if (s.spec != "null" && DNS_HOST.matches(s.spec)) adb.shell("settings put global private_dns_specifier ${s.spec}")
    else adb.shell("settings delete global private_dns_specifier")
  }

  /** Находит ли ТВ адрес по имени. Строку «PING host (ip)» ping печатает только после того, как имя нашлось */
  private fun tvResolves(host: String): Boolean = Regex("PING \\S+ \\(\\d", RegexOption.IGNORE_CASE)
    .containsMatchIn(adb.shell("ping -c 1 -W 2 $host 2>&1"))

  /** Есть ли у ТВ интернет сейчас — до смены DNS */
  fun tvDnsWorks(): Boolean = tvResolves("connectivitycheck.gstatic.com")

  /**
   * Работает ли интернет с новым DNS. Имя, которое ТВ уже искал, приходит из кэша даже при сломанном DNS
   * (так на Android 9), поэтому спрашиваем свежее: sslip.io отвечает адресом, зашитым в само имя, и такого
   * имени в кэше нет. Недоступен sslip.io — одно из известных имён, которые ещё не проверяли.
   * Android 10+ после смены DNS сам перепроверяет сеть, вместе с HTTPS, — без VALIDATED интернета нет.
   */
  private fun newDnsWorks(attempt: Int): Boolean {
    val fresh = "ct${random.nextInt(100_000, 1_000_000)}.1-1-1-1.sslip.io"
    if (!tvResolves(fresh) && !tvResolves(FRESH_HOSTS[attempt % FRESH_HOSTS.size])) return false
    return info.sdk < 29 || networkValidated() != false
  }

  /** Вердикт Android по активной сети: проверена ли она и не сломан ли частный DNS; null — не разобрали вывод */
  fun networkValidated(): Boolean? {
    val dump = adb.shell("dumpsys connectivity")
    val id = Regex("Active default network: (\\d+)").find(dump)?.groupValues?.get(1) ?: return null
    val line = dump.lines().firstOrNull { "network{$id}" in it && "Capabilities: " in it } ?: return null
    val caps = Regex("Capabilities: (\\S+)").find(line)?.groupValues?.get(1)?.split('&') ?: return null
    return "VALIDATED" in caps && "PRIVATE_DNS_BROKEN" !in caps
  }

  enum class DnsResult { TOO_OLD, ENABLED, ENABLED_UNCHECKED, ROLLED_BACK }

  fun enableDns(): DnsResult {
    if (info.sdk < PRIVATE_DNS_SDK) {
      out.warn("Нужен Android 9 и новее. $ROUTER_DNS_HINT")
      return DnsResult.TOO_OLD
    }
    val before = dnsState()
    // Что стояло до ЧистогоТВ — на сам телевизор: «Выключить» вернёт это и с другого телефона, и скриптом
    val wasBefore = if (before.enabled) store.dnsBefore() ?: DEFAULT_DNS else before.also { store.saveDnsBefore(it) }
    val online = tvDnsWorks()
    if (!online) out.warn("У телевизора сейчас нет интернета — проверить DNS не получится.")
    adb.shell("settings put global private_dns_specifier $ADGUARD_DNS")
    adb.shell("settings put global private_dns_mode hostname")
    if (!online) {
      out.ok("Включено. Если после появления интернета ТВ напишет «нет связи» — выключите здесь же.")
      return DnsResult.ENABLED_UNCHECKED
    }
    // Частный DNS ходит по порту 853. Если его режет провайдер или роутер, ТВ остаётся без интернета —
    // проверяем и при неудаче сразу возвращаем как было
    out.info("Проверяю, что интернет на ТВ работает с новым DNS…")
    try {
      repeat(4) {
        sleep(2000)
        if (newDnsWorks(it)) {
          out.ok("Включено, интернет работает. Отключить можно здесь же или в настройках сети ТВ.")
          return DnsResult.ENABLED
        }
      }
    } catch (e: IOException) {
      out.warn("AdGuard DNS уже включён, но я не успел проверить его. Если на ТВ пропал интернет, переподключитесь и выключите AdGuard DNS здесь или нажмите «Вернуть как было».")
      throw e
    }
    putDns(wasBefore)
    store.clearDnsBefore()
    out.warn("С AdGuard DNS телевизор остался без интернета: провайдер или роутер не пропускают DNS-over-TLS (порт 853).")
    out.ok("Вернул DNS как было (${wasBefore.title}).")
    out.hint("Можно прописать AdGuard DNS в роутере (94.140.14.14 и 94.140.15.15) — тогда реклама режется у всех устройств дома.")
    return DnsResult.ROLLED_BACK
  }

  fun disableDns() {
    val was = store.dnsBefore()?.takeIf { !it.enabled }
    putDns(was ?: DEFAULT_DNS)
    store.clearDnsBefore()
    if (was != null) out.ok("AdGuard DNS выключен, вернул как было: ${was.title}")
    else out.ok("Частный DNS выключен")
  }

  /** AdGuard DNS включил ЧистыйТВ (прежняя настройка записана на телевизоре), и он всё ещё включён */
  fun ourDnsIsOn(): Boolean = store.dnsBefore() != null && dnsState().enabled

  /** Откат DNS: вернуть настройку до ЧистогоТВ. null — менять нечего, в том числе если AdGuard человек настроил сам */
  fun restoreDns(): Boolean? {
    if (!ourDnsIsOn()) return null
    disableDns()
    return !dnsState().enabled
  }

  // ─── Клавиатура: Gboard из файла или LeanKey ────────────────────────

  /** Клавиатура по умолчанию: «пакет/служба» */
  fun currentKeyboard(): String = adb.shell("settings get secure default_input_method").trim()

  /** Все клавиатуры на ТВ, включая выключенные */
  private fun keyboards(): List<String> = adb.shell("ime list -a -s").lines().map { it.trim() }.filter { IME_ID.matches(it) }

  /** Клавиатуру по умолчанию поменял ЧистыйТВ: прежняя записана на телевизоре и сейчас не она */
  fun ourKeyboardIsDefault(): Boolean = store.keyboardBefore()?.let { it != currentKeyboard() } ?: false

  val gboardInstalled: Boolean get() = GBOARD_PACKAGE in info.installed
  val leanKeyInstalled: Boolean get() = LEANKEY_PACKAGE in info.installed

  enum class KeyboardResult { SWITCHED, NOT_SWITCHED, NOT_INSTALLED, BAD_FILE }

  /** LeanKey — открытая клавиатура для ТВ от автора SmartTube, с русской раскладкой; не нужны сервисы Google */
  fun installLeanKey(): KeyboardResult {
    if (!leanKeyInstalled) {
      val apk = apks.get("leankey", out) { ApkSources.leanKey(net) }
      val installed = installApk(apk, "LeanKey")
      refresh()
      if (!installed) return KeyboardResult.NOT_INSTALLED
    }
    return switchKeyboard(LEANKEY_PACKAGE, "LeanKey")
  }

  /**
   * Gboard. Его APK есть только в Google Play, поэтому файл человек скачивает сам (APKMirror),
   * а мы до установки проверяем, что это именно Gboard и подписан Google. Уже стоит (Google TV) — просто включаем.
   */
  fun installGboard(file: File?): KeyboardResult {
    if (gboardInstalled) {
      // Поверх встроенного в прошивку Gboard не ставим: на Android 9 неудачное обновление системной
      // клавиатуры убирает её до перезагрузки (проверено на эмуляторе Android TV 9). Просто включаем.
      if (file != null) out.info("Gboard уже есть на телевизоре — включаю его, файл не нужен.")
    } else if (file != null) {
      val problem = ApkSignature.gboardProblem(file)
      if (problem != null) {
        out.fail(problem)
        return KeyboardResult.BAD_FILE
      }
      out.ok("Файл проверен: Gboard, подписан Google.")
      val installed = installApk(file, "Gboard")
      refresh()
      if (!installed) return KeyboardResult.NOT_INSTALLED
    } else {
      out.fail("Gboard на телевизоре нет — выберите скачанный APK.")
      return KeyboardResult.NOT_INSTALLED
    }
    return switchKeyboard(GBOARD_PACKAGE, "Gboard")
  }

  private fun switchKeyboard(pkg: String, label: String): KeyboardResult {
    // О только что установленной клавиатуре система узнаёт из рассылки, на медленном ТВ — через несколько секунд
    var id = keyboards().firstOrNull { it.substringBefore('/') == pkg }
    for (i in 1..KEYBOARD_WAITS) {
      if (id != null) break
      sleep(2000)
      id = keyboards().firstOrNull { it.substringBefore('/') == pkg }
    }
    if (id == null) {
      out.fail("$label установлен, но система не видит его как клавиатуру. Перезагрузите телевизор и попробуйте снова.")
      return KeyboardResult.NOT_SWITCHED
    }
    val before = currentKeyboard()
    // Запоминаем только самую первую, штатную: при переходе LeanKey → Gboard откат всё равно вернёт штатную
    if (store.keyboardBefore() == null && IME_ID.matches(before) && before != id) store.saveKeyboardBefore(before)
    adb.shell("ime enable '$id'")
    val r = adb.shell("ime set '$id'")
    if (currentKeyboard() != id) {
      out.warn("Прошивка не дала включить $label: ${shortError(r)}")
      out.hint(keyboardHint(label))
      return KeyboardResult.NOT_SWITCHED
    }
    out.ok("Клавиатура по умолчанию — $label. Откройте поиск на телевизоре и проверьте.")
    out.hint("Прежнюю клавиатуру вернёт «Вернуть как было». Сама она не удаляется и не отключается.")
    return KeyboardResult.SWITCHED
  }

  /** Вернуть клавиатуру, которая была до ЧистогоТВ. null — менять было нечего. */
  fun restoreKeyboard(): Boolean? {
    val store = store
    val before = store.keyboardBefore() ?: return null
    if (currentKeyboard() == before) {
      store.clearKeyboardBefore()
      return null
    }
    if (before !in keyboards()) {
      out.warn("Прежней клавиатуры ($before) на телевизоре больше нет — оставляю текущую.")
      store.clearKeyboardBefore()
      return false
    }
    adb.shell("ime enable '$before'")
    val r = adb.shell("ime set '$before'")
    if (currentKeyboard() != before) {
      out.warn("Не удалось вернуть прежнюю клавиатуру: ${shortError(r)}")
      out.hint(keyboardHint("прежнюю клавиатуру"))
      return false
    }
    store.clearKeyboardBefore()
    out.ok("Клавиатура снова прежняя (${before.substringBefore('/')}).")
    return true
  }

  private fun keyboardHint(label: String) =
    "Вручную: на ТВ Настройки → Устройство (или «Система») → Клавиатура / «Язык и ввод» → «Текущая клавиатура» → $label."

  // ─── Отчёт ──────────────────────────────────────────────────────────

  /** tool — чем собран отчёт, problems — что не получилось за этот запуск */
  fun report(tool: String, problems: List<String>): TvReport {
    val now = refresh()
    val system = TvInfo.parsePackages(adb.shell("pm list packages -s"))
    val third = TvInfo.parsePackages(adb.shell("pm list packages -3"))
    // Приложения человека в отчёт не идут, даже если он отключил их через ЧистыйТВ. Свои — называем
    val personal = third - KNOWN_LAUNCHERS - SMARTTUBE_PACKAGES.toSet() - setOf(HAPP_PACKAGE, GBOARD_PACKAGE, LEANKEY_PACKAGE)
    fun names(pkgs: List<String>): String {
      val (hidden, shown) = pkgs.partition { it in personal }
      if (hidden.isEmpty()) return shown.joinToString(", ").ifEmpty { "ничего" }
      return if (shown.isEmpty()) "${hidden.size} из ваших приложений" else shown.joinToString(", ") + " и ещё ${hidden.size} из ваших приложений"
    }
    val known = db.packages.map { it.id }.toSet()
    val unknown = system.filter { it !in known }.sorted()
    val off = now.disabled.filter { it in system }.sorted()
    val homeArgs = "--brief -a android.intent.action.MAIN -c android.intent.category.HOME"
    // Сторонний главный экран называем только свой: остальные — выбор человека
    fun homes(command: String) = adb.shell(command).lines().map { it.trim() }.filter {
      Regex("^[\\w.]+/[\\w.$]+$").matches(it) && it.substringBefore('/').let { p -> p in system || p in KNOWN_LAUNCHERS }
    }
    val dns = dnsState().let { if (it.enabled) "AdGuard DNS" else if (it.mode == "hostname") "свой частный DNS" else it.title }
    val versionLine = "- **Собран:** $tool"
    val androidLine = "- **Android:** ${now.android} (SDK ${now.sdk}), ${now.abiList}"
    val platformLine = "- **Платформа:** ${platforms.joinToString(", ") { it.name }.ifEmpty { "не распознана" }}"
    val dnsLine = "- **Частный DNS:** $dns"
    val homeLine = "- **Главный экран:** ${homes("cmd package resolve-activity $homeArgs").lastOrNull() ?: "не определён"}"
    val homesLine = "- **Кандидаты:** ${homes("cmd package query-activities $homeArgs").distinct().joinToString(", ").ifEmpty { "нет данных" }}"
    val recorded = store.recorded()
    val recordedLine = "- **Отключил ЧистыйТВ:** ${names(recorded)}"
    val problemLines = problems.takeLast(15)
      .map { line -> personal.fold(TvReport.scrub(line)) { t, p -> t.replace(p, "<приложение>") } }
      .ifEmpty { listOf("ошибок в этом запуске нет") }
    val head = buildList {
      add("### Отчёт о телевизоре")
      add("")
      add(versionLine)
      add("- **Телевизор:** ${now.manufacturer} / ${now.brand} / ${now.model}, устройство ${prop("ro.product.device")}")
      add(androidLine)
      add("- **Сборка:** ${prop("ro.build.fingerprint")}")
      add("- **Чип:** ${prop("ro.board.platform")} / ${prop("ro.hardware")}")
      add(platformLine)
      add(homeLine)
      add(homesLine)
      add("- **Приложения:** всего ${now.installed.size}, системных ${system.size}, сторонних ${third.size}")
      add(dnsLine)
      add(recordedLine)
      add("- **Отключено на ТВ:** ${off.joinToString(", ").ifEmpty { "ничего" }}")
      // Отключал ЧистыйТВ, назад не возвращали, а пакет снова включён: его включила прошивка или магазин
      val back = recorded.filter { it in now.installed && it !in now.disabled }
      if (back.isNotEmpty()) add("- **Включились снова (не через ЧистыйТВ):** ${names(back)}")
      add("")
      add("**Что не получилось:**")
      problemLines.forEach { add("- $it") }
    }
    val tail = listOf("", "**Системные пакеты не из базы (${unknown.size}):**", "", "```text") + unknown + "```"
    val ask = listOf("", "**Что случилось:** (опишите своими словами)")
    return TvReport(
      title = "Отчёт: ${now.title}, Android ${now.android}",
      full = (head + tail + ask).joinToString("\n"),
      short = (head + ask).joinToString("\n"),
      // Чаще всего доходит только краткий отчёт: главный экран и отключённое в нём нужнее всего
      summary = listOf(versionLine, androidLine, platformLine, dnsLine, "- **Последнее сообщение:** ${problemLines.last()}", homeLine, recordedLine, homesLine),
    )
  }

  private fun prop(name: String) = adb.shell("getprop $name").trim()

  // ─── Главный экран ──────────────────────────────────────────────────

  val usesBundledLauncher: Boolean get() = info.sdk >= 26
  private val launcherPackage: String get() = if (usesBundledLauncher) LAUNCHER_PACKAGE else LEGACY_LAUNCHER_PACKAGE
  val launcherName: String get() = if (usesBundledLauncher) "CleanYourTV Launcher" else "LTvLauncher"
  val launcherInstalled: Boolean get() = launcherPackage in info.installed
  val launcherHomeHint: String get() = if (usesBundledLauncher) {
    "На ТВ откройте «Приложения» → «Главный экран». Удерживайте OK на плитке настроек и выберите «Настройки главного экрана» → «Главный экран по умолчанию», если прошивка предлагает выбор."
  } else {
    "На ТВ откройте Настройки → Специальные возможности → «Home Button Fix» (LTvLauncher) и включите. Затем нажмите «Домой» на пульте."
  }

  fun installLauncher(): Boolean {
    val installed = if (usesBundledLauncher) {
      apks.installBundledLauncher { installApk(it, launcherName) }
    } else {
      val apk = apks.get("ltvlauncher", out) { ApkSources.launcher(net, info) }
      installApk(apk, launcherName)
    }
    refresh()
    return installed
  }

  fun focusedActivity(): String = adb.shell("dumpsys activity activities").lines()
    .firstOrNull { Regex("topResumedActivity|mResumedActivity|mFocusedApp").containsMatchIn(it) }.orEmpty()

  fun homeOpensLauncher(): Boolean {
    adb.shell("input keyevent KEYCODE_HOME")
    var opened: String? = null
    // На медленном ТВ новый главный экран в первый раз открывается дольше трёх секунд
    for (pause in HOME_CHECKS) {
      sleep(pause)
      opened = Regex("""(?:^|\s)([\w.]+)/[\w.$]+""").find(focusedActivity())?.groupValues?.get(1) ?: opened
      if (opened == launcherPackage) return true
    }
    if (opened == null) throw IOException("Не удалось проверить открытый экран через ADB. Проверьте соединение с телевизором.")
    return false
  }

  enum class HomeResult { OPENS, STUBBORN, NO_ACTIVITY }

  private fun launcherComponent(): String? = adb.shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME -p $launcherPackage")
    .lines().map { it.trim() }.lastOrNull { it.substringBefore('/') == launcherPackage && Regex("""[\w.]+/[\w.$]+""").matches(it) }

  /** Назначить выбранный лаунчер главным экраном и проверить кнопкой «Домой» */
  fun makeLauncherHome(): HomeResult {
    if (info.sdk < CMD_SDK) {
      // Назначить главный экран командой можно с Android 7. Раньше система сама спрашивает по кнопке «Домой»
      out.warn("Android ${info.android} не умеет назначать главный экран по ADB: это делается на самом телевизоре.")
      out.hint("Нажмите «Домой» на пульте. Если ТВ спросит, чем открывать, выберите $launcherName и «Всегда». Не спросил — прошивка закрепила свой экран, и $launcherName открывается только из списка приложений.")
      return HomeResult.NO_ACTIVITY
    }
    val component = launcherComponent()
    if (component == null) {
      out.fail("Не нашёл экран лаунчера — откройте $launcherName на телевизоре один раз и попробуйте снова.")
      return HomeResult.NO_ACTIVITY
    }
    val r = adb.shell("cmd package set-home-activity $component")
    if (!r.contains("Success")) out.warn("set-home-activity: $r")
    if (homeOpensLauncher()) {
      out.ok("Кнопка «Домой» открывает $launcherName.")
      return HomeResult.OPENS
    }
    out.warn("Прошивка всё равно открывает штатный главный экран (так делает Google TV и часть Яндекс ТВ).")
    out.hint(launcherHomeHint)
    return HomeResult.STUBBORN
  }

  fun stockLaunchers(): List<PackageEntry> = planner.stockLaunchers(info)

  enum class HardResult { UNKNOWN_STOCK, NO_ACTIVITY, WIFI_OWNER, DONE, REVERTED, RESTORE_PENDING }

  /**
   * Жёсткий способ — отключить штатный лаунчер вместе с парными пакетами.
   * Пакет-владелец сохранённой сети Wi-Fi при отключении удаляет её — ТВ отвалится от Wi-Fi и ADB,
   * поэтому при любой помехе отменяем всё.
   */
  fun disableStockLauncher(): HardResult {
    val stock = stockLaunchers()
    if (stock.isEmpty()) {
      out.warn("Проверенного способа заменить штатный лаунчер на этой прошивке нет — оставляю как есть.")
      out.warn("Не удаляйте и не отключайте его сами или через ИИ-ассистента: телевизор может перестать загружаться дальше логотипа.")
      return HardResult.UNKNOWN_STOCK
    }
    if (launcherComponent() == null) {
      out.fail("Не удалось подтвердить через ADB, что $launcherName доступен как главный экран. Штатный экран оставлен включённым.")
      return HardResult.NO_ACTIVITY
    }
    val wifiOwners = adb.shell("dumpsys wifi | grep -o 'cname=[^ ]*'")
    if (ADB_OFFLINE.containsMatchIn(wifiOwners)) throw IOException("Не удалось проверить владельца сети Wi-Fi. Переподключитесь к телевизору.")
    val owners = stock.filter { wifiOwners.contains(it.id) }
    if (owners.isNotEmpty()) {
      out.warn("${owners.joinToString(", ") { it.id }} владеет сохранённой сетью Wi-Fi: после отключения ТВ потеряет Wi-Fi.")
      out.hint("Настройки → Сеть → «Забыть сеть», подключитесь к ней заново и попробуйте ещё раз.")
      return HardResult.WIFI_OWNER
    }
    val opens = try {
      // Сначала парные пакеты, лаунчер последним: launcherx без setupwraith уводит ТВ в перезагрузку по кругу,
      // а наоборот безопасно. Если связь оборвётся посередине, телевизор останется со штатным экраном.
      val result = disable(stock.sortedBy { it.launcher })
      result.failed.isEmpty() && result.notApplied.isEmpty() && homeOpensLauncher()
    } catch (e: IOException) {
      out.warn("Ошибка ADB при смене главного экрана: ${e.message}")
      false
    }
    if (opens) {
      refresh()
      out.ok("Готово: «Домой» открывает $launcherName.")
      return HardResult.DONE
    }
    out.warn("Смена главного экрана не подтвердилась. Включаю штатные пакеты.")
    val enabled = try {
      for (e in stock) adb.shell("pm enable ${e.id}")
      TvInfo.parsePackages(adb.shell("pm list packages -e"))
    } catch (e: IOException) {
      out.fail("Восстановление не подтверждено. Переподключитесь и выберите «Вернуть как было».")
      throw e
    }
    val unconfirmed = stock.filter { it.id !in enabled }
    if (unconfirmed.isNotEmpty()) {
      out.fail("Не подтверждено включение: ${unconfirmed.joinToString { it.id }}. Переподключитесь и выберите «Вернуть как было».")
      return HardResult.RESTORE_PENDING
    }
    store.forgetEverywhere(stock.map { it.id })
    refresh()
    out.ok("Штатные пакеты снова включены.")
    return HardResult.REVERTED
  }

  companion object {
    fun happCode(input: String): String? =
      input.replace(" ", "").replace("-", "").takeIf { it.matches(Regex("[A-Za-z0-9]{5}")) }

    private val ADB_OFFLINE = Regex("device offline|device unauthorized|no devices/emulators found", RegexOption.IGNORE_CASE)
    private val DISABLED = Regex("disabled-user|new state: disabled", RegexOption.IGNORE_CASE)
    private val PROTECTED = Regex("protected package", RegexOption.IGNORE_CASE)
    private val ILLEGAL = Regex("command is illegal", RegexOption.IGNORE_CASE)
    private val HOME_NAME = Regex("launcher|tvhome|\\.home$", RegexOption.IGNORE_CASE)
    /** Отвечают на «Домой», но главным экраном быть не должны: заглушка, заводское меню, мастер настройки */
    private val NOT_HOME = Regex("FallbackHome|factory|setupwizard|setupwraith|provision", RegexOption.IGNORE_CASE)
    private val GONE = Regex("Unknown package|doesn't exist|does not exist|not installed", RegexOption.IGNORE_CASE)
    private val NO_SPACE =Regex("INSUFFICIENT_STORAGE|not enough space|No space left", RegexOption.IGNORE_CASE)

    /** При исключении pm печатает весь стектрейс — оставляем суть: «Failure [...]» или текст исключения (как Get-ShortError у скрипта) */
    fun shortError(out: String): String {
      Regex("Failure \\[[^\\]]+\\]").find(out)?.let { return it.value }
      val lines = out.lines().map { it.trim() }
        .filter { it.isNotEmpty() && !Regex("^(at |\\.\\.\\. \\d+ more|Caused by)").containsMatchIn(it) }
      val reason = lines.firstNotNullOfOrNull { Regex("Exception: (?!.*Exception: )(.+)$").find(it)?.groupValues?.get(1) }
      val text = reason ?: lines.firstOrNull().orEmpty()
      return if (text.length > 300) text.take(300) + "…" else text
    }

    /** Пакеты SmartTube: новые (после смены ключа в конце 2025) и старые */
    val SMARTTUBE_PACKAGES = listOf("org.smarttube.stable", "org.smarttube.beta", "app.smarttube.fdroid", "com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta")
    const val HAPP_PACKAGE = "su.happ.proxyutility"
    const val GBOARD_PACKAGE = "com.google.android.inputmethod.latin"
    const val LEANKEY_PACKAGE = "org.liskovsoft.androidtv.rukeyboard"
    /** Страница Gboard для Android TV на APKMirror: в Google Play для ТВ без Google его не взять */
    const val GBOARD_URL = "https://www.apkmirror.com/apk/google-inc/gboard-the-google-keyboard-android-tv/"
    /** Id клавиатуры: пакет/служба. Без кавычек и пробелов — подставляем в shell в одинарных кавычках */
    val IME_ID = Regex("^[\\w.]+/[\\w.$]+$")
    const val LAUNCHER_PACKAGE = "com.gathin.tvhome"
    const val LEGACY_LAUNCHER_PACKAGE = "com.leanbitlab.ltvL"
    private val KNOWN_LAUNCHERS = setOf(LAUNCHER_PACKAGE, LEGACY_LAUNCHER_PACKAGE)
    private const val HOME_ARGS = "--brief -a android.intent.action.MAIN -c android.intent.category.HOME"
    const val STOCK_HOME_HINT = "Вручную: на ТВ Настройки → Приложения → «Главный экран» (или LTvLauncher) → «Удалить». После этого «Домой» снова откроет штатный экран."
    const val ADGUARD_DNS = "dns.adguard-dns.com"
    /** Частный DNS появился в Android 9, утилита cmd — в Android 7 */
    private const val PRIVATE_DNS_SDK = 28
    private const val CMD_SDK = 24
    private const val ROUTER_DNS_HINT = "Рекламу можно резать в роутере: пропишите там AdGuard DNS (94.140.14.14 и 94.140.15.15), и она уйдёт у всех устройств дома."
    private const val KEYBOARD_WAITS = 5
    private val HOME_CHECKS = listOf(3000L, 2000L, 2000L)

    /** Настройка Android по умолчанию — её ставим, если не знаем, что было до ЧистогоТВ */
    val DEFAULT_DNS = DnsState("opportunistic", "null")
    val DNS_HOST = Regex("^[A-Za-z0-9][A-Za-z0-9.-]*$")

    /** Запасные имена для проверки DNS, если sslip.io недоступен: телевизор вряд ли искал их недавно */
    val FRESH_HOSTS = listOf("dns.google", "one.one.one.one", "dns.quad9.net", "cloudflare-dns.com")

    /** Ссылка уходит в shell телевизора внутри одинарных кавычек: кавычки и пробелы недопустимы */
    fun isSubscriptionUrl(url: String): Boolean = Regex("^https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$()*+,;=%&]+$").matches(url)
  }
}
