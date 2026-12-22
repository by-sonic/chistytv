package ru.bysonic.chistytv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Обновление самого приложения: выбор версии на GitHub и проверка файла до установки */
class AppUpdateTest {
  private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

  private fun release(tag: String, extra: String = "", asset: String = "ChistyTV.apk", url: String = "${AppUpdate.DOWNLOADS}$tag/$asset") =
    """{"tag_name":"$tag","html_url":"https://github.com/by-sonic/chistytv/releases/tag/$tag"$extra,
       "assets":[{"name":"$asset","size":11812469,"digest":"sha256:${"ab".repeat(32)}","browser_download_url":"$url"}]}"""

  private fun latest(vararg r: String) = AppUpdate.latest("[${r.joinToString(",")}]")

  @Test
  fun `берём самую новую версию, а не самую верхнюю в списке`() {
    val r = latest(release("android-v1.0.9"), release("android-v1.0.13"), release("android-v1.0.10"))!!
    assertEquals("1.0.13", r.version)
    assertEquals("${AppUpdate.DOWNLOADS}android-v1.0.13/ChistyTV.apk", r.apkUrl)
    assertEquals("ab".repeat(32), r.sha256)
  }

  @Test
  fun `черновики, пробные версии, другие выпуски и выпуски без APK не берём`() {
    val r = latest(
      release("android-v2.0.0", ""","draft":true"""), release("android-v1.9.0", ""","prerelease":true"""),
      release("script-v3.0.0"), release("android-v1.8.0", asset = "notes.txt"), release("android-v1.0.13"),
    )
    assertEquals("1.0.13", r?.version)
    assertEquals(null, latest())
    assertEquals(null, AppUpdate.latest("""{"message":"API rate limit exceeded"}"""))
    assertEquals(null, AppUpdate.latest("<html>заглушка провайдера</html>"))
  }

  @Test
  fun `файл — только из выпусков ЧистогоТВ`() {
    assertEquals(null, latest(release("android-v1.0.14", url = "https://evil.example/ChistyTV.apk")))
    assertEquals(null, latest(release("android-v1.0.14", url = "https://github.com/by-sonic/chistytv/releases/download/../../../evil/x/ChistyTV.apk")))
  }

  @Test
  fun `версии сравниваем числами`() {
    assertTrue(AppUpdate.isNewer("1.0.13", "1.0.12"))
    assertTrue(AppUpdate.isNewer("1.0.10", "1.0.9"))
    assertTrue(AppUpdate.isNewer("1.1", "1.0.99"))
    assertFalse(AppUpdate.isNewer("1.0.13", "1.0.13"))
    assertFalse(AppUpdate.isNewer("1.0.9", "1.0.10"))
    assertFalse(AppUpdate.isNewer("1.0", "1.0.0"))
    assertFalse("непонятная версия — не обновление", AppUpdate.isNewer("скоро", "1.0.13"))
  }

  private fun u32(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
  private fun u64(v: Long) = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()

  private fun signedApk(cert: ByteArray): File {
    val certs = u32(cert.size) + cert
    val signed = u32(0) + u32(certs.size) + certs
    val signer = u32(signed.size) + signed
    val seq = u32(signer.size) + signer
    val value = u32(seq.size) + seq
    val pair = u64(4L + value.size) + u32(0x7109871a) + value
    val size = pair.size + 24L
    val block = u64(size) + pair + u64(size) + "APK Sig Block 42".toByteArray()
    val eocd = byteArrayOf(0x50, 0x4b, 5, 6) + ByteArray(12) + u32(block.size) + ByteArray(2)
    return File.createTempFile("update", ".apk").apply { writeBytes(block + eocd) }
  }

  @Test
  fun `файл проверяем до установки — сумма и ключ`() {
    val ours = "наш ключ".toByteArray()
    val apk = signedApk(ours)
    fun rel(sum: String?) = AppRelease("1.0.14", "", sum, "")
    assertEquals(null, AppUpdate.problem(apk, rel(sha(apk.readBytes())), setOf(sha(ours))))
    assertEquals("GitHub не всегда отдаёт сумму", null, AppUpdate.problem(apk, rel(null), setOf(sha(ours))))
    assertTrue(AppUpdate.problem(apk, rel("00".repeat(32)), setOf(sha(ours)))!!.contains("повреждён"))
    assertTrue(AppUpdate.problem(apk, rel(null), setOf(sha("чужой".toByteArray())))!!.contains("другим ключом"))
    assertTrue("свой ключ не узнали — не ставим", AppUpdate.problem(apk, rel(null), emptySet()) != null)
  }
}
