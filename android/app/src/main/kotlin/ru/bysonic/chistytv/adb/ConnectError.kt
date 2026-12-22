package ru.bysonic.chistytv.adb

import io.github.muntashirakon.adb.AdbPairingRequiredException

/**
 * Что сказать человеку, когда телевизор не подключился. Причину ищем по всей цепочке исключений:
 * libadb заворачивает ошибку сокета в пустой IOException, и снаружи видно только его имя.
 */
fun explainConnect(e: Throwable, host: String, port: Int, vpn: Boolean): String {
  val chain = generateSequence(e) { it.cause }.take(10).toList()
  val m = chain.mapNotNull { it.message }.joinToString(" ")
  fun has(vararg words: String) = words.any { m.contains(it, ignoreCase = true) }
  return when {
    chain.any { it is AdbPairingRequiredException } ->
      "Телевизор просит подключение по коду: «Для разработчиков» → «Беспроводная отладка» → «Подключить по коду»."
    has("ECONNREFUSED", "refused") ->
      "$host:$port не принимает подключение. Проверьте, что на ТВ включена «Отладка по сети» (или «Отладка по USB») и телевизор не перезагружался."
    has("EHOSTUNREACH", "ENETUNREACH", "No route", "unreachable") ->
      "Телевизор недоступен. Телефон и ТВ должны быть в одной Wi-Fi сети" + if (vpn) "; VPN на телефоне может закрывать доступ к домашней сети." else "."
    has("ETIMEDOUT", "timed out", "timeout") || chain.any { it is InterruptedException } ->
      "Телевизор не ответил. Если на экране ТВ было окно «Разрешить отладку?» — подтвердите его и попробуйте ещё раз."
    else -> "Не подключился к $host:$port: ${m.ifBlank { e.javaClass.simpleName }}"
  }
}
