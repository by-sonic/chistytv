# Откуда данные

База `data/packages.json` собрана из реальных списков пакетов с телевизоров и отчётов пользователей.
Пакеты, назначение которых не подтверждено хотя бы одним списком с устройства, в базу не включены.

## Яндекс ТВ
- Хабр: отключение рекламы на Hartens с Яндекс ТВ — https://habr.com/ru/articles/1043666/
- 4PDA, тема Яндекс ТВ (руководство ADS_Darks и обсуждение) —
  https://4pda.to/forum/index.php?showtopic=1000256&view=findpost&p=124122067 ,
  https://4pda.to/forum/index.php?showtopic=1000256&view=findpost&p=135413290 ,
  https://4pda.to/forum/index.php?showtopic=1000256&st=25560 (чёрный экран после services.platform),
  https://4pda.to/forum/index.php?showtopic=1000256&st=25480 (com.yandex.tv.live и входы)
- 4PDA, сервисное меню CVTE — https://4pda.to/forum/index.php?showtopic=1042253&view=findpost&p=114157954

## Салют ТВ / SberBox
- 4PDA, официальный список безопасных к отключению пакетов SberBox —
  https://4pda.to/forum/index.php?showtopic=1005242&view=findpost&p=114136161
- 4PDA, Sber SBX — https://4pda.to/forum/index.php?showtopic=1044662&st=20 , &st=980
- Документация Сбера по ADB — https://developers.sber.ru/docs/ru/va/native/testing/adb

## Xiaomi, Haier, TCL, Hisense, Philips, Google TV
- CleanYourTV (MIT), списки по моделям — https://github.com/Gathin23/cleanyourtv/tree/main/examples
  и разбор ловушек — https://github.com/Gathin23/cleanyourtv/blob/main/docs/TROUBLESHOOTING.md
- CleanYourTV, Philips на плате PH0M_EA_T32 (Android 11 и 14, восемь телевизоров) —
  https://github.com/Gathin23/cleanyourtv/tree/main/examples/philips-50pud7406 ; также `philips-55oled707`,
  `philips-55pus7503` и https://github.com/Gathin23/cleanyourtv/blob/main/docs/devices/philips-55puk7100.md
- Хабр, Xiaomi на Android 11 — https://habr.com/ru/articles/1044486/
- Universal Android Debloater NG (описания и риски пакетов) —
  https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation

## Приложения
- SmartTube — https://github.com/yuliskov/SmartTube (пакеты `org.smarttube.stable` / `org.smarttube.beta`)
- Happ для Android TV — https://www.happ.su/main/faq/android-tv.md , API импорта на ТВ —
  https://www.happ.su/main/dev-docs/android-tv-api.md
- CleanYourTV Launcher 3.6 для Android TV 8 и новее собран из [тега v3.6.0](https://github.com/Gathin23/cleanyourtv/tree/f63a1ebcdcd63aae1ec1b6f62aa4d2a6858c116b/launcher) задачей `:app:assembleRelease` и подписан локально. SHA-256 файла `data/CleanYourTV-Launcher-3.6.apk` — `2711f35b112a9f645c97e5a857f2c5e366c775a43354f1b8667d2aa2ad186318`. [Лицензии приложения, шрифта и изображений](../data/licenses/CleanYourTV).
- LTvLauncher для более старых телевизоров — https://github.com/leanbitlab-org/LtvLauncher
- LeanKey Keyboard (MIT) — https://github.com/yuliskov/LeanKeyboard , пакет `org.liskovsoft.androidtv.rukeyboard`, SHA-256 сертификата автора `955ef7b51f8fb9e4036678471a9edea0bbb3bb9b02753f796d9d6bf19dc2002d`
- Gboard для Android TV — только Google Play; ЧистыйТВ ставит файл, который человек скачал сам с
  https://www.apkmirror.com/apk/google-inc/gboard-the-google-keyboard-android-tv/ , и проверяет пакет
  `com.google.android.inputmethod.latin` и подпись Google (SHA-256 `1975b2f1…fa00`, сверено с Gboard и GmsCore из образа Android TV 9)
- Шрифт приложения Golos Text (OFL) — https://github.com/googlefonts/golos-text , [лицензия](../data/licenses/GolosText/OFL.txt)
- Google platform-tools — https://developer.android.com/tools/releases/platform-tools
- Онлайн-кинотеатры — карточки приложений в RuStore TV и Google Play

Нашли ошибку или у вас другой телевизор? Пришлите вывод `adb shell pm list packages` и модель в issue —
так база и растёт.
