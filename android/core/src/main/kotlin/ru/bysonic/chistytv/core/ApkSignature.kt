package ru.bysonic.chistytv.core

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.util.zip.ZipFile

/**
 * Кем подписан APK. Сверяем сертификат с закреплённым, сам расчёт подписи проверяет Android при установке:
 * подделка с чужим сертификатом не пройдёт здесь, а с подставленным нашим — на телевизоре.
 *
 * Android смотрит только самую новую схему, какую понимает (v3.1, v3, v2, иначе v1), и только первый сертификат
 * подписавшего. Поэтому нужный сертификат должен стоять первым в каждой схеме, что есть в файле: иначе открытый
 * сертификат издателя можно вписать туда, куда Android не посмотрит, а подписать APK своим ключом.
 */
object ApkSignature {
  /** SHA-256 сертификатов издателей — те же, что в src/main.ps1 */
  val PINS = mapOf(
    "smarttube" to "109735aa24fe85e2e1623ebb3b1ecc4bf4263f4c6374e4411d646bfa2eda482a",
    "happ" to "397e98abed03c5f263ffaf4e8a1043b2a59f538b99e75cf152fa05a7e8007d8d",
    "ltvlauncher" to "df819e5940a514f3d2d5d19d852c18e4cbe2d1d636cb92011b8c101dac72aa9a",
    "leankey" to "955ef7b51f8fb9e4036678471a9edea0bbb3bb9b02753f796d9d6bf19dc2002d",
  )

  /**
   * Ключи Google, которыми подписан Gboard. SHA-256 — ключ 58:E1:C4:13… (им же подписаны сервисы Google):
   * сверен с Gboard и GmsCore из образа Android TV. Второй ключ Google APKMirror называет только по SHA-1.
   */
  val GOOGLE_CERTS = setOf("1975b2f17177bc89a5dff31f9e64a6cae281a53dc1d1d59b1d147fe1c82afa00")
  val GOOGLE_CERTS_SHA1 = setOf("38918a453d07199354f8b19af05ec6562ced5788", "58e1c4133f7441ec3d2c270270a14802da47ba0e")

  /**
   * Gboard человек скачивает сам, поэтому проверяем до установки: обычный APK (не сборка из нескольких файлов),
   * в манифесте пакет Gboard, подписан Google. null — всё в порядке, иначе — что сказать человеку.
   */
  fun gboardProblem(file: File, google: Set<String> = GOOGLE_CERTS, googleSha1: Set<String> = GOOGLE_CERTS_SHA1): String? {
    val zip = try {
      ZipFile(file)
    } catch (e: IOException) {
      return "${file.name}: это не APK. На APKMirror скачайте вариант с пометкой APK."
    }
    zip.use {
      val manifest = it.getEntry("AndroidManifest.xml")
      if (manifest == null) {
        val bundle = it.entries().asSequence().any { e -> e.name.endsWith(".apk") }
        return if (bundle) "${file.name}: это сборка из нескольких файлов (BUNDLE). На APKMirror выберите вариант с пометкой APK."
        else "${file.name}: это не APK."
      }
      val bytes = it.getInputStream(manifest).use { s -> s.readBytes() }
      if (!contains(bytes, TvSession.GBOARD_PACKAGE.toByteArray(Charsets.UTF_16LE)) && !contains(bytes, TvSession.GBOARD_PACKAGE.toByteArray(Charsets.UTF_8))) {
        return "${file.name}: это не Gboard. Нужен «Gboard - the Google Keyboard (Android TV)»."
      }
    }
    fun byGoogle(cert: ByteArray) = digest("SHA-256", cert) in google || digest("SHA-1", cert) in googleSha1
    val schemes = schemes(file)
    // v1 Android проверяет, только когда новых схем нет. Подписавший там — любой из сертификатов, поэтому нужны все
    val signed = if (schemes.isNotEmpty()) schemes.all { certs -> certs.any(::byGoogle) } else v1Certs(file).let { it.isNotEmpty() && it.all(::byGoogle) }
    if (!signed) {
      return "${file.name}: файл не подписан Google — не ставлю. Скачайте Gboard заново с APKMirror."
    }
    return null
  }

  private fun contains(hay: ByteArray, needle: ByteArray): Boolean {
    if (needle.isEmpty() || hay.size < needle.size) return false
    outer@ for (i in 0..hay.size - needle.size) {
      for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
      return true
    }
    return false
  }

  /** Старая схема подписи v1 (файлы .RSA в META-INF): у части сборок Google нет блока v2/v3 */
  private fun digest(alg: String, der: ByteArray) = MessageDigest.getInstance(alg).digest(der).joinToString("") { "%02x".format(it) }

  private fun v1Certs(file: File): List<ByteArray> = try {
    ZipFile(file).use { zip ->
      zip.entries().asSequence()
        .filter { Regex("^META-INF/[^/]+\\.(RSA|DSA|EC)$", RegexOption.IGNORE_CASE).matches(it.name) }
        .flatMap { e -> zip.getInputStream(e).use { CertificateFactory.getInstance("X.509").generateCertificates(it) } }
        .map { it.encoded }
        .toList()
    }
  } catch (e: Exception) {
    emptyList()
  }

  private const val V2 = 0x7109871a
  private const val V3 = 0xf05368c0.toInt()
  private const val V31 = 0x1b93ad61

  /** Кем APK подписан по всем схемам сразу (v2, v3, v3.1): SHA-256 сертификатов; не разобрали или схемы расходятся — пусто */
  fun certHashes(file: File): Set<String> = schemes(file).map { certs -> certs.map { digest("SHA-256", it) }.toSet() }
    .reduceOrNull { a, b -> a intersect b }.orEmpty()

  /** По каждой схеме из блока подписи — сертификаты подписавших (DER, у каждого первый) */
  private fun schemes(file: File): List<List<ByteArray>> = try {
    RandomAccessFile(file, "r").use { read(it) }
  } catch (e: RuntimeException) {
    emptyList()
  } catch (e: IOException) {
    emptyList()
  }

  private fun bytes(f: RandomAccessFile, from: Long, n: Int): ByteBuffer {
    val a = ByteArray(n)
    f.seek(from)
    f.readFully(a)
    return ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
  }

  // Читаем только хвост файла и сам блок подписи: Happ весит 67 МБ
  private fun read(f: RandomAccessFile): List<List<ByteArray>> {
    val tailSize = minOf(f.length(), 65557L).toInt()
    val tail = bytes(f, f.length() - tailSize, tailSize)
    val eocd = (tailSize - 22 downTo 0).firstOrNull { tail.getInt(it) == 0x06054b50 } ?: return emptyList()
    val cd = tail.getInt(eocd + 16).toLong() and 0xffffffffL
    val footer = bytes(f, cd - 24, 24)
    if (String(footer.array(), 8, 16, Charsets.US_ASCII) != "APK Sig Block 42") return emptyList()
    val blockSize = footer.getLong(0).toInt()
    val b = bytes(f, cd - blockSize - 8, blockSize + 8)
    val out = mutableListOf<List<ByteArray>>()
    var pos = 8
    while (pos < blockSize + 8 - 24) {
      val len = b.getLong(pos).toInt()
      val id = b.getInt(pos + 8)
      if (id == V2 || id == V3 || id == V31) out += signers(b, pos + 12)
      pos += 8 + len
    }
    return out
  }

  private fun signers(b: ByteBuffer, value: Int): List<ByteArray> {
    val out = mutableListOf<ByteArray>()
    val seqEnd = value + 4 + u32(b, value)
    var s = value + 4
    while (s < seqEnd) {
      val signed = s + 8
      val certs = signed + 4 + u32(b, signed)
      val certsEnd = certs + 4 + u32(b, certs)
      val first = certs + 4
      if (first < certsEnd) out += b.array().copyOfRange(first + 4, first + 4 + u32(b, first))
      s += 4 + u32(b, s)
    }
    return out
  }

  private fun u32(b: ByteBuffer, at: Int): Int = b.getInt(at)
}
