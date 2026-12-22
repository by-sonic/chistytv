package ru.bysonic.chistytv.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import ru.bysonic.chistytv.core.AppRelease
import ru.bysonic.chistytv.core.AppUpdate
import ru.bysonic.chistytv.core.Net
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Обновление самого приложения. Ставит его Android и только с согласия человека: окно «Обновить приложение?» — системное */
class AppUpdater(private val ctx: Context, private val net: Net) {
  private val file = File(ctx.cacheDir, "update/ChistyTV.apk")

  /** Новее ли что-нибудь на GitHub. Нет связи — исключение */
  fun find(current: String): AppRelease? = AppUpdate.latest(net.text(AppUpdate.RELEASES))?.takeIf { AppUpdate.isNewer(it.version, current) }

  /** Скачать, проверить и передать системному установщику; дальше отвечает [UpdateReceiver] */
  fun install(release: AppRelease) {
    try {
      file.parentFile?.mkdirs()
      net.download(release.apkUrl, file)
      AppUpdate.problem(file, release, ownCerts())?.let { throw IOException(it) }
      val new = ctx.packageManager.getPackageArchiveInfo(file.path, 0)
      val now = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
      if (new == null || new.packageName != ctx.packageName || PackageInfoCompat.getLongVersionCode(new) <= PackageInfoCompat.getLongVersionCode(now)) {
        throw IOException("В выпуске ${release.version} лежит не то приложение. Обновлять не буду.")
      }
      commit()
    } finally {
      file.delete()
    }
  }

  private fun commit() {
    val installer = ctx.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    params.setAppPackageName(ctx.packageName)
    params.setSize(file.length())
    val id = installer.createSession(params)
    try {
      installer.openSession(id).use { s ->
        s.openWrite(file.name, 0, file.length()).use { out ->
          file.inputStream().use { it.copyTo(out) }
          s.fsync(out)
        }
        // Изменяемый: система дописывает в ответ состояние установки и окно подтверждения
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        s.commit(PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java), flags).intentSender)
      }
    } catch (e: Exception) {
      runCatching { installer.abandonSession(id) }
      throw e
    }
  }

  /** SHA-256 сертификатов, которыми подписано установленное приложение */
  private fun ownCerts(): Set<String> {
    @Suppress("DEPRECATION")
    val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
    } else {
      ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES).signatures
    }
    return signatures.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
  }
}

/** Ответы системного установщика. Удачное обновление сюда не доходит: приложение к этому моменту уже перезапущено */
class UpdateReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
    if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
      val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
      runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { onFailed?.invoke("Android не показал окно установки. Попробуйте ещё раз.") }
      return
    }
    if (status == PackageInstaller.STATUS_SUCCESS) return
    onFailed?.invoke(
      when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> "Обновление отменено."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "На телефоне не хватает места для обновления."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Телефон запретил установку. Разрешите ЧистомуТВ устанавливать приложения в настройках Android."
        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Android не принял обновление поверх этой версии. Скачайте его со страницы выпуска."
        else -> "Android не установил обновление: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "причину не назвал"}"
      },
    )
  }

  companion object {
    @Volatile var onFailed: ((String) -> Unit)? = null
  }
}
