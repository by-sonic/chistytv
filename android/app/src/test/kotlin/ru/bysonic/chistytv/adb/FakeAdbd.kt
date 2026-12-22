package ru.bysonic.chistytv.adb

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Отладка телевизора на localhost: настоящий протокол ADB, а поведение (обрыв, молчание) задаёт тест.
 * Это макет: как рвут связь живые телевизоры, он не доказывает.
 */
class FakeAdbd(private val onOpen: Peer.(id: Int, destination: String) -> Unit) : Closeable {
  private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
  val port: Int get() = server.localPort

  init {
    thread(isDaemon = true) {
      while (!server.isClosed) {
        val s = try { server.accept() } catch (_: IOException) { break }
        thread(isDaemon = true) { runCatching { Peer(s).serve() } }
      }
    }
  }

  override fun close() = server.close()

  inner class Peer(val socket: Socket) {
    /** true — телевизор «заснул»: соединение открыто, но больше ни на что не отвечает */
    @Volatile var asleep = false

    fun serve() {
      val input = DataInputStream(socket.getInputStream())
      while (true) {
        val h = ByteArray(24).also { input.readFully(it) }.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }
        val (cmd, arg0, _, size) = List(4) { h.int }
        val payload = ByteArray(size).also { input.readFully(it) }
        if (asleep) continue
        when (cmd) {
          CNXN -> send(packet(CNXN, 0x01000000, 1024 * 1024, "device::".toByteArray()))
          OPEN -> onOpen(arg0, String(payload).trimEnd('\u0000'))
        }
      }
    }

    fun okay(id: Int) = packet(OKAY, id + 1000, id)
    fun data(id: Int, bytes: ByteArray) = packet(WRTE, id + 1000, id, bytes)
    fun finish(id: Int) = packet(CLSE, id + 1000, id)

    /** Несколько пакетов одной записью: приходят телефону вместе */
    fun send(vararg packets: ByteArray) = synchronized(this) {
      socket.getOutputStream().apply { write(packets.reduce { a, b -> a + b }); flush() }
    }
  }

  companion object {
    private const val CNXN = 0x4e584e43
    private const val OPEN = 0x4e45504f
    private const val OKAY = 0x59414b4f
    private const val CLSE = 0x45534c43
    private const val WRTE = 0x45545257

    private fun packet(cmd: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)): ByteArray =
      ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(cmd).putInt(arg0).putInt(arg1).putInt(payload.size).putInt(payload.sumOf { it.toInt() and 0xff }).putInt(cmd.inv())
        .put(payload).array()
  }
}
