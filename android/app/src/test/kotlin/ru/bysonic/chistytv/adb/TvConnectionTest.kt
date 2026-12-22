package ru.bysonic.chistytv.adb

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Обрывы связи на настоящем протоколе ADB. Телевизор — [FakeAdbd] на localhost. */
class TvConnectionTest {
  private val closeables = mutableListOf<AutoCloseable>()

  @After
  fun cleanup() = closeables.reversed().forEach { runCatching { it.close() } }

  private fun connect(onOpen: FakeAdbd.Peer.(Int, String) -> Unit): TvConnection {
    val tv = FakeAdbd(onOpen).also { closeables += it }
    val c = TvConnection(TestKeys.keys, "тест", probeEveryMs = 200, probeTimeoutMs = 400).also { closeables += it }
    assertTrue(c.connect("127.0.0.1", tv.port))
    return c
  }

  /** Зависание — тоже провал: ждём ответа не дольше [seconds] секунд */
  private fun <T> within(seconds: Long, block: () -> T): T {
    val pool = Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }
    try {
      return pool.submit(Callable { block() }).get(seconds, TimeUnit.SECONDS)
    } catch (e: ExecutionException) {
      throw e.cause!!
    } finally {
      pool.shutdownNow()
    }
  }

  @Test
  fun `вывод команды и команда без вывода`() {
    val c = connect { id, dest ->
      if (dest == "shell:echo") send(okay(id), data(id, "привет\n".toByteArray()), finish(id)) else send(okay(id), finish(id))
    }
    assertEquals("привет", within(5) { c.shell("echo") })
    assertEquals("", within(5) { c.shell("settings put") })
    assertTrue(c.connected)
  }

  /** Отладка на ТВ выключена: порт закрыт. libadb прячет причину внутрь пустого IOException */
  @Test
  fun `телевизор не принимает подключение — подсказка, а не «IOException»`() {
    val closed = java.net.ServerSocket(0).use { it.localPort }
    val c = TvConnection(TestKeys.keys, "тест").also { closeables += it }
    val e = assertThrows(IOException::class.java) { within(5) { c.connect("127.0.0.1", closed) } }
    val text = explainConnect(e, "192.168.1.50", 5555, vpn = false)
    assertTrue(text, text.contains("не принимает подключение") && text.contains("Отладка по сети"))
    assertFalse(text, text.contains("Exception"))
  }

  @Test
  fun `телевизора нет в сети и таймаут — свои подсказки`() {
    fun wrapped(cause: Throwable) = IOException().apply { initCause(cause) }
    assertTrue(explainConnect(wrapped(java.net.NoRouteToHostException("Host unreachable")), "h", 1, vpn = false).contains("в одной Wi-Fi сети"))
    assertTrue(explainConnect(wrapped(java.net.ConnectException("failed to connect: EHOSTUNREACH (No route to host)")), "h", 1, vpn = true).contains("VPN на телефоне"))
    assertTrue(explainConnect(wrapped(java.net.ConnectException("failed to connect to /h (port 1): connect failed: ETIMEDOUT (Connection timed out)")), "h", 1, vpn = false).contains("не ответил"))
    val odd = explainConnect(IOException("что-то редкое"), "h", 1, vpn = false)
    assertTrue(odd, odd.contains("что-то редкое"))
  }

  /** cat несуществующего файла: OKAY и CLSE приходят сразу, поток закрыт раньше, чем его начали читать */
  @Test
  fun `команда без вывода не становится ошибкой, когда бы ни пришло закрытие`() {
    val c = connect { id, _ -> send(okay(id), finish(id)) }
    repeat(400) { assertEquals("", within(5) { c.shell("cat journal 2>/dev/null") }) }
  }

  @Test
  fun `связь оборвалась посреди вывода — это ошибка, а не короткий список`() {
    val c = connect { id, _ ->
      send(okay(id), data(id, "package:com.a\npackage:com.".toByteArray()))
      socket.close()
    }
    assertThrows(IOException::class.java) { within(5) { c.shell("pm list packages -d") } }
    assertFalse("приложение предложит переподключиться", c.connected)
  }

  @Test
  fun `длинный вывод одним пакетом не обрезается`() {
    val big = ByteArray(200_000) { ('a' + it % 26).code.toByte() }
    val c = connect { id, _ -> send(okay(id), data(id, big), finish(id)) }
    repeat(40) { assertEquals(big.size, within(5) { c.shell("dumpsys connectivity") }.length) }
  }

  @Test
  fun `телевизор замолчал посреди команды — связь потеряна, а не вечное ожидание`() {
    val c = connect { id, _ -> send(okay(id)); asleep = true }
    assertThrows(IOException::class.java) { within(5) { c.shell("pm disable-user --user 0 com.a") } }
    assertFalse(c.connected)
  }

  @Test
  fun `телевизор замолчал посреди передачи файла`() {
    val c = connect { id, _ -> send(okay(id)); asleep = true }
    val apk = File.createTempFile("push", ".apk").apply { writeBytes(ByteArray(300_000)) }
    assertThrows(IOException::class.java) { within(5) { c.push(apk, "/data/local/tmp/chistytv.apk") } }
    assertFalse(c.connected)
  }

  @Test
  fun `телевизор не отвечает на новую команду — понятная потеря связи без текста команды`() {
    val c = connect { _, _ -> asleep = true }
    val e = assertThrows(IOException::class.java) { within(5) { c.shell("am start -d 'happ://add/https://secret'") } }
    assertFalse(e.message, e.message.orEmpty().contains("secret"))
    assertFalse(c.connected)
  }

  @Test
  fun `долгая молчаливая команда не считается обрывом`() {
    // pm install на слабом ТВ молчит минутами, но на другие запросы телевизор отвечает
    val c = connect { id, dest ->
      if (dest.startsWith("shell:pm install")) Thread { Thread.sleep(1500); send(okay(id), data(id, "Success".toByteArray()), finish(id)) }.also { send(okay(id)) }.start()
      else send(okay(id), finish(id))
    }
    assertEquals("Success", within(5) { c.shell("pm install -r /data/local/tmp/chistytv.apk") })
    assertTrue(c.connected)
  }
}
