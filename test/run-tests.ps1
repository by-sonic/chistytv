# Тесты ЧистогоТВ на фейковом adb: powershell -ExecutionPolicy Bypass -File test\run-tests.ps1
$ErrorActionPreference = 'Stop'
# chistytv.ps1 пишет в UTF-8 — читаем вывод дочернего процесса в той же кодировке
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$root = Split-Path $PSScriptRoot
$script = Join-Path $root 'chistytv.ps1'
$fakeAdb = Join-Path $PSScriptRoot 'fake-adb.ps1'
$data = Join-Path $PSScriptRoot 'fixtures\packages.json'
$tmp = Join-Path ([IO.Path]::GetTempPath()) ("chistytv-test-" + [guid]::NewGuid().ToString('N').Substring(0, 8))
New-Item -ItemType Directory -Path $tmp | Out-Null
$failed = 0

function New-Tv([string[]]$Installed, [hashtable]$Extra = @{}) {
  $state = @{
    props     = @{
      'ro.product.manufacturer' = 'Xiaomi'; 'ro.product.brand' = 'Xiaomi'; 'ro.product.model' = 'MiTV-TEST'
      'ro.build.version.release' = '11'; 'ro.build.version.sdk' = '30'; 'ro.product.cpu.abi' = 'armeabi-v7a'
      'ro.product.cpu.abilist' = 'armeabi-v7a,armeabi'
    }
    installed = $Installed; disabled = @(); started = @(); dns_mode = 'opportunistic'; dns_spec = 'null'; refuse = $false; home = ''; home_works = $false; wifi_owner = ''; tv_journal = ''
  }
  foreach ($k in $Extra.Keys) { $state[$k] = $Extra[$k] }
  $path = Join-Path $tmp ("tv-" + [guid]::NewGuid().ToString('N').Substring(0, 6) + '.json')
  $state | ConvertTo-Json -Depth 5 | Set-Content $path -Encoding UTF8
  $env:FAKE_ADB_STATE = $path
  return $path
}

function State([string]$Path) { Get-Content $Path -Raw -Encoding UTF8 | ConvertFrom-Json }

function Run([string[]]$ScriptArgs, [string]$Database = $data) {
  $work = Join-Path $tmp 'work'
  $out = & powershell -NoProfile -ExecutionPolicy Bypass -File $script -AdbPath $fakeAdb -DataPath $Database -WorkDir $work -TvIp 10.0.0.5 @ScriptArgs *>&1 | Out-String
  return $out
}

function RunWithInput([string]$InputText, [string[]]$ScriptArgs) {
  $work = Join-Path $tmp 'work'
  return ($InputText | & powershell -NoProfile -ExecutionPolicy Bypass -File $script -AdbPath $fakeAdb -DataPath $data -WorkDir $work -TvIp 10.0.0.5 @ScriptArgs *>&1 | Out-String)
}

function Check([string]$Name, [bool]$Condition, [string]$Details = '') {
  if ($Condition) { Write-Host "✔ $Name" -ForegroundColor Green }
  else { Write-Host "✖ $Name $Details" -ForegroundColor Red; $script:failed++ }
}

$db = Get-Content $data -Raw -Encoding UTF8 | ConvertFrom-Json
$safe = @($db.packages | Where-Object { $_.action -eq 'disable' -and $_.platform -eq 'xiaomi' } | Select-Object -First 2 | ForEach-Object { $_.id })
$ask = @($db.packages | Where-Object { $_.action -eq 'ask' -and $_.platform -eq 'any' } | Select-Object -First 1 | ForEach-Object { $_.id })
$keep = @($db.packages | Where-Object { $_.action -eq 'keep' } | Select-Object -First 1 | ForEach-Object { $_.id })
$detect = @($db.platforms | Where-Object { $_.id -eq 'xiaomi' } | ForEach-Object { $_.detect_packages } | Select-Object -First 1)
Check 'в базе есть данные для теста' ($safe.Count -ge 1 -and $ask.Count -ge 1 -and $keep.Count -ge 1)

# 1. Чистка с -Yes отключает только рекомендованные пакеты платформы
$installed = @('com.android.settings', 'com.android.systemui') + $safe + $ask + $keep + $detect + @('com.unknown.app')
$tv = New-Tv $installed
$out = Run @('-Action', 'clean', '-Yes')
$s = State $tv
Check 'рекомендованные отключены' (@($safe | Where-Object { $s.disabled -notcontains $_ }).Count -eq 0) $out
Check 'необязательные не тронуты без вопроса' (@($ask | Where-Object { $s.disabled -contains $_ }).Count -eq 0)
Check 'подсказали про рекламные ряды штатного лаунчера' ($out -match 'рисует сам штатный лаунчер') $out
Check 'keep и неизвестные не тронуты' (($s.disabled -notcontains $keep[0]) -and ($s.disabled -notcontains 'com.unknown.app') -and ($s.disabled -notcontains 'com.android.settings'))
$log = Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'disabled-by-chistytv.txt' | Select-Object -First 1
Check 'журнал отката записан' ($log -and ((Get-Content $log.FullName) -contains $safe[0]))
Check 'бэкап сделан' ((Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'packages.txt').Count -ge 1)

Check 'журнал продублирован на телевизор' ((State $tv).tv_journal -match [regex]::Escape($safe[0]))

# 2. Откат включает всё обратно
$out = Run @('-Action', 'restore', '-Yes')
$s = State $tv
Check 'откат включил пакеты' (@($s.disabled).Count -eq 0) $out

# 2б. Откат по журналу на телевизоре: компьютер другой (или чистили с телефона), своего журнала нет
$tv = New-Tv $installed
Run @('-Action', 'clean', '-Yes') | Out-Null
Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'disabled-by-chistytv.txt' | Remove-Item -Force
$out = Run @('-Action', 'restore', '-Yes')
$s = State $tv
Check 'откат по журналу на телевизоре' (@($s.disabled).Count -eq 0) $out

# 2в. Прошивка не даёт включить пакет — он остаётся в журнале, «всё включено» не пишем
function Set-State([string]$Path, [string]$Key, $Value) {
  $s = State $Path
  $s | Add-Member -Force $Key $Value
  $s | ConvertTo-Json -Depth 5 | Set-Content $Path -Encoding UTF8
}
$tv = New-Tv $installed
Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'disabled-by-chistytv.txt' | Remove-Item -Force
Run @('-Action', 'clean', '-Yes') | Out-Null
Set-State $tv 'refuse_enable' @($safe[0])
$out = Run @('-Action', 'restore', '-Yes')
$log = Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'disabled-by-chistytv.txt' | Select-Object -First 1
Check 'невключённое осталось в журналах, без «всё включено»' (($out -match "Не включилось: $([regex]::Escape($safe[0]))") -and ($out -notmatch 'Все отключённые ЧистымТВ приложения включены') -and $log -and (@(Get-Content $log.FullName | Where-Object { $_ }) -join ',') -eq $safe[0] -and "$((State $tv).tv_journal)".Trim() -eq $safe[0]) $out
Set-State $tv 'refuse_enable' @()
$out = Run @('-Action', 'restore', '-Yes')
Check 'второй откат добил остаток' ((@((State $tv).disabled).Count -eq 0) -and ($out -match 'Все отключённые ЧистымТВ приложения включены')) $out

# 2г. Лаунчер удалён мимо ЧистогоТВ: журнала нет, а вернуть надо
Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'disabled-by-chistytv.txt' | Remove-Item -Force
$tv = New-Tv ($installed + @('com.gathin.tvhome', 'com.cvte.tv.launcher.saturn.skin')) @{ removed = @('com.cvte.tv.launcher.highend') }
Set-State $tv 'disabled' @('com.cvte.tv.launcher.saturn.skin', 'com.gathin.tvhome')
$out = Run @('-Action', 'restore', '-Yes')
$s = State $tv
Check 'удалённый и отключённый вручную лаунчер вернулся' ((@($s.installed) -contains 'com.cvte.tv.launcher.highend') -and (@($s.disabled) -join ',' -eq 'com.gathin.tvhome') -and ($out -match 'убранный не через ЧистыйТВ')) $out

# Grundig #23: «launcher» в имени есть и у вручную отключённого пакета рекламных рядов.
$adRows = 'com.mediatek.android.leanbacklauncher.partnercustomizer'
$homePkg = 'com.google.android.tvlauncher'
$cast = 'com.google.android.apps.mediashell'
$tv = New-Tv @($adRows, $homePkg, $cast) @{ disabled = @($adRows, $homePkg, $cast); tv_journal = $cast }
$releaseDb = Join-Path $root 'data\packages.json'
Run @('-Action', 'restore', '-Yes') $releaseDb | Out-Null
Check 'Grundig: вернулись главный экран и Cast из журнала, рекламные ряды остались отключены' ((@((State $tv).disabled) -join ',') -eq $adRows)
Set-State $tv 'tv_journal' $adRows
Run @('-Action', 'restore', '-Yes') $releaseDb | Out-Null
Check 'Grundig: рекламные ряды тоже возвращаются, если их отключал ЧистыйТВ' (@((State $tv).disabled).Count -eq 0)

# 2в. Мягкий способ нового главного экрана: журнала нет, а «Домой» возвращается штатному
Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'disabled-by-chistytv.txt' -ErrorAction SilentlyContinue | Remove-Item -Force
$tv = New-Tv ($installed + @('com.test.stock', 'com.gathin.tvhome')) @{
  third_party = @('com.gathin.tvhome'); home = 'com.gathin.tvhome/com.gathin.tvhome.MainActivity'
  home_apps = @('com.test.stock/.Home', 'com.gathin.tvhome/com.gathin.tvhome.MainActivity', 'com.android.tv.settings/.system.FallbackHome')
}
$out = Run @('-Action', 'restore', '-Yes')
Check 'откат без журнала вернул штатный главный экран' ((State $tv).home -eq 'com.test.stock/.Home' -and $out -match 'снова открывает штатный' -and $out -notmatch 'нет журнала') $out

# 2г. Откат с журналом, когда «Домой» и так штатный: главный экран не трогаем
$tv = New-Tv $installed @{ home_apps = @('com.test.stock/.Home') }
Run @('-Action', 'clean', '-Yes') | Out-Null
$out = Run @('-Action', 'restore', '-Yes')
Check 'откат не трогает главный экран, если он штатный' (-not (State $tv).home -and $out -notmatch 'штатный главный экран \(') $out

# 3. Прошивка, запрещающая отключение — понятное сообщение
$tv = New-Tv $installed @{ refuse = $true }
$out = Run @('-Action', 'clean', '-Yes')
Check 'запрет прошивки распознан' ($out -match 'Прошивка не даёт отключать') $out

# 3б. Защищённые пакеты Яндекс ТВ: называем по имени, без «прошивка не даёт» и без стектрейса
$tv = New-Tv $installed @{ protected = $installed }
$out = Run @('-Action', 'clean', '-Yes')
Check 'защищённые пакеты названы по имени' (($out -match 'прошивка защищает этот пакет') -and ($out -notmatch 'Прошивка не даёт отключать') -and ($out -notmatch 'at com\.android')) $out

# 3в. Homatics на Android 14: с --user 0 «This command is illegal!», без него отключается
$tv = New-Tv $installed @{ user_flag_illegal = $true }
$out = Run @('-Action', 'clean', '-Yes')
Check 'Homatics: отключено без --user 0' ((@((State $tv).disabled).Count -gt 0) -and ($out -notmatch 'Прошивка не даёт отключать')) $out

# 3г. Отчёт: пакет, отключённый ЧистымТВ, включился мимо него
Set-State $tv 'disabled' @(@((State $tv).disabled) | Select-Object -Skip 1)
$back = @((State $tv).installed | Where-Object { @((State $tv).disabled) -notcontains $_ })
$out = Run @('-Action', 'report', '-Yes')
$rep = Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'report-*.md' | Sort-Object LastWriteTime | Select-Object -Last 1
$text = if ($rep) { [IO.File]::ReadAllText($rep.FullName, [Text.Encoding]::UTF8) } else { '' }
Check 'отчёт: включившийся снова пакет виден' ($text -match 'Включились снова \(не через ЧистыйТВ\)') $text

# 4. Импорт подписки в Happ (приложения уже стоят, сеть не нужна)
$tv = New-Tv ($installed + @('su.happ.proxyutility', 'org.smarttube.stable'))
$out = Run @('-Action', 'youtube', '-Yes', '-Subscription', 'https://example.com/sub/abc123')
$s = State $tv
Check 'подписка отправлена через happ://add/' (@($s.started | Where-Object { $_ -match "happ://add/https://example\.com/sub/abc123" }).Count -eq 1) $out

$out = Run @('-Action', 'youtube', '-Yes', '-Subscription', 'https://example.com/sub?id=1&lang=ru')
$s = State $tv
Check 'ссылка с & в параметрах проходит' (@($s.started | Where-Object { $_ -match "-p su\.happ\.proxyutility -d 'happ://add/https://example\.com/sub\?id=1&lang=ru'" }).Count -eq 1) $out

# 5. Подозрительная «ссылка» отвергается
$out = Run @('-Action', 'youtube', '-Yes', '-Subscription', "https://x.com/'; reboot")
Check 'инъекция в ссылке отвергнута' ($out -match 'не похоже на ссылку') $out

# 6. DNS включается и выключается
$tv = New-Tv $installed
Run @('-Action', 'dns', '-Yes') | Out-Null
$s = State $tv
Check 'AdGuard DNS включён' ($s.dns_mode -eq 'hostname' -and $s.dns_spec -eq 'dns.adguard-dns.com')

# 6б. Провайдер режет DNS-over-TLS: ТВ остался бы без интернета — скрипт сам возвращает как было
$tv = New-Tv $installed @{ dot_blocked = $true }
$out = Run @('-Action', 'dns', '-Yes')
$s = State $tv
Check 'DNS откатился, если интернет пропал' ($s.dns_mode -eq 'opportunistic' -and $s.dns_spec -eq 'null') $out
Check 'объяснили причину' ($out -match 'порт 853') $out

# 6в. Android 9: имя, которое ТВ уже искал, находится из кэша и при сломанном DNS — проверка не должна обмануться
$tv = New-Tv $installed @{ dot_blocked = $true; stale_validated = $true }
$s = State $tv; $s.props.'ro.build.version.sdk' = '28'; $s | ConvertTo-Json -Depth 5 | Set-Content $tv -Encoding UTF8
$out = Run @('-Action', 'dns', '-Yes')
$s = State $tv
Check 'Android 9: кэш DNS не обманул проверку' (($s.dns_mode -eq 'opportunistic') -and (@($s.pinged | Select-Object -Skip 1) -notcontains 'connectivitycheck.gstatic.com')) $out

# 6г. Свой частный DNS: откат возвращает его, а не opportunistic
$tv = New-Tv $installed @{ dns_mode = 'hostname'; dns_spec = 'dns.google'; dot_blocked_spec = 'dns.adguard-dns.com' }
$out = Run @('-Action', 'dns', '-Yes')
$s = State $tv
Check 'откат вернул свой частный DNS' ($s.dns_mode -eq 'hostname' -and $s.dns_spec -eq 'dns.google' -and $out -match 'частный DNS dns\.google') $out

# 6д. «Выключить» тоже возвращает свой DNS, а не opportunistic
$tv = New-Tv $installed @{ dns_mode = 'hostname'; dns_spec = 'dns.google' }
Run @('-Action', 'dns', '-Yes') | Out-Null
$out = RunWithInput "y`n" @('-Action', 'dns')
$s = State $tv
Check '«Выключить» вернул свой частный DNS' ($s.dns_mode -eq 'hostname' -and $s.dns_spec -eq 'dns.google' -and -not $s.dns_before) $out

# 7. Главный экран: прошивка слушается set-home-activity
$tv = New-Tv ($installed + @('com.leanbitlab.ltvL')) @{ home_works = $true }
$out = Run @('-Action', 'launcher', '-Yes')
$s = State $tv
Check 'Android 11: встроенный APK установлен рядом с LTvLauncher и назначен главным' ($s.home -eq 'com.gathin.tvhome/com.gathin.tvhome.MainActivity' -and $out -match 'открывает CleanYourTV Launcher' -and $s.pushed_file -eq 'CleanYourTV-Launcher-3.6.apk' -and $s.installed -contains 'com.leanbitlab.ltvL') $out

# 8. Главный экран: прошивка упрямится — без согласия штатный лаунчер не трогаем
$tv = New-Tv ($installed + @('com.gathin.tvhome', 'com.test.launcher')) @{ home_works = $false }
$out = Run @('-Action', 'launcher', '-Yes')
$s = State $tv
Check 'предложен мягкий способ, штатный лаунчер цел' (($out -match 'Главный экран по умолчанию') -and (@($s.disabled).Count -eq 0)) $out

# 9. Жёсткий режим: парный пакет владеет Wi-Fi — отменяем всё, ничего не отключаем
$tv = New-Tv ($installed + @('com.gathin.tvhome', 'com.test.stock', 'com.test.wraith')) @{ wifi_owner = 'cname=com.test.wraith' }
$out = RunWithInput "n`ny`n" @('-Action', 'launcher')
$s = State $tv
Check 'Wi-Fi владелец — отмена без отключений' (($out -match 'потеряет Wi-Fi') -and (@($s.disabled).Count -eq 0)) $out

# 10. Жёсткий режим: лаунчер отключается вместе с парным пакетом
$tv = New-Tv ($installed + @('com.gathin.tvhome', 'com.test.stock', 'com.test.wraith'))
$out = RunWithInput "n`ny`n" @('-Action', 'launcher')
$s = State $tv
Check 'лаунчер и парный пакет отключены вместе' ((@($s.disabled) -contains 'com.test.stock') -and (@($s.disabled) -contains 'com.test.wraith') -and ($out -match 'Готово')) $out

# На Android 7 остаётся прежний совместимый лаунчер.
$tv = New-Tv ($installed + @('com.leanbitlab.ltvL')) @{ home_works = $true }
$s = State $tv
$s.props.'ro.build.version.sdk' = '25'
$s | ConvertTo-Json -Depth 5 | Set-Content $tv -Encoding UTF8
$out = Run @('-Action', 'launcher', '-Yes')
Check 'Android 7: сохранён LTvLauncher, встроенный APK не отправлялся' ((State $tv).home -eq 'com.leanbitlab.ltvL/com.leanbitlab.ltvL.MainActivity' -and -not (State $tv).pushed_file -and $out -match 'открывает LTvLauncher') $out

$tv = New-Tv ($installed + @('com.gathin.tvhome', 'com.test.stock', 'com.test.wraith')) @{ disconnect_on = 'pm disable-user --user 0 com.test.wraith' }
$out = RunWithInput "n`ny`n" @('-Action', 'launcher')
$commands = Get-Content "$tv.log" -Raw -Encoding UTF8
Check 'разрыв ADB во время замены: остановка без второго отключения и ложного вывода о прошивке' ($out -match 'Связь с телевизором потеряна' -and $out -notmatch 'Прошивка не даёт отключать пакеты' -and $commands -notmatch 'disable-user --user 0 com.test.stock') $out

# 11. ТВ ждёт подтверждения отладки — это не ошибка, ждём и подключаемся
$tv = New-Tv $installed @{ auth_pending = $true }
$out = Run @('-Action', 'info', '-Yes')
Check 'failed to authenticate — ждём подтверждения' (($out -match 'Подключено') -and ($out -notmatch 'Не подключился')) $out

# 12. Пустое пояснение — без висящего тире
$tv = New-Tv $installed
$out = Run @('-Action', 'clean', '-Yes')
Check 'нет висящих тире' ($out -notmatch ' — ?
') $out

# 12б. Мало памяти на ТВ: чистим кэш приложений и ставим; не помогло — понятная подсказка без стектрейса
$apk = Join-Path $tmp 'test.apk'
[IO.File]::WriteAllBytes($apk, (New-Object byte[] 1MB))   # нужно около 3×1 + 50 = 53 МБ
function RunInstall { & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'run-install.ps1') -Adb $fakeAdb -Apk $apk -Label 'SmartTube' *>&1 | Out-String }

$tv = New-Tv $installed @{ free_mb = 40; cache_mb = 500; need_mb = 100; trimmed = $false }
$out = RunInstall
Check 'мало памяти заранее — кэш очищен и установлено' ((State $tv).trimmed -and $out -match 'мало памяти' -and $out -match 'SmartTube установлен') $out

$tv = New-Tv $installed @{ free_mb = 60; cache_mb = 500; need_mb = 100; trimmed = $false }
$out = RunInstall
Check 'не хватило при установке — кэш очищен, вторая попытка удалась' ((State $tv).trimmed -and $out -match 'пробую ещё раз' -and $out -match 'SmartTube установлен') $out

$tv = New-Tv $installed @{ free_mb = 40; cache_mb = 5; need_mb = 100; trimmed = $false }
$out = RunInstall
Check 'места нет совсем — подсказка, без стектрейса' (($out -match 'not enough space') -and ($out -match 'Удалите ненужные приложения') -and ($out -match 'свободно 45 МБ') -and ($out -notmatch 'ExceptionUtils') -and ($out -notmatch 'SmartTube установлен')) $out

$tv = New-Tv $installed
$out = RunInstall
Check 'обычная установка не трогает кэш' ((-not (State $tv).trimmed) -and $out -match 'SmartTube установлен' -and $out -notmatch 'Кэш') $out

# 12б2. Отчёт о телевизоре: модель и незнакомые пакеты есть, личного нет
$tv = New-Tv ($installed + @('com.cvte.unknown.service', 'com.leanbitlab.ltvL', 'com.gathin.tvhome', 'com.secret.bank')) @{
  third_party = @('com.secret.bank', 'com.leanbitlab.ltvL', 'com.gathin.tvhome')
  home_apps   = @('com.cvte.tv.launcher.highend/.Main', 'com.leanbitlab.ltvL/.MainActivity', 'com.gathin.tvhome/.MainActivity', 'com.secret.bank/.Home')
}
$s = State $tv
$s.props | Add-Member -Force 'ro.serialno' 'SERIAL-12345'
$s.props | Add-Member -Force 'ro.build.fingerprint' 'MediaTek/m7332_eu/m7332_eu:11/PPR2/builder:userdebug/dev-keys'
$s | ConvertTo-Json -Depth 5 | Set-Content $tv -Encoding UTF8
$out = Run @('-Action', 'report', '-Yes')
$rep = Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'report-*.md' | Sort-Object LastWriteTime | Select-Object -Last 1
$text = if ($rep) { [IO.File]::ReadAllText($rep.FullName, [Text.Encoding]::UTF8) } else { '' }
Check 'отчёт: модель, сборка, незнакомый пакет' (($text -match 'MiTV-TEST') -and ($text -match 'm7332_eu') -and ($text -match 'com\.cvte\.unknown\.service') -and ($text -match 'скрипт ')) $out
Check 'отчёт: без серийника и сторонних приложений' (($text -notmatch 'SERIAL-12345') -and ($text -notmatch 'com\.secret\.bank') -and ($out -notmatch 'com\.secret\.bank')) $text
Check 'отчёт: лаунчер ЧистогоТВ виден, чужой нет' ($text -match 'com\.leanbitlab\.ltvL/\.MainActivity' -and $text -match 'com\.gathin\.tvhome/\.MainActivity') $text
$main = Join-Path $root 'src\main.ps1'
$ast2 = [System.Management.Automation.Language.Parser]::ParseFile($main, [ref]$null, [ref]$null)
foreach ($n in 'Protect-ReportLine', 'Get-ReportUrl') {
  . ([scriptblock]::Create(($ast2.FindAll({ $args[0] -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $args[0].Name -eq $n }, $false) | Select-Object -First 1).Extent.Text))
}
$clean = (Protect-ReportLine 'к 192.168.1.13:5555, MAC 8c:35:92:28:64:87, https://sub.example.com/abc?t=SECRET, C:\Users\Иван Петров\work (ни на ТВ)')
Check 'отчёт: адреса, ссылки и пути убраны' (($clean -notmatch '192\.168|8c:35|SECRET|Иван|Петров') -and ($clean -match '<ip>') -and ($clean -match '<mac>') -and ($clean -match '<ссылка>') -and ($clean -match '<папка>')) $clean
Check 'отчёт: IPv6 и порт ADB убраны' ((Protect-ReportLine 'ADB [2001:db8::1234]:5555, fe80::1%wlan0, MAC 8c:35:92:28:64:87') -eq 'ADB <ip>, <ip>, MAC <mac>')
$Script:Repo = 'by-sonic/chistytv'
$long = [pscustomobject]@{
  Title = 'Отчёт: ТВ'
  Full = ('ошибка ' * 10000)
  Short = ('ошибка ' * 2000)
  Summary = @('- **Собран:** скрипт 0.2.9', ('ошибка ' * 300), "- **Последнее сообщение:** $clean")
}
$url = Get-ReportUrl $long
$body = [uri]::UnescapeDataString(($url -split '&body=', 2)[1])
Check 'отчёт: адрес не длиннее 2 КБ' ($url.Length -le 2000) $url
Check 'отчёт: краткая диагностика в адресе' ($body.Contains('скрипт 0.2.9') -and $body.Contains('Что случилось') -and $body.Contains('<ip>') -and -not $body.Contains('SECRET')) $body
Check 'отчёт: слишком длинная строка не вытесняет следующие' (-not $body.Contains('ошибка ошибка')) $body
$long.Short = 'Короткий отчёт'
Check 'отчёт: обычный короткий текст сохраняется' ((Get-ReportUrl $long).EndsWith([uri]::EscapeDataString($long.Short)))

# Проверяем запасной путь, когда прошивка не обрабатывает happ://add/.
& {
  $ast = [System.Management.Automation.Language.Parser]::ParseFile($main, [ref]$null, [ref]$null)
  $fn = $ast.Find({ $args[0] -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $args[0].Name -eq 'Send-HappSubscription' }, $false)
  . ([scriptblock]::Create($fn.Extent.Text))
  $Yes = $false
  function Sh { 'Error: unable to resolve Intent' }
  function Ok {}
  function Warn {}
  function Say {}
  function Fail {}
  function Confirm { $true }
  function Ask { $entered }
  $requests = New-Object 'System.Collections.Generic.List[object]'
  function Invoke-RestMethod([switch]$UseBasicParsing, $Method, $Uri, $ContentType, $Body) {
    $requests.Add(@{ Method = $Method; Uri = $Uri; ContentType = $ContentType; Body = $Body })
  }
  foreach ($entered in 'QWET5', 'qW-eT5', '12 345', 'wrong5', 'X12345', '12/345', '12Ж34', '1234') {
    $requests.Clear()
    $success = Send-HappSubscription 'https://example.com/s'
    $expected = switch -CaseSensitive ($entered) {
      'QWET5' { 'QWET5' }
      'qW-eT5' { 'qWeT5' }
      '12 345' { '12345' }
    }
    if ($expected) {
      $req = $requests | Select-Object -First 1
      Check "Happ Web Import: $entered" ($success -and $requests.Count -eq 1 -and $req.Method -eq 'Post' -and $req.Uri -ceq "https://check.happ.su/sendtv/$expected" -and $req.ContentType -eq 'application/json' -and ($req.Body | ConvertFrom-Json).data -ceq 'aHR0cHM6Ly9leGFtcGxlLmNvbS9z')
    } else {
      Check "Happ Web Import: неверный код $entered" ((-not $success) -and $requests.Count -eq 0)
    }
  }
}

# Комплектный APK: загрузчик без локального файла использует версию релиза и проверяет каждый файл.
& {
  $fn = $ast2.Find({ $args[0] -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $args[0].Name -eq 'Get-BundledLauncherApk' }, $false)
  . ([scriptblock]::Create($fn.Extent.Text))
  function Say {}
  function Fail {}
  $WorkDir = Join-Path $tmp 'bundled-launcher'
  $original = Join-Path $root 'data\CleanYourTV-Launcher-3.6.apk'
  $LauncherApkPath = $null
  $requests = New-Object 'System.Collections.Generic.List[string]'
  function Invoke-WebRequest([switch]$UseBasicParsing, $Uri, $OutFile) {
    $requests.Add($Uri)
    if ($deny) { throw 'offline' }
    Copy-Item -LiteralPath $original -Destination $OutFile
  }
  $deny = $false
  $file = Get-BundledLauncherApk
  Check 'веб-запуск: получен проверенный APK из тега релиза' ($requests.Count -eq 1 -and $requests[0] -eq 'https://raw.githubusercontent.com/by-sonic/chistytv/android-v1.0.10/data/CleanYourTV-Launcher-3.6.apk' -and (Test-Path $file))
  $deny = $true
  Check 'без интернета повторно используется проверенный APK' ((Get-BundledLauncherApk) -eq $file -and $requests.Count -eq 1)
  [IO.File]::WriteAllText($file, 'bad apk')
  Check 'повреждённый кэш не выдаётся при отказе сети' (-not (Get-BundledLauncherApk))
  $LauncherApkPath = $file
  Check 'подменённый локальный APK не выдаётся' (-not (Get-BundledLauncherApk))
}

# 12в. Подпись издателя: читаем сертификат из блока подписи APK
function New-SignedApk([string]$Path, [byte[]]$Cert) {
  $u32 = { param($v) [BitConverter]::GetBytes([uint32]$v) }
  $u64 = { param($v) [BitConverter]::GetBytes([uint64]$v) }
  $certs = (& $u32 $Cert.Length) + $Cert
  $signed = (& $u32 0) + (& $u32 $certs.Length) + $certs
  $signer = (& $u32 $signed.Length) + $signed
  $seq = (& $u32 $signer.Length) + $signer
  $value = (& $u32 $seq.Length) + $seq
  $pair = (& $u64 (4 + $value.Length)) + (& $u32 0x7109871a) + $value
  $size = $pair.Length + 24
  $block = (& $u64 $size) + $pair + (& $u64 $size) + [Text.Encoding]::ASCII.GetBytes('APK Sig Block 42')
  $eocd = [byte[]](0x50, 0x4b, 5, 6) + (New-Object byte[] 12) + (& $u32 $block.Length) + (New-Object byte[] 2)
  [IO.File]::WriteAllBytes($Path, [byte[]]($block + $eocd))
}
$ast = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $root 'src\main.ps1'), [ref]$null, [ref]$null)
foreach ($n in 'Get-ApkSigners', 'Get-ApkCertHashes') {
  . ([scriptblock]::Create(($ast.FindAll({ $args[0] -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $args[0].Name -eq $n }, $false) | Select-Object -First 1).Extent.Text))
}
$cert = [Text.Encoding]::ASCII.GetBytes('test certificate')
$signed = Join-Path $tmp 'signed.apk'
New-SignedApk $signed $cert
$want = ([BitConverter]::ToString([Security.Cryptography.SHA256]::Create().ComputeHash($cert)) -replace '-', '').ToLower()
Check 'сертификат читается из блока подписи' ((Get-ApkCertHashes $signed) -contains $want)
Check 'файл без подписи не проходит' (@(Get-ApkCertHashes $apk).Count -eq 0)

# 12в2. GitHub не открывается: берём APK из «Загрузок», а без него — подсказка вместо падения скрипта
. ([scriptblock]::Create(($ast.FindAll({ $args[0] -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $args[0].Name -eq 'Get-ApkFile' }, $false) | Select-Object -First 1).Extent.Text))
function Warn($t) { $Script:said += "$t`n" }
function Fail($t) { $Script:said += "$t`n" }
function Say($t, $c) { $Script:said += "$t`n" }
$WorkDir = Join-Path $tmp 'nogithub'
$realProfile = $env:USERPROFILE
$env:USERPROFILE = Join-Path $tmp 'profile'
New-Item -ItemType Directory -Force -Path (Join-Path $env:USERPROFILE 'Downloads') | Out-Null
$Script:said = ''
$got = Get-ApkFile 'ltvlauncher' { throw 'Unable to connect to the remote server' }
Check 'без GitHub и без файла — подсказка, а не исключение' (($null -eq $got) -and ($Script:said -match 'Загрузки')) $Script:said
Copy-Item $signed (Join-Path $env:USERPROFILE 'Downloads\LTvLauncher-armeabi-v7a-release.apk')
$got = Get-ApkFile 'ltvlauncher' { throw 'Unable to connect to the remote server' }
Check 'без GitHub — APK из «Загрузок» попадает в кэш' (($got -like "*apk\LTvLauncher-armeabi-v7a-release.apk") -and (Test-Path $got)) "$got"
$env:USERPROFILE = $realProfile

# 12г. База не может обойти защиту: даже с override_protect защищённый пакет не попадает в план
$src = [IO.File]::ReadAllText((Join-Path $root 'src\main.ps1'), [Text.Encoding]::UTF8)
Check 'в скрипте нет обхода защиты из базы' ($src -notmatch 'override_protect')

# 14. Клавиатура
$yandexIme = 'ru.yandex.androidkeyboard.tv/com.android.inputmethod.latin.LatinIME'
$leanKey = 'org.liskovsoft.androidtv.rukeyboard'
$gboard = 'com.google.android.inputmethod.latin'
Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'disabled-by-chistytv.txt' -ErrorAction SilentlyContinue | Remove-Item -Force
$noGboard = Join-Path $tmp 'no-gboard.apk'   # -GboardApk на несуществующий файл: не берём Gboard из настоящих «Загрузок»
$tv = New-Tv ($installed + @('ru.yandex.androidkeyboard.tv', $leanKey))
$out = Run @('-Action', 'keyboard', '-Yes', '-GboardApk', $noGboard)
Check 'клавиатура: LeanKey включён, прежняя записана на ТВ' (((State $tv).ime -like "$leanKey/*") -and (State $tv).keyboard_before -eq $yandexIme -and $out -match 'Клавиатура по умолчанию — LeanKey') $out
$out = Run @('-Action', 'restore', '-Yes')
Check 'клавиатура: откат без журнала вернул клавиатуру Яндекса' ((State $tv).ime -eq $yandexIme -and -not (State $tv).keyboard_before -and $out -notmatch 'нет журнала' -and @((State $tv).disabled) -notcontains 'ru.yandex.androidkeyboard.tv') $out

$tv = New-Tv ($installed + @('ru.yandex.androidkeyboard.tv', $gboard))
$out = Run @('-Action', 'keyboard', '-Yes')
Check 'клавиатура: встроенный Gboard включается без установки' (((State $tv).ime -like "$gboard/*") -and -not (State $tv).pushed_file) $out

$tv = New-Tv ($installed + @('ru.yandex.androidkeyboard.tv', $leanKey))
$junk = Join-Path $tmp 'gboard-junk.apk'
[IO.File]::WriteAllText($junk, 'не zip')
$out = Run @('-Action', 'keyboard', '-Yes', '-GboardApk', $junk)
Check 'клавиатура: мусор вместо Gboard не ставится, предложен LeanKey' (($out -match 'это не APK') -and -not (State $tv).pushed_file -and ((State $tv).ime -like "$leanKey/*")) $out

$tv = New-Tv ($installed + @('ru.yandex.androidkeyboard.tv', $leanKey)) @{ refuse_ime = $true }
$out = Run @('-Action', 'keyboard', '-Yes', '-GboardApk', $noGboard)
Check 'клавиатура: прошивка не даёт сменить — подсказка, откат не нужен' (($out -match 'Текущая клавиатура') -and (State $tv).ime -ne "$leanKey" -and -not ((State $tv).keyboard_before -and (State $tv).ime -and (State $tv).ime -ne (State $tv).keyboard_before)) $out

# 14б. Проверка файла Gboard: пакет, BUNDLE, подпись Google
& {
  Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
  foreach ($n in 'Get-ApkSigners', 'Get-ApkCertHashes', 'Get-ApkV1Certs', 'Test-GboardApk') {
    . ([scriptblock]::Create(($ast.FindAll({ $args[0] -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $args[0].Name -eq $n }, $false) | Select-Object -First 1).Extent.Text))
  }
  $Script:GboardPackage = 'com.google.android.inputmethod.latin'
  $Script:GoogleCerts = @('1975b2f17177bc89a5dff31f9e64a6cae281a53dc1d1d59b1d147fe1c82afa00')
  $Script:GoogleCertsSha1 = @('38918a453d07199354f8b19af05ec6562ced5788', '58e1c4133f7441ec3d2c270270a14802da47ba0e')
  function New-Zip([string]$Path, [hashtable]$Entries) {
    if (Test-Path $Path) { Remove-Item $Path -Force }
    $z = [IO.Compression.ZipFile]::Open($Path, 'Create')
    try { foreach ($k in $Entries.Keys) { $e = $z.CreateEntry($k); $s = $e.Open(); $s.Write($Entries[$k], 0, $Entries[$k].Length); $s.Dispose() } } finally { $z.Dispose() }
  }
  $fake = Join-Path $tmp 'gboard-fake.apk'
  New-Zip $fake @{ 'AndroidManifest.xml' = [Text.Encoding]::Unicode.GetBytes("`0com.google.android.inputmethod.latin`0") }
  Check 'Gboard: без подписи Google не проходит' ((Test-GboardApk $fake) -match 'не подписан Google')
  New-Zip $fake @{ 'AndroidManifest.xml' = [Text.Encoding]::Unicode.GetBytes('com.other.app') }
  Check 'Gboard: другой пакет не проходит' ((Test-GboardApk $fake) -match 'это не Gboard')
  New-Zip $fake @{ 'base.apk' = [byte[]](1, 2); 'split_config.ru.apk' = [byte[]](1, 2) }
  Check 'Gboard: сборка BUNDLE не проходит' ((Test-GboardApk $fake) -match 'BUNDLE')
  Check 'Gboard: мусор не проходит' ((Test-GboardApk $junk) -match 'это не APK')
  if ($env:CHISTYTV_IT_GBOARD) { Check 'Gboard: настоящий APK Google проходит' ($null -eq (Test-GboardApk $env:CHISTYTV_IT_GBOARD)) }
}

# 15. Проверка в декабре 2026: каждый случай сначала падал на версии 0.2.13
function Clear-Work { Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'disabled-by-chistytv.txt' -ErrorAction SilentlyContinue | Remove-Item -Force }
function Local-Journal { $f = Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'disabled-by-chistytv.txt' -ErrorAction SilentlyContinue | Select-Object -First 1; if ($f) { @(Get-Content $f.FullName -Encoding UTF8 | Where-Object { $_ }) -join ',' } else { '' } }
function Set-Sdk([string]$Path, [string]$Sdk, [string]$Android) { $s = State $Path; $s.props.'ro.build.version.sdk' = $Sdk; $s.props.'ro.build.version.release' = $Android; $s | ConvertTo-Json -Depth 5 | Set-Content $Path -Encoding UTF8 }

# 15а. #47: на ТВ стоит ru.sberdevices.tv, в базе — ru.sberdevices.TV. Это разные пакеты
$tv = New-Tv @('ru.sberdevices.starlauncher', 'ru.sberdevices.tv', 'ru.sberdevices.music')
$db0 = $data; $data = Join-Path $root 'data\packages.json'
$out = RunWithInput "1,2`n" @('-Action', 'clean')
$data = $db0
Check 'имена пакетов сравниваются с учётом регистра' ($out -notmatch 'sberdevices\.TV' -and $out -notmatch 'Unknown package' -and (@((State $tv).disabled) -join ',') -eq 'ru.sberdevices.music') $out

# 15б. Связь пропала сразу после отключения: ТВ команду выполнил, ответа нет
Clear-Work
$tv = New-Tv $installed @{ disconnect_after = "^pm disable-user --user 0 $([regex]::Escape($safe[0]))$"; comes_back = $true }
$out = Run @('-Action', 'clean', '-Yes')
Check 'обрыв посреди чистки: не «прошивка не даёт» и не «готово»' ($out -match 'связь с телевизором потеряна' -and $out -notmatch 'Прошивка не даёт' -and $out -notmatch 'Готово') $out
$out = Run @('-Action', 'restore', '-Yes')
Check 'обрыв посреди чистки: откат знает об отключённом пакете' (@((State $tv).disabled | Where-Object { $_ }).Count -eq 0) $out

# 15в. Связь пропала до отката: журнал на месте, стектрейса нет
Clear-Work
$tv = New-Tv $installed
Run @('-Action', 'clean', '-Yes') | Out-Null
$before = Local-Journal
Set-State $tv 'disconnect_after' '^pm enable '
$out = Run @('-Action', 'restore', '-Yes')
Check 'обрыв посреди отката: журнал цел' ($before -and (Local-Journal) -eq $before -and $out -match 'Связь с телевизором потеряна' -and $out -notmatch 'приложения включены') $out

# 15г. Связь пропала, когда журнал откладывался: невключённое не забыто
Clear-Work
$tv = New-Tv $installed
Run @('-Action', 'clean', '-Yes') | Out-Null
Set-State $tv 'refuse_enable' @($safe[0])
Set-State $tv 'disconnect_after' '^mv '
$out = Run @('-Action', 'restore', '-Yes')
Check 'обрыв при записи журнала: невключённое осталось в нём' ((Local-Journal) -eq $safe[0]) "$(Local-Journal) $out"

# 15д. Меню: связь пропала — предлагаем подключиться снова, а не падаем
Clear-Work
$tv = New-Tv $installed @{ disconnect_after = '^pm disable-user'; comes_back = $true }
$out = RunWithInput "1`ny`ny`n0`n" @('-Action', 'menu')
Check 'меню переживает обрыв и подключается снова' ($out -match 'Связи с телевизором нет' -and ([regex]::Matches($out, 'Подключено: ')).Count -eq 2 -and ([regex]::Matches($out, 'Что делаем')).Count -eq 2 -and $out -match 'Напоследок') $out

# 15е. «Вернуть как было» возвращает и DNS, но не трогает AdGuard, который человек настроил сам
Clear-Work
$tv = New-Tv $installed @{ dns_mode = 'hostname'; dns_spec = 'dns.google' }
Run @('-Action', 'dns', '-Yes') | Out-Null
$out = Run @('-Action', 'restore', '-Yes')
Check 'откат вернул DNS' ((State $tv).dns_spec -eq 'dns.google' -and $out -notmatch 'нет журнала') $out
$tv = New-Tv $installed @{ dns_mode = 'hostname'; dns_spec = 'dns.adguard-dns.com' }
Run @('-Action', 'restore', '-Yes') | Out-Null
Check 'откат не трогает свой AdGuard DNS' ((State $tv).dns_spec -eq 'dns.adguard-dns.com')

# 15ж. Жёсткий способ: парный пакет защищён — лаунчер без него не оставляем, журнал чист
$hard = $installed + @('com.gathin.tvhome', 'com.test.stock', 'com.test.wraith')
$tv = New-Tv $hard @{ protected = @('com.test.wraith') }
$out = RunWithInput "n`ny`n" @('-Action', 'launcher')
Check 'парный пакет не отключился — всё возвращено' (@((State $tv).disabled | Where-Object { $_ }).Count -eq 0 -and $out -match 'снова включены' -and $out -notmatch 'Готово' -and -not (Local-Journal) -and -not "$((State $tv).tv_journal)".Trim()) $out
$tv = New-Tv $hard @{ refuse_enable = @('com.test.stock'); protected = @('com.test.wraith') }
$out = RunWithInput "n`ny`n" @('-Action', 'launcher')
Check 'штатный экран не включился — говорим прямо' ($out -match 'Не подтверждено включение: com\.test\.stock' -and $out -notmatch 'снова включены') $out
Clear-Work
$tv = New-Tv $hard @{ disconnect_after = '^pm disable-user' }
$out = RunWithInput "n`ny`n" @('-Action', 'launcher')
Check 'обрыв посреди жёсткого способа: отключён только парный пакет' ((@((State $tv).disabled | Where-Object { $_ }) -join ',') -eq 'com.test.wraith') $out

# 15з. Медленный ТВ: главный экран и клавиатура появляются не сразу
$tv = New-Tv ($installed + @('com.gathin.tvhome')) @{ home_works = $true; home_slow = 1 }
$out = Run @('-Action', 'launcher', '-Yes')
Check 'медленный главный экран дождались' ($out -match 'открывает CleanYourTV Launcher') $out
$tv = New-Tv ($installed + @('ru.yandex.androidkeyboard.tv', $leanKey)) @{ ime_late = 2 }
$out = Run @('-Action', 'keyboard', '-Yes', '-GboardApk', $noGboard)
Check '#54: клавиатуру, которую система увидела не сразу, дождались' ((State $tv).ime -like "$leanKey/*") $out

# 15и. Android 6 (#57): нет ни частного DNS, ни утилиты cmd
$tv = New-Tv $installed @{ refuse = $true }; Set-Sdk $tv '23' '6.0'
$out = Run @('-Action', 'clean', '-Yes')
Check 'Android 6: вместо пункта «DNS» советуем роутер' ($out -match 'в роутере' -and $out -notmatch 'пункт меню «DNS»') $out
$tv = New-Tv ($installed + @('com.leanbitlab.ltvL')); Set-Sdk $tv '23' '6.0'
$out = Run @('-Action', 'launcher', '-Yes')
Check 'Android 6: главный экран выбирают кнопкой «Домой»' ($out -match 'Android 6\.0 не умеет' -and $out -notmatch 'запустите пункт снова') $out

# 15к. Откат не назначает главным заводское меню и не включает Mi TV+, отключённый человеком
Clear-Work
$ours = 'com.gathin.tvhome'
$tv = New-Tv @($ours, 'com.duokan.factorytest', 'com.mitv.tvhome', 'com.mitv.tvhome.mitvplus') @{
  third_party = @($ours); home = "$ours/.MainActivity"; disabled = @('com.mitv.tvhome.mitvplus')
  home_apps = @('com.duokan.factorytest/.FactoryLauncher', 'com.mitv.tvhome/.MainActivity', "$ours/.MainActivity")
}
$out = Run @('-Action', 'restore', '-Yes') $releaseDb
Check 'откат: заводское меню не стало главным экраном' ((State $tv).home -eq 'com.mitv.tvhome/.MainActivity') $out
Check 'откат: Mi TV+ остался отключён' ((@((State $tv).disabled) -join ',') -eq 'com.mitv.tvhome.mitvplus') $out

# 15л. Отчёт: приложения человека не называем, краткий отчёт несёт главный экран
Clear-Work
$tv = New-Tv ($installed + @('ru.ivi.client')) @{ third_party = @('ru.ivi.client'); tv_journal = "$($safe[0])`nru.ivi.client`n"; home_apps = @('com.test.stock/.Home') }
$out = Run @('-Action', 'report', '-Yes')
$rep = Get-ChildItem (Join-Path $tmp 'work') -Recurse -Filter 'report-*.md' | Sort-Object LastWriteTime | Select-Object -Last 1
$text = [IO.File]::ReadAllText($rep.FullName, [Text.Encoding]::UTF8)
Check 'отчёт: приложение человека не названо' ($text -notmatch 'ru\.ivi\.client' -and $text -match 'и ещё 1 из ваших приложений' -and $text -match [regex]::Escape($safe[0])) $text

# 15м. SmartTube и Happ лежат под постоянным именем: сохранённый файл не выдаём за свежий
$WorkDir = Join-Path $tmp 'fresh'
$cacheDir = Join-Path $WorkDir 'apk'
New-Item -ItemType Directory -Force -Path $cacheDir | Out-Null
$old = Join-Path $cacheDir 'smarttube-smarttube_stable.apk'
[IO.File]::WriteAllText($old, 'старая')
& {
  function Invoke-WebRequest([switch]$UseBasicParsing, $Uri, $OutFile) { if ($deny) { throw 'offline' }; [IO.File]::WriteAllText($OutFile, 'новая') }
  $src = { [pscustomobject]@{ Name = 'smarttube_stable.apk'; Url = 'https://x/y.apk'; Fresh = $true } }
  $deny = $true
  $got = Get-ApkFile 'smarttube' $src
  Check 'без сети — сохранённая сборка цела' ((Get-Content $got -Raw -Encoding UTF8).Trim() -eq 'старая')
  $deny = $false
  $got = Get-ApkFile 'smarttube' $src
  Check 'с сетью — свежая сборка вместо сохранённой' ((Get-Content $got -Raw -Encoding UTF8).Trim() -eq 'новая')
}
Check 'SmartTube и Happ помечены как обновляемые на месте' (([regex]::Matches($src, 'Fresh = \$true')).Count -eq 2)

# 15н. Подпись: сертификат издателя не там, куда смотрит Android, — не подпись
function New-SchemeApk([string]$Path, $Schemes) {
  $u32 = { param($v) [BitConverter]::GetBytes([uint32]$v) }
  $u64 = { param($v) [BitConverter]::GetBytes([uint64]$v) }
  $pairs = [byte[]]@()
  foreach ($s in $Schemes) {
    $certs = [byte[]]@(); foreach ($c in $s.Certs) { $certs += (& $u32 $c.Length) + $c }
    $signed = (& $u32 0) + (& $u32 $certs.Length) + $certs
    $signer = (& $u32 $signed.Length) + $signed
    $seq = (& $u32 $signer.Length) + $signer
    $value = (& $u32 $seq.Length) + $seq
    $pairs += (& $u64 (4 + $value.Length)) + (& $u32 $s.Id) + $value
  }
  $size = $pairs.Length + 24
  $block = (& $u64 $size) + $pairs + (& $u64 $size) + [Text.Encoding]::ASCII.GetBytes('APK Sig Block 42')
  $eocd = [byte[]](0x50, 0x4b, 5, 6) + (New-Object byte[] 12) + (& $u32 $block.Length) + (New-Object byte[] 2)
  [IO.File]::WriteAllBytes($Path, [byte[]]($block + $eocd))
}
$stranger = [Text.Encoding]::ASCII.GetBytes('stranger')
$v2 = 0x7109871a; $v3 = 4031998144
$scheme = Join-Path $tmp 'scheme.apk'
New-SchemeApk $scheme @(@{ Id = $v2; Certs = @(, $cert) }, @{ Id = $v3; Certs = @(, $cert) })
Check 'подпись: v2 и v3 издателя проходят' (@(Get-ApkCertHashes $scheme) -contains $want)
New-SchemeApk $scheme @(@{ Id = $v2; Certs = @(, $cert) }, @{ Id = $v3; Certs = @(, $stranger) })
Check 'подпись: издатель в v2 не прикрывает чужую v3' (@(Get-ApkCertHashes $scheme) -notcontains $want)
New-SchemeApk $scheme @(@{ Id = $v2; Certs = @($stranger, $cert) })
Check 'подпись: издатель вторым в списке не считается' (@(Get-ApkCertHashes $scheme) -notcontains $want)

# 13. Запуск «irm | iex»: загрузчик без BOM и только ASCII, иначе PowerShell не поймёт блок param
$launcher = [IO.File]::ReadAllBytes($script)
Check 'chistytv.ps1 без BOM' (-not ($launcher[0] -eq 0xEF -and $launcher[1] -eq 0xBB -and $launcher[2] -eq 0xBF))
Check 'chistytv.ps1 только ASCII' (@($launcher | Where-Object { $_ -gt 127 }).Count -eq 0)
$errs = $null
[void][System.Management.Automation.Language.Parser]::ParseInput([Text.Encoding]::UTF8.GetString($launcher), [ref]$null, [ref]$errs)
Check 'загрузчик разбирается как текст для iex' ($errs.Count -eq 0) ($errs | Out-String)
$errs = $null
[void][System.Management.Automation.Language.Parser]::ParseInput([IO.File]::ReadAllText((Join-Path $root 'src\main.ps1'), [Text.Encoding]::UTF8), [ref]$null, [ref]$errs)
Check 'src/main.ps1 разбирается' ($errs.Count -eq 0) ($errs | Out-String)

Remove-Item $tmp -Recurse -Force
if ($failed) { Write-Host "`nПровалено: $failed" -ForegroundColor Red; exit 1 }
Write-Host "`nВсе тесты прошли" -ForegroundColor Green
