package ru.bysonic.chistytv.adb

import java.nio.file.Files

/** Ключ телефона для тестов: без Android Keystore он хранится файлом, как на старых телефонах */
object TestKeys {
  val keys: AdbKeys by lazy { AdbKeys(Files.createTempDirectory("chistytv-keys").toFile()) }
}
