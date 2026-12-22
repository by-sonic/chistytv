package ru.bysonic.chistytv.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.MessageDigest

/** Выпуск приложения на GitHub */
data class AppRelease(val version: String, val apkUrl: String, val sha256: String?, val page: String)

/**
 * Обновление самого ЧистогоТВ. Новую версию ищем в выпусках на GitHub, файл проверяем до установки,
 * а ставит его Android: он ещё раз сверит ключ и спросит человека.
 */
object AppUpdate {
  const val RELEASES = "https://api.github.com/repos/by-sonic/chistytv/releases?per_page=20"
  const val DOWNLOADS = "https://github.com/by-sonic/chistytv/releases/download/"
  private const val TAG = "android-v"
  private const val APK = "ChistyTV.apk"

  /** Самая новая версия из списка выпусков; ответ не разобрали или подходящих нет — null */
  fun latest(json: String): AppRelease? {
    val list = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonArray ?: return null
    return list.mapNotNull { (it as? JsonObject)?.let(::release) }.maxWithOrNull { a, b -> compare(a.version, b.version) }
  }

  private fun release(r: JsonObject): AppRelease? {
    fun JsonObject.text(key: String) = runCatching { get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()
    fun flag(key: String) = runCatching { r[key]?.jsonPrimitive?.booleanOrNull }.getOrNull() == true
    if (flag("draft") || flag("prerelease")) return null
    val tag = r.text("tag_name")?.takeIf { it.startsWith(TAG) } ?: return null
    val version = tag.removePrefix(TAG).takeIf { numbers(it) != null } ?: return null
    // Адрес должен быть ровно таким, какой GitHub даёт файлу этого выпуска, — и никаким другим
    val url = "$DOWNLOADS$tag/$APK"
    val apk = (r["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.firstOrNull { it.text("browser_download_url") == url } ?: return null
    val sum = apk.text("digest")?.removePrefix("sha256:")?.lowercase()?.takeIf { Regex("^[0-9a-f]{64}$").matches(it) }
    return AppRelease(version, url, sum, "https://github.com/by-sonic/chistytv/releases/tag/$tag")
  }

  fun isNewer(candidate: String, current: String): Boolean = numbers(candidate) != null && numbers(current) != null && compare(candidate, current) > 0

  private fun numbers(version: String): List<Int>? =
    if (Regex("^\\d{1,6}(\\.\\d{1,6})*$").matches(version)) version.split('.').map { it.toInt() } else null

  private fun compare(a: String, b: String): Int {
    val x = numbers(a).orEmpty()
    val y = numbers(b).orEmpty()
    for (i in 0 until maxOf(x.size, y.size)) {
      val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
      if (d != 0) return d
    }
    return 0
  }

  /** Проверка скачанного файла: контрольная сумма GitHub и тот же ключ, что у установленного приложения. null — всё в порядке */
  fun problem(file: File, release: AppRelease, ownCerts: Set<String>): String? {
    if (release.sha256 != null && sha256(file) != release.sha256) return "Файл обновления повреждён при скачивании. Попробуйте ещё раз."
    if (ApkSignature.certHashes(file).none { it in ownCerts }) {
      return "Обновление подписано другим ключом, поэтому поверх не встанет. Скачайте его со страницы выпуска, удалите это приложение и установите заново."
    }
    return null
  }

  private fun sha256(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { s ->
      val buf = ByteArray(64 * 1024)
      while (true) {
        val n = s.read(buf)
        if (n < 0) break
        md.update(buf, 0, n)
      }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }
}
