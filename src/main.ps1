<#
  Основной код ЧистогоТВ. Запускается через chistytv.ps1 в корне: тот читает этот файл как UTF-8,
  поэтому работает и «irm | iex», и локальный запуск в Windows PowerShell 5.1.

.SYNOPSIS
  ЧистыйТВ — убирает рекламу и мусор с Android TV / Яндекс ТВ / Google TV по Wi-Fi,
  ставит YouTube без тормозов. Всё обратимо: пакеты отключаются, а не удаляются.

.EXAMPLE
  irm https://raw.githubusercontent.com/by-sonic/chistytv/main/chistytv.ps1 | iex

.EXAMPLE
  .\chistytv.ps1 -TvIp 192.168.1.50 -Action clean -Yes
#>
[CmdletBinding()]
param(
  [string]$TvIp,
  [ValidateSet('menu', 'clean', 'restore', 'youtube', 'launcher', 'keyboard', 'dns', 'info', 'report')]
  [string]$Action = 'menu',
  [string]$Subscription,
  [switch]$Yes,
  [string]$AdbPath,
  [string]$DataPath,
  [string]$WorkDir,
  [string]$LauncherApkPath,
  [string]$GboardApk
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Script:Version = '0.2.14'
$Script:Repo = 'by-sonic/chistytv'
$Script:RawBase = "https://raw.githubusercontent.com/$($Script:Repo)/main"
$Script:Vpn = @{
  Name = 'RoseVPN'
  Url  = 'https://t.me/rosevpnru_bot'
}
$Script:Author = '@sonic_h1'
if (-not $WorkDir) { $WorkDir = Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'ChistyTV' }
$Script:Serial = $null
$Script:Adb = $null
$Script:Db = $null
$Script:Info = $null
$Script:BackupDir = $null

# ─── Вывод ────────────────────────────────────────────────────────────────

function Say([string]$Text, [string]$Color = 'Gray') { Write-Host $Text -ForegroundColor $Color }
function Title([string]$Text) { Write-Host ''; Write-Host "━━ $Text" -ForegroundColor Cyan }
function Ok([string]$Text) { Write-Host "  ✔ $Text" -ForegroundColor Green }
# Что не получилось за этот запуск: попадает в отчёт
$Script:Problems = @()
function Warn([string]$Text) { $Script:Problems += $Text; Write-Host "  ! $Text" -ForegroundColor Yellow }
function Fail([string]$Text) { $Script:Problems += $Text; Write-Host "  ✖ $Text" -ForegroundColor Red }

function Ask([string]$Question, [string]$Default = '') {
  if ($Yes) { return $Default }
  $suffix = ''
  if ($Default) { $suffix = " [$Default]" }
  $answer = Read-Host "  $Question$suffix"
  if (-not $answer) { return $Default }
  return $answer.Trim()
}

function Confirm([string]$Question, [bool]$Default = $true) {
  if ($Yes) { return $Default }
  $hint = 'Д/н'
  if (-not $Default) { $hint = 'д/Н' }
  $answer = Read-Host "  $Question ($hint)"
  if (-not $answer) { return $Default }
  return $answer.Trim().ToLower() -in @('д', 'да', 'y', 'yes', 'l')
}

# ─── ADB ──────────────────────────────────────────────────────────────────

# У части провайдеров dl.google.com отдаёт на архив 404. Тогда берём закреплённую версию с запасных хостов
# и сверяем SHA-256: подменённый архив не пройдёт. Хэш — от архива, чья SHA-1 совпала с репозиторием Google.
$Script:AdbOfficial = 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip'
$Script:AdbPinned = @{
  File   = 'platform-tools_r37.0.1-win.zip'
  Sha256 = '45F4D63113E895EBDE0C90F194099A4676B6AC653BD28D54314A9E022BBC1A99'
  Hosts  = @('https://redirector.gvt1.com/edgedl/android/repository/', 'https://mirrors.cloud.tencent.com/AndroidSDK/')
}

function Save-PlatformTools([string]$Zip) {
  try {
    Invoke-WebRequest -UseBasicParsing -Uri $Script:AdbOfficial -OutFile $Zip
    return
  } catch {
    Warn "dl.google.com не отдал ADB ($("$($_.Exception.Message)".Split("`n")[0])), пробую запасные источники."
  }
  foreach ($base in $Script:AdbPinned.Hosts) {
    $url = $base + $Script:AdbPinned.File
    $hostName = ([uri]$url).Host
    try {
      Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $Zip
      if ((Get-FileHash $Zip -Algorithm SHA256).Hash -eq $Script:AdbPinned.Sha256) { Ok "ADB скачан с $hostName, контрольная сумма совпала"; return }
      Warn "$hostName`: контрольная сумма не совпала, файл отброшен."
    } catch {
      Warn "$hostName`: $("$($_.Exception.Message)".Split("`n")[0])"
    }
    Remove-Item $Zip -Force -ErrorAction SilentlyContinue
  }
  throw ("Не удалось скачать ADB. Скачайте platform-tools для Windows с developer.android.com/tools/releases/platform-tools, " +
    "распакуйте в $(Split-Path $Zip) (чтобы получилось ...\ChistyTV\platform-tools\adb.exe) и запустите ЧистыйТВ снова. " +
    'Или включите VPN на компьютере только на время скачивания, а перед подключением к ТВ выключите.')
}

function Get-AdbPath {
  if ($AdbPath) { return $AdbPath }
  $cmd = Get-Command adb -ErrorAction SilentlyContinue
  if ($cmd) { return $cmd.Source }
  $toolsDir = Join-Path $env:LOCALAPPDATA 'ChistyTV'
  $local = Join-Path $toolsDir 'platform-tools\adb.exe'
  if (Test-Path $local) { return $local }

  Say '  Скачиваю ADB (Google platform-tools, ~7 МБ)…'
  New-Item -ItemType Directory -Force -Path $toolsDir | Out-Null
  $zip = Join-Path $toolsDir 'platform-tools.zip'
  Save-PlatformTools $zip
  Expand-Archive -Path $zip -DestinationPath $toolsDir -Force
  Remove-Item $zip -Force
  if (-not (Test-Path $local)) { throw 'Не удалось распаковать ADB.' }
  Ok 'ADB готов'
  return $local
}

function Invoke-Adb {
  param([Parameter(ValueFromRemainingArguments = $true)][string[]]$AdbArgs)
  $all = @()
  if ($Script:Serial) { $all += @('-s', $Script:Serial) }
  $all += $AdbArgs
  $prev = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  try {
    # Строки stderr приходят как ErrorRecord: пустая превращается в «System.Management.Automation.RemoteException»
    $out = & $Script:Adb @all 2>&1 | ForEach-Object { if ($_ -is [System.Management.Automation.ErrorRecord]) { $_.Exception.Message } else { "$_" } }
  } finally {
    $ErrorActionPreference = $prev
  }
  return (($out | Where-Object { $_ -ne $null }) -join "`n").Trim()
}

function Sh([string]$Command) {
  $out = Invoke-Adb shell $Command
  # Ответил сам adb, а не телевизор. Проверяем у каждой команды: иначе «device offline» сходит за отказ прошивки или список пакетов
  if ($out -match '(?i)\A(?:adb(?:\.exe)?:\s*)?(?:error:\s*)?(?:device (?:offline|unauthorized|''[^'']+'' not found)|no devices/emulators found|closed)[^\n]*\z') {
    throw [IO.IOException]::new('Связь с телевизором потеряна. Проверьте, что он включён и в той же сети. Что уже отключено, вернёт пункт «Вернуть как было».')
  }
  return $out
}

# ─── Поиск и подключение ─────────────────────────────────────────────────

# Адаптеры VPN и виртуальных машин: телевизора там нет, а скан по ним только тратит время.
$Script:VirtualNic = '(?i)vpn|amnezia|wireguard|wintun|tap-|tun|openvpn|outline|hiddify|happ|v2ray|clash|hyper-v|vethernet|wsl|virtualbox|vmware|docker|zerotier|tailscale|radmin|hamachi'

function Test-VpnRoute([string]$Ip) {
  # Если Windows ведёт трафик к ТВ через VPN-адаптер, телевизор будет недоступен.
  try {
    $route = Find-NetRoute -RemoteIPAddress $Ip -ErrorAction Stop | Where-Object { $_.InterfaceAlias } | Select-Object -First 1
    if ($route -and $route.InterfaceAlias -match $Script:VirtualNic) {
      Warn "Трафик к $Ip идёт через «$($route.InterfaceAlias)» — VPN на компьютере закрывает доступ к домашней сети."
      Say '    Выключите VPN на время настройки или разрешите в нём доступ к локальной сети.' 'DarkGray'
      return $true
    }
  } catch { }
  return $false
}

function Get-LocalPrefixes {
  $prefixes = @()
  foreach ($nic in [Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces()) {
    if ($nic.OperationalStatus -ne 'Up') { continue }
    if ($nic.NetworkInterfaceType -in @('Loopback', 'Tunnel', 'Ppp')) { continue }
    if ("$($nic.Name) $($nic.Description)" -match $Script:VirtualNic) { continue }
    foreach ($addr in $nic.GetIPProperties().UnicastAddresses) {
      if ($addr.Address.AddressFamily -ne 'InterNetwork') { continue }
      $ip = $addr.Address.ToString()
      if ($ip -like '169.254.*') { continue }
      if ($ip -notmatch '^(10|172\.(1[6-9]|2\d|3[01])|192\.168)\.') { continue }
      $prefixes += ($ip -replace '\.\d+$', '')
    }
  }
  return $prefixes | Select-Object -Unique
}

function Find-Tvs {
  $found = @()
  foreach ($prefix in Get-LocalPrefixes) {
    Say "  Ищу телевизор в сети $prefix.0/24 …" 'DarkGray'
    $probes = @()
    foreach ($i in 1..254) {
      $client = New-Object Net.Sockets.TcpClient
      $probes += [pscustomobject]@{ Ip = "$prefix.$i"; Client = $client; Task = $client.ConnectAsync("$prefix.$i", 5555) }
    }
    Start-Sleep -Milliseconds 2500
    foreach ($p in $probes) {
      if ($p.Task.Status -eq 'RanToCompletion' -and $p.Client.Connected) { $found += $p.Ip }
      $p.Client.Close()
    }
  }
  return $found
}

function Connect-Tv([string]$Ip) {
  $target = $Ip
  if ($target -notmatch ':\d+$') { $target = "$target`:5555" }
  $Script:Serial = $null
  $out = Invoke-Adb connect $target
  # «failed to authenticate» — телевизор показал окно «Разрешить отладку?» и ждёт ответа.
  if ($out -notmatch 'connected to|failed to authenticate|unauthorized') {
    Fail "Не подключился к $target`: $out"
    Test-VpnRoute ($target -replace ':\d+$', '') | Out-Null
    Say '    Проверьте: ТВ включён, в той же Wi-Fi сети, в «Для разработчиков» включена отладка (USB и по сети).' 'DarkGray'
    Say '    На Android 11+ без пункта «Отладка по сети» — выберите в меню «Подключение по коду» (беспроводная отладка).' 'DarkGray'
    return $false
  }
  $Script:Serial = $target
  Say '  Если на телевизоре появилось окно «Разрешить отладку?» — отметьте «Всегда» и нажмите «ОК».' 'Yellow'
  for ($i = 0; $i -lt 60; $i++) {
    $state = Invoke-Adb get-state
    if ($state -eq 'device') { Ok "Подключено: $target"; return $true }
    Start-Sleep -Seconds 1
  }
  Fail 'Телевизор не разрешил подключение за минуту. Запустите ещё раз и подтвердите запрос на экране ТВ.'
  return $false
}

function Pair-Tv {
  Say '  На ТВ: «Для разработчиков» → «Беспроводная отладка» → «Подключить по коду».' 'Yellow'
  $pairAddr = Ask 'IP-адрес и порт из окна с кодом (например 192.168.1.50:37123)'
  $code = Ask 'Шестизначный код'
  $Script:Serial = $null
  $out = Invoke-Adb pair $pairAddr $code
  if ($out -notmatch 'Successfully paired') { Fail "Не удалось: $out"; return $false }
  Ok 'Пара создана'
  $connAddr = Ask 'Теперь IP-адрес и порт с главного экрана «Беспроводной отладки» (там другой порт)'
  return (Connect-Tv $connAddr)
}

function Select-Tv {
  if ($TvIp) { return (Connect-Tv $TvIp) }
  $tvs = @(Find-Tvs)
  if ($tvs.Count -eq 1) {
    Ok "Нашёл устройство с отладкой по сети: $($tvs[0])"
    return (Connect-Tv $tvs[0])
  }
  if ($tvs.Count -gt 1) {
    Say '  Нашёл несколько устройств:'
    for ($i = 0; $i -lt $tvs.Count; $i++) { Say "    $($i + 1). $($tvs[$i])" }
    $n = [int](Ask 'Номер телевизора' '1')
    return (Connect-Tv $tvs[$n - 1])
  }
  Warn 'Автоматически не нашёл. IP телевизора: Настройки → Сеть → ваша сеть.'
  $ip = Ask 'IP телевизора (или «код» для беспроводной отладки Android 11+)'
  if ($ip -in @('код', 'kod', 'pair')) { return (Pair-Tv) }
  return (Connect-Tv $ip)
}

# ─── Сведения о ТВ и база пакетов ────────────────────────────────────────

function Get-TvInfo {
  $p = @{}
  foreach ($key in 'ro.product.manufacturer', 'ro.product.brand', 'ro.product.model', 'ro.build.version.release',
    'ro.build.version.sdk', 'ro.product.cpu.abi', 'ro.product.cpu.abilist') {
    $p[$key] = Sh "getprop $key"
  }
  $installed = (Sh 'pm list packages') -split "`n" | ForEach-Object { $_ -replace '^package:', '' } | Where-Object { $_ } | ForEach-Object { $_.Trim() }
  $disabled = (Sh 'pm list packages -d') -split "`n" | ForEach-Object { $_ -replace '^package:', '' } | Where-Object { $_ } | ForEach-Object { $_.Trim() }
  return [pscustomobject]@{
    Manufacturer = $p['ro.product.manufacturer']
    Brand        = $p['ro.product.brand']
    Model        = $p['ro.product.model']
    Android      = $p['ro.build.version.release']
    Sdk          = [int]("0" + $p['ro.build.version.sdk'])
    Abi          = $p['ro.product.cpu.abi']
    AbiList      = $p['ro.product.cpu.abilist']
    Installed    = @($installed)
    Disabled     = @($disabled)
  }
}

function Load-Db {
  $path = $DataPath
  if (-not $path -and $PSScriptRoot) {
    $local = Join-Path $PSScriptRoot 'data\packages.json'
    if (Test-Path $local) { $path = $local }
  }
  if ($path) {
    $json = [IO.File]::ReadAllText((Resolve-Path $path), [Text.Encoding]::UTF8)
  } else {
    $json = (Invoke-WebRequest -UseBasicParsing -Uri "$($Script:RawBase)/data/packages.json").Content
    if ($json -is [byte[]]) { $json = [Text.Encoding]::UTF8.GetString($json) }
  }
  return ($json | ConvertFrom-Json)
}

function Get-Platforms {
  $hits = @()
  foreach ($pl in $Script:Db.platforms) {
    $match = $false
    foreach ($pkg in @($pl.detect_packages)) { if ($Script:Info.Installed -ccontains $pkg) { $match = $true } }
    if ($pl.detect_manufacturer -and ($Script:Info.Manufacturer -match $pl.detect_manufacturer -or $Script:Info.Brand -match $pl.detect_manufacturer)) { $match = $true }
    if ($match) { $hits += $pl }
  }
  return $hits
}

# Защита от ошибок в базе: такие пакеты не трогаем никогда.
$Script:ProtectPatterns = @(
  '^android$', '^com\.android\.systemui$', '^com\.android\.settings$', '^com\.android\.tv\.settings$',
  'packageinstaller', 'inputmethod', 'keyboard', 'leanbackime', '\.ime$', 'tvinput', 'tvcenter', 'tv\.service',
  'bluetooth', 'remote', 'factory', 'fac$', '\.hkcfac', '^com\.android\.vending$', '^com\.google\.android\.gms$',
  '^com\.google\.android\.gsf$', 'setupwraith', 'setupwizard', 'provision', 'networkstack', 'wifi', 'webview',
  '^com\.cvte\.tv\.launcher'
)

function Test-Protected([string]$Pkg) {
  foreach ($pat in $Script:ProtectPatterns) { if ($Pkg -match $pat) { return $true } }
  return $false
}

function Get-Plan {
  $platformIds = @('any') + @(Get-Platforms | ForEach-Object { $_.id })
  $plan = @()
  foreach ($e in $Script:Db.packages) {
    # Имена пакетов различают регистр: ru.sberdevices.TV и ru.sberdevices.tv — разные приложения, а -contains их путает
    if ($Script:Info.Installed -cnotcontains $e.id) { continue }
    if ($platformIds -notcontains $e.platform) { continue }
    if ($e.action -eq 'keep') { continue }
    if ($Script:Info.Disabled -ccontains $e.id) { continue }
    if (Test-Protected $e.id) { continue }
    $plan += $e
  }
  return $plan
}

# ─── Бэкап и журнал отката ───────────────────────────────────────────────

function Get-TvKey {
  $name = "$($Script:Info.Manufacturer)-$($Script:Info.Model)" -replace '[^\w\-]+', '_'
  return $name.Trim('_')
}

function New-Backup {
  $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
  $dir = Join-Path $WorkDir "$(Get-TvKey)\$stamp"
  New-Item -ItemType Directory -Force -Path $dir | Out-Null
  [IO.File]::WriteAllText((Join-Path $dir 'packages.txt'), ($Script:Info.Installed -join "`n"))
  [IO.File]::WriteAllText((Join-Path $dir 'disabled-before.txt'), ($Script:Info.Disabled -join "`n"))
  [IO.File]::WriteAllText((Join-Path $dir 'getprop.txt'), (Sh 'getprop'))
  foreach ($ns in 'global', 'secure', 'system') {
    [IO.File]::WriteAllText((Join-Path $dir "settings-$ns.txt"), (Sh "settings list $ns"))
  }
  $Script:BackupDir = $dir
  Ok "Бэкап: $dir"
}

function Get-RestoreLog { return (Join-Path $WorkDir "$(Get-TvKey)\disabled-by-chistytv.txt") }

# Журнал дублируется на сам телевизор: откатить можно и с другого компьютера, и из приложения ЧистыйТВ на телефоне.
$Script:TvJournal = '/data/local/tmp/chistytv/disabled-by-chistytv.txt'
$Script:SafePkg = '^[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+$'

function Get-LocalLog {
  $log = Get-RestoreLog
  if (-not (Test-Path $log)) { return @() }
  return @(Get-Content $log -Encoding UTF8 | ForEach-Object { "$_".Trim() } | Where-Object { $_ })
}

# Запись на компьютере делаем до команды отключения: если связь оборвётся, ТВ мог успеть её выполнить,
# и без записи «Вернуть как было» не узнает об этом пакете. Отказ прошивки — Remove-LocalLog.
function Add-LocalLog([string]$Pkg) {
  if (@(Get-LocalLog) -ccontains $Pkg) { return }
  $log = Get-RestoreLog
  New-Item -ItemType Directory -Force -Path (Split-Path $log) | Out-Null
  Add-Content -Path $log -Value $Pkg -Encoding UTF8
}

function Remove-LocalLog([string[]]$Pkgs) {
  $log = Get-RestoreLog
  if (-not (Test-Path $log)) { return }
  $left = @(Get-LocalLog | Where-Object { $Pkgs -cnotcontains $_ })
  if ($left.Count) { Set-Content -Path $log -Value $left -Encoding UTF8 } else { Remove-Item $log -Force }
}

# Отключение отменили и подтвердили, что пакеты включены: убрать их из обоих журналов
function Remove-RestoreLog([string[]]$Pkgs) {
  Remove-LocalLog $Pkgs
  $left = @((Sh "cat $($Script:TvJournal) 2>/dev/null") -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -cmatch $Script:SafePkg -and $Pkgs -cnotcontains $_ })
  $write = "rm -f $($Script:TvJournal)" + (-join @($left | ForEach-Object { "; echo $_ >> $($Script:TvJournal)" }))
  Sh $write | Out-Null
}

function Add-RestoreLog([string]$Pkg) {
  Add-LocalLog $Pkg
  if ($Pkg -cmatch $Script:SafePkg) { Sh "mkdir -p /data/local/tmp/chistytv && echo $Pkg >> $($Script:TvJournal)" | Out-Null }
}

# Штатный лаунчер, удалённый или отключённый мимо ЧистогоТВ (вручную, ассистентом): в журнале его нет.
# Отключённое прошивкой (enabled=2) не трогаем: только то, что отключил человек (enabled=3).
function Get-RemovedHome {
  # У рекламных сервисов вроде leanbacklauncher.partnercustomizer тоже бывает launcher в имени.
  # Каналы вроде Mi TV+ (com.mitv.tvhome.mitvplus) — тоже не главный экран.
  $cleanable = @($Script:Db.packages | Where-Object { $_.action -eq 'disable' -or $_.group -eq 'streaming' } | ForEach-Object { $_.id })
  $list = {
    param([string]$Command)
    @((Sh $Command) -split "`n" | ForEach-Object { ($_ -replace '^package:', '').Trim() } |
      Where-Object { $_ -cmatch $Script:SafePkg -and $_ -match 'launcher|tvhome|\.home$' -and $_ -notmatch 'updater' -and $cleanable -notcontains $_ -and $_ -ne $Script:LauncherPackage })
  }
  $now = @(& $list 'pm list packages')
  $removed = @(& $list 'pm list packages -u' | Where-Object { $now -notcontains $_ })
  $off = @(& $list 'pm list packages -d' | Where-Object { (Sh "dumpsys package $_") -match 'enabled=3' })
  return @($removed + $off)
}

function Get-RestorePackages {
  $local = @(Get-LocalLog)
  $remote = @((Sh "cat $($Script:TvJournal) 2>/dev/null") -split "`n")
  return @(($local + $remote) | ForEach-Object { "$_".Trim() } | Where-Object { $_ -cmatch $Script:SafePkg } | Select-Object -Unique)
}

function Disable-Packages($Entries) {
  $done = 0
  $protected = 0
  foreach ($e in $Entries) {
    # По одному пакету на вызов: в цепочке команд pm может молча остановиться после первой.
    Add-LocalLog $e.id
    $out = Sh "pm disable-user --user 0 $($e.id)"
    # Прошивка Homatics на Android 14 отвечает «This command is illegal!» на --user 0, а без него отключает
    if ($out -match 'command is illegal') { $out = Sh "pm disable-user $($e.id)" }
    # pm всегда что-то отвечает; пусто — связь оборвалась, пока команда шла
    if (-not $out) { throw [IO.IOException]::new("Команда отключения $($e.id) не подтверждена: связь с телевизором потеряна.") }
    if ($out -match 'disabled-user|new state: disabled') {
      Add-RestoreLog $e.id
      Ok "$($e.title) ($($e.id))"
      $done++
    } elseif ($out -match 'protected package') {
      # Производитель внёс пакет в список защищённых: shell его не отключит, остальным это не мешает
      Remove-LocalLog $e.id
      Warn "$($e.title) ($($e.id)): прошивка защищает этот пакет, отключить его нельзя."
      $protected++
    } else {
      Remove-LocalLog $e.id
      Warn "$($e.id): $(Get-ShortError $out)"
    }
  }
  $now = (Sh 'pm list packages -d') -split "`n" | ForEach-Object { ($_ -replace '^package:', '').Trim() }
  $notApplied = @($Entries | Where-Object { $now -cnotcontains $_.id })
  if ($done -eq 0 -and $Entries.Count -gt $protected) {
    # Частный DNS появился в Android 9: на старом ТВ в пункт «DNS» отправлять незачем
    if ($Script:Info.Sdk -ge 28) { Fail 'Прошивка не даёт отключать пакеты. Тогда остаётся блокировка рекламы через DNS (пункт меню «DNS»).' }
    else { Fail "Прошивка не даёт отключать пакеты. $(Get-RouterDnsHint)" }
  } elseif ($notApplied.Count) {
    Warn "Не применилось: $(($notApplied | ForEach-Object { $_.id }) -join ', ')"
  }
  return $done
}

function Get-RouterDnsHint { return 'Рекламу можно резать в роутере: пропишите там AdGuard DNS (94.140.14.14 и 94.140.15.15), и она уйдёт у всех устройств дома.' }

# ─── Действия ────────────────────────────────────────────────────────────

function Show-Info {
  Title 'Телевизор'
  Say "  $($Script:Info.Manufacturer) $($Script:Info.Model) · Android $($Script:Info.Android) (SDK $($Script:Info.Sdk)) · $($Script:Info.Abi)"
  $pls = @(Get-Platforms)
  if ($pls.Count) { Say "  Платформа: $(($pls | ForEach-Object { $_.name }) -join ', ')" }
  else { Warn 'Платформа не распознана — применю только общие правила для Android TV.' }
  Say "  Приложений: $($Script:Info.Installed.Count), уже отключено: $($Script:Info.Disabled.Count)"
}

function Format-Entry($E) {
  if ($E.note) { return "$($E.title) — $($E.note)" }
  return $E.title
}

function Invoke-Clean {
  Title 'Чистка'
  $plan = @(Get-Plan)
  if (-not $plan.Count) {
    Ok 'Известного мусора не нашёл — или он уже отключён.'
    Say '  Для своей модели можно пройтись глубже с ИИ-ассистентом: PROMPT.md в репозитории.' 'DarkGray'
    return
  }
  New-Backup
  $done = 0

  $recommended = @($plan | Where-Object { $_.action -eq 'disable' })
  $optional = @($plan | Where-Object { $_.action -eq 'ask' })

  if ($recommended.Count) {
    Say "  Реклама, слежка и фоновый мусор — отключить безопасно ($($recommended.Count)):" 'White'
    foreach ($e in $recommended) { Say "    • $(Format-Entry $e)" 'DarkGray' }
    if (Confirm 'Отключить их?') { $done += Disable-Packages $recommended }
  }

  if ($optional.Count -and -not $Yes) {
    Say ''
    Say '  Приложения, которые вы могли использовать. Введите номера тех, что НЕ нужны (через запятую), или Enter — оставить всё:' 'White'
    for ($i = 0; $i -lt $optional.Count; $i++) {
      Say ("    {0,2}. {1}" -f ($i + 1), (Format-Entry $optional[$i])) 'DarkGray'
    }
    $answer = Ask 'Номера'
    if ($answer) {
      $picked = @()
      foreach ($n in ($answer -split '[,\s]+' | Where-Object { $_ -match '^\d+$' })) {
        $idx = [int]$n - 1
        if ($idx -ge 0 -and $idx -lt $optional.Count) { $picked += $optional[$idx] }
      }
      if ($picked.Count) { $done += Disable-Packages $picked }
    }
  }
  Say ''
  if ($done) {
    Ok 'Готово. Перезагрузите телевизор и проверьте, что всё нужное работает.'
    Say '  Что-то сломалось — запустите ЧистыйТВ ещё раз и выберите «Вернуть как было».' 'DarkGray'
  } else { Say '  Ничего не отключено.' 'White' }
  Show-HomeHint
}

# Чистка убирает рекламные сервисы и слежку, но ряды «рекомендаций» на главном экране рисует сам штатный
# лаунчер. Его не отключаем — иначе ТВ останется без главного экрана. Без этой подсказки кажется, что ничего не произошло.
function Show-HomeHint {
  if ($Script:Info.Installed -contains $Script:LauncherPackage -or $Script:Info.Installed -contains $Script:LegacyLauncherPackage) { return }
  Say ''
  Say '  Ряды с рекламой на главном экране рисует сам штатный лаунчер — чистка его не трогает, иначе ТВ' 'Yellow'
  Say '  останется без главного экрана. Чтобы убрать и их, выберите «Новый главный экран без рекламных рядов».' 'Yellow'
}

$Script:HomeArgs = '--brief -a android.intent.action.MAIN -c android.intent.category.HOME'

function Get-HomeComponents([string]$Command) {
  return @((Sh $Command) -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^[\w.]+/[\w.$]+$' })
}

# «Домой» открывает лаунчер, который поставил ЧистыйТВ (set-home-activity из «Нового главного экрана»)
function Test-OurHome {
  $current = @(Get-HomeComponents "cmd package resolve-activity $($Script:HomeArgs)") | Select-Object -Last 1
  if (-not $current) { return $false }
  return (@($Script:LauncherPackage, $Script:LegacyLauncherPackage) -contains ($current -split '/')[0])
}

# Вернуть «Домой» штатному главному экрану. Наш лаунчер не удаляем: его можно открыть из приложений.
# $null — менять было нечего, $true — вернули, $false — не получилось.
function Restore-StockHome {
  if (-not (Test-OurHome)) { return $null }
  $hint = 'Вручную: на ТВ Настройки → Приложения → «Главный экран» (или LTvLauncher) → «Удалить». После этого «Домой» снова откроет штатный экран.'
  $ours = @($Script:LauncherPackage, $Script:LegacyLauncherPackage)
  $system = @((Sh 'pm list packages -s') -split "`n" | ForEach-Object { ($_ -replace '^package:', '').Trim() })
  $off = @((Sh 'pm list packages -d') -split "`n" | ForEach-Object { ($_ -replace '^package:', '').Trim() })
  $candidates = @(Get-HomeComponents "cmd package query-activities $($Script:HomeArgs)" | Select-Object -Unique | Where-Object {
      $p = ($_ -split '/')[0]
      # Заглушка, заводское меню и мастер настройки тоже отвечают на «Домой», но главным экраном быть не должны
      $system -ccontains $p -and $off -cnotcontains $p -and $ours -notcontains $p -and $_ -notmatch 'FallbackHome|factory|setupwizard|setupwraith|provision'
    })
  $known = @($Script:Db.packages | Where-Object { $_.launcher } | ForEach-Object { $_.id })
  $stock = $candidates | Where-Object { $known -contains ($_ -split '/')[0] } | Select-Object -First 1
  if (-not $stock) { $stock = $candidates | Select-Object -First 1 }
  if (-not $stock) {
    Warn 'Не нашёл штатный главный экран: «Домой» пока открывает лаунчер ЧистогоТВ.'
    Say "  $hint" 'White'
    return $false
  }
  $out = Sh "cmd package set-home-activity $stock"
  if (Test-OurHome) {
    Warn "Не удалось вернуть штатный главный экран: $(Get-ShortError $out)"
    Say "  $hint" 'White'
    return $false
  }
  Ok "Кнопка «Домой» снова открывает штатный главный экран ($(($stock -split '/')[0]))."
  return $true
}

function Invoke-Restore {
  Title 'Вернуть как было'
  $log = Get-RestoreLog
  $recorded = @(Get-RestorePackages)
  $stockHome = @(Get-RemovedHome | Where-Object { $recorded -cnotcontains $_ })
  if ($stockHome.Count) { Say "  Нашёл штатный главный экран, убранный не через ЧистыйТВ: $($stockHome -join ', ')" 'White' }
  $pkgs = @($recorded + $stockHome | Select-Object -Unique)
  if (-not $pkgs.Count) {
    # Мягкий способ «Нового главного экрана» и смена клавиатуры ничего не отключают и в журнал не попадают
    $homeBack = Restore-StockHome
    $keyboardBack = Restore-Keyboard
    $dnsBack = Restore-Dns
    if ($null -eq $homeBack -and $null -eq $keyboardBack -and $null -eq $dnsBack) { Warn "Для этого телевизора нет журнала ЧистогоТВ — ни здесь ($log), ни на самом ТВ." }
    return
  }
  $present = @((Sh 'pm list packages') -split "`n" | ForEach-Object { ($_ -replace '^package:', '').Trim() })
  $answers = [ordered]@{}
  foreach ($pkg in $pkgs) {
    # Удалённому для пользователя pm enable отвечает «enabled», а на ТВ он так и не появляется: сначала вернуть
    $out = ''
    if ($present -cnotcontains $pkg) { $out = Sh "cmd package install-existing $pkg" }
    $answers[$pkg] = "$out`n$(Sh "pm enable $pkg")"
  }
  # Ответ pm — не доказательство: смотрим, что на самом деле стало на телевизоре
  $installed = @((Sh 'pm list packages') -split "`n" | ForEach-Object { ($_ -replace '^package:', '').Trim() })
  $disabled = @((Sh 'pm list packages -d') -split "`n" | ForEach-Object { ($_ -replace '^package:', '').Trim() })
  $bad = @()
  foreach ($pkg in $answers.Keys) {
    $out = $answers[$pkg]
    if ($installed -ccontains $pkg -and $disabled -cnotcontains $pkg) { Ok $pkg }
    elseif ($installed -cnotcontains $pkg -and $out -match "Unknown package|doesn't exist|does not exist|not installed") {
      # Обновление прошивки убрало пакет совсем — включать нечего
      Say "  $pkg`: такого приложения на телевизоре больше нет" 'DarkGray'
    } else { Warn "$pkg`: $(Get-ShortError $out)"; $bad += $pkg }
  }
  # Журнал откладываем в сторону, а то, что не включилось, остаётся в новом журнале — чтобы повторить
  $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
  if (Test-Path $log) { Move-Item $log "$log.restored-$stamp" -Force }
  # Сначала запись на компьютере, на ТВ — одной командой: обрыв связи не должен стереть невключённое
  foreach ($pkg in $bad) { Add-LocalLog $pkg }
  $keep = -join @($bad | Where-Object { $_ -cmatch $Script:SafePkg } | ForEach-Object { "; echo $_ >> $($Script:TvJournal)" })
  Sh "mv $($Script:TvJournal) $($Script:TvJournal).restored-$stamp 2>/dev/null$keep" | Out-Null
  if ($bad.Count) {
    Warn "Не включилось: $($bad -join ', '). Они остались в журнале — перезагрузите телевизор и запустите «Вернуть как было» ещё раз."
  } else {
    Ok 'Все отключённые ЧистымТВ приложения включены. Перезагрузите телевизор.'
  }
  # Штатный лаунчер уже включён выше — теперь можно отдать ему кнопку «Домой»
  Restore-StockHome | Out-Null
  Restore-Keyboard | Out-Null
  Restore-Dns | Out-Null
}

function Get-GitHubAsset([string]$Repo, [string[]]$Patterns) {
  $rel = Invoke-RestMethod -UseBasicParsing -Uri "https://api.github.com/repos/$Repo/releases/latest" -Headers @{ 'User-Agent' = 'chistytv' }
  foreach ($pat in $Patterns) {
    $asset = $rel.assets | Where-Object { $_.name -match $pat } | Select-Object -First 1
    if ($asset) { return [pscustomobject]@{ Name = $asset.name; Url = $asset.browser_download_url; Version = $rel.tag_name } }
  }
  throw "В последнем релизе $Repo нет подходящего файла."
}

# SHA-256 сертификатов издателей. Подпись самого APK проверяет Android при установке: подделка с чужим
# сертификатом не пройдёт здесь, а с подставленным нашим — на телевизоре. Android смотрит только самую новую
# схему, какую понимает (v3.1, v3, v2, иначе v1), и только первый сертификат подписавшего, поэтому нужный должен
# стоять первым в каждой схеме из файла: иначе открытый сертификат издателя можно вписать туда, куда Android не посмотрит.
$Script:ApkPins = @{
  smarttube   = '109735aa24fe85e2e1623ebb3b1ecc4bf4263f4c6374e4411d646bfa2eda482a'
  happ        = '397e98abed03c5f263ffaf4e8a1043b2a59f538b99e75cf152fa05a7e8007d8d'
  ltvlauncher = 'df819e5940a514f3d2d5d19d852c18e4cbe2d1d636cb92011b8c101dac72aa9a'
  leankey     = '955ef7b51f8fb9e4036678471a9edea0bbb3bb9b02753f796d9d6bf19dc2002d'
}

# Кем APK подписан по всем схемам сразу; не разобрали или схемы расходятся — пусто
function Get-ApkCertHashes([string]$File) {
  $signers = @(Get-ApkSigners $File)
  $schemes = @($signers | ForEach-Object { $_.Scheme } | Select-Object -Unique)
  return @($signers | ForEach-Object { $_.Sha256 } | Select-Object -Unique | Where-Object {
      $hash = $_
      @($signers | Where-Object { $_.Sha256 -eq $hash } | ForEach-Object { $_.Scheme } | Select-Object -Unique).Count -eq $schemes.Count
    })
}

# Подписавшие из блока подписи APK (схемы v2, v3 и v3.1): схема и хэши первого сертификата
function Get-ApkSigners([string]$File) {
  $signers = @()
  try {
    $b = [IO.File]::ReadAllBytes($File)
    $eocd = -1
    for ($i = $b.Length - 22; $i -ge [Math]::Max(0, $b.Length - 65557); $i--) {
      if ([BitConverter]::ToUInt32($b, $i) -eq 0x06054b50) { $eocd = $i; break }
    }
    if ($eocd -lt 0) { return @() }
    $cd = [long][BitConverter]::ToUInt32($b, $eocd + 16)
    if ([Text.Encoding]::ASCII.GetString($b, $cd - 16, 16) -ne 'APK Sig Block 42') { return @() }
    $size = [long][BitConverter]::ToUInt64($b, $cd - 24)
    $pos = $cd - $size - 8 + 8
    $sha256 = [Security.Cryptography.SHA256]::Create()
    $sha1 = [Security.Cryptography.SHA1]::Create()
    while ($pos -lt $cd - 24) {
      $len = [long][BitConverter]::ToUInt64($b, $pos)
      $id = [BitConverter]::ToUInt32($b, $pos + 8)
      if ($id -in @([uint32]0x7109871a, [uint32]4031998144, [uint32]0x1b93ad61)) {
        $v = $pos + 12
        $seqEnd = $v + 4 + [long][BitConverter]::ToUInt32($b, $v)
        $s = $v + 4
        while ($s -lt $seqEnd) {
          $signer = [long][BitConverter]::ToUInt32($b, $s)
          $sd = $s + 8
          $c = $sd + 4 + [long][BitConverter]::ToUInt32($b, $sd)
          $ce = $c + 4
          $certsEnd = $ce + [long][BitConverter]::ToUInt32($b, $c)
          if ($ce -lt $certsEnd) {
            $n = [int][BitConverter]::ToUInt32($b, $ce)
            $signers += [pscustomobject]@{
              Scheme = $id
              Sha256 = ([BitConverter]::ToString($sha256.ComputeHash($b, $ce + 4, $n)) -replace '-', '').ToLower()
              Sha1   = ([BitConverter]::ToString($sha1.ComputeHash($b, $ce + 4, $n)) -replace '-', '').ToLower()
            }
          }
          $s += 4 + $signer
        }
      }
      $pos += 8 + $len
    }
  } catch { return @() }
  return $signers
}

# Подпись проверяем у любого файла, скачанного и сохранённого: перед установкой, каждый раз
function Get-Apk([string]$Key, [scriptblock]$Resolve) {
  $file = Get-ApkFile $Key $Resolve
  if (-not $file) { return $null }
  $pin = $Script:ApkPins[$Key]
  if ($pin -and (Get-ApkCertHashes $file) -notcontains $pin) {
    Remove-Item $file -Force
    Fail "$(Split-Path $file -Leaf): подпись не совпадает с подписью издателя. Файл удалён и не установлен. Если издатель сменил ключ, обновите ЧистыйТВ."
    return $null
  }
  return $file
}

function Get-ApkFile([string]$Key, [scriptblock]$Resolve) {
  $cache = Join-Path $WorkDir 'apk'
  New-Item -ItemType Directory -Force -Path $cache | Out-Null
  $cached = Get-ChildItem $cache -Filter "$Key*.apk" -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1
  try {
    $src = & $Resolve
    $file = Join-Path $cache "$Key-$($src.Name -replace '[^\w\.\-]', '_')"
    if (-not $file.EndsWith('.apk')) { $file += '.apk' }
    # Fresh — имя файла не меняется от версии к версии (тег latest): сохранённый может быть давно устаревшим
    if ($src.Fresh -or -not (Test-Path $file)) {
      Say "  Скачиваю $($src.Name)…" 'DarkGray'
      $part = "$file.part"
      try { Invoke-WebRequest -UseBasicParsing -Uri $src.Url -OutFile $part; Move-Item -LiteralPath $part -Destination $file -Force }
      catch { Remove-Item $part -Force -ErrorAction SilentlyContinue; throw }
    }
    return $file
  } catch {
    if ($cached) { Warn "Нет связи с GitHub, беру сохранённый $($cached.Name)"; return $cached.FullName }
    # GitHub у части провайдеров не открывается: файл, скачанный вручную, берём из «Загрузок».
    # Источник не важен — подпись издателя Get-Apk сверяет сама.
    $downloads = Join-Path $env:USERPROFILE 'Downloads'
    $manual = Get-ChildItem $downloads -Filter "$Key*.apk" -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($manual) {
      Warn "Нет связи с GitHub, беру $($manual.Name) из «Загрузок»"
      Copy-Item $manual.FullName $cache -Force
      return (Join-Path $cache $manual.Name)
    }
    Fail "Не удалось скачать с GitHub: $($_.Exception.Message)"
    Say "  Скачайте APK любым способом (через VPN или мобильный интернет) и положите в «Загрузки» или в $cache," 'White'
    Say "  имя файла должно начинаться с «$Key». Подпись издателя проверю сам. Потом запустите пункт снова." 'DarkGray'
    return $null
  }
}

function Get-FreeMb {
  # Свободно во внутренней памяти (/data). stat -f есть в toybox с Android 6; нет ответа — $null
  $out = Sh "stat -f -c '%a %S' /data"
  if ($out -match '^(\d+) (\d+)$') { return [long]([double]$Matches[1] * [double]$Matches[2] / 1MB) }
  return $null
}

function Clear-TvCache {
  # pm trim-caches: система освобождает место за счёт кэша приложений. Данные и настройки не трогаются.
  $before = Get-FreeMb
  Sh 'pm trim-caches 999G' | Out-Null
  $after = Get-FreeMb
  if ($null -ne $before -and $null -ne $after) { Say "    Кэш приложений очищен: свободно $after МБ (было $before МБ)." 'DarkGray' }
}

function Get-ShortError([string]$Out) {
  # При исключении pm печатает весь стектрейс — оставляем суть: «Failure [...]» или текст исключения
  if ($Out -match 'Failure \[[^\]]+\]') { return $Matches[0] }
  $lines = @($Out -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -and $_ -notmatch '^(at |\.\.\. \d+ more|Caused by)' })
  $reason = $lines | ForEach-Object { if ($_ -match 'Exception: (?!.*Exception: )(.+)$') { $Matches[1] } } | Select-Object -First 1
  $text = if ($reason) { "$reason" } else { "$($lines | Select-Object -First 1)" }
  if ($text.Length -gt 300) { $text = $text.Substring(0, 300) + '…' }
  return $text
}

function Send-Apk([string]$File, [string]$Remote) {
  $push = Invoke-Adb push $File $Remote
  if ($push -notmatch 'pushed|file pushed|bytes in') { Sh "rm -f $Remote" | Out-Null; return "push: $push" }
  $out = Sh "pm install -r $Remote"
  Sh "rm -f $Remote" | Out-Null
  return $out
}

function Install-Apk([string]$File, [string]$Label) {
  if (-not $File) { return $false }
  # push + pm install: на Android 14 «adb install» может зависнуть, ожидая подтверждения на экране.
  $remote = '/data/local/tmp/chistytv.apk'
  $noSpace = 'INSUFFICIENT_STORAGE|not enough space|No space left'
  # Место с запасом: APK лежит во временной папке, при установке копируется и распаковывается
  $needMb = [long][math]::Ceiling((Get-Item $File).Length * 3 / 1MB) + 50
  $trimmed = $false
  $free = Get-FreeMb
  if ($null -ne $free -and $free -lt $needMb) {
    Warn "На телевизоре мало памяти: свободно $free МБ, для $Label нужно около $needMb МБ. Очищаю кэш приложений…"
    Clear-TvCache
    $trimmed = $true
  }
  $out = Send-Apk $File $remote
  if ($out -match $noSpace -and -not $trimmed) {
    Warn 'На телевизоре не хватило памяти — очищаю кэш приложений и пробую ещё раз…'
    Clear-TvCache
    $out = Send-Apk $File $remote
  }
  if ($out -match 'Success') { Ok "$Label установлен"; return $true }
  if ($out -like 'push: *') { Fail "Не удалось передать $Label`: $(Get-ShortError $out.Substring(6))" }
  else { Fail "$Label не установился: $(Get-ShortError $out)" }
  if ($out -match $noSpace) {
    $free = Get-FreeMb
    $now = if ($null -ne $free) { "свободно $free МБ, " } else { '' }
    Say "    Во внутренней памяти телевизора не хватает места даже после очистки кэша ($($now)нужно около $needMb МБ)." 'DarkGray'
    Say '    Удалите ненужные приложения: Настройки → Приложения (обычно больше всего весят игры и онлайн-кинотеатры), и запустите пункт снова.' 'DarkGray'
  }
  if ($out -match 'VERIFICATION_FAILURE') { Say '    Прошивка запрещает установку сторонних приложений по ADB.' 'DarkGray' }
  if ($out -match 'NO_MATCHING_ABIS') { Say "    У $Label нет сборки под процессор этого телевизора ($($Script:Info.AbiList))." 'DarkGray' }
  if ($out -match 'OLDER_SDK') { Say "    Эта версия $Label не поддерживает Android $($Script:Info.Android): нужна версия постарше." 'DarkGray' }
  if ($out -match 'VERSION_DOWNGRADE') { Say "    На телевизоре уже стоит более новая версия $Label." 'DarkGray' }
  return $false
}

# Пакеты SmartTube: новые (после смены ключа в конце 2025) и старые.
$Script:SmartTubePackages = @('org.smarttube.stable', 'org.smarttube.beta', 'app.smarttube.fdroid',
  'com.teamsmart.videomanager.tv', 'com.liskovsoft.smarttubetv.beta')
$Script:HappPackage = 'su.happ.proxyutility'
$Script:LauncherPackage = 'com.gathin.tvhome'
$Script:LegacyLauncherPackage = 'com.leanbitlab.ltvL'

function Get-Abi {
  # Основная сборка SmartTube для ТВ — armeabi-v7a; arm64 берём, только если 32-битных библиотек нет.
  # На x86 «универсальные» APK не ставятся (в них нет x86-библиотек), поэтому для x86 — своя сборка.
  $list = "$($Script:Info.AbiList)"
  if ($list -match 'armeabi-v7a') { return 'armeabi-v7a' }
  if ($list -match 'arm64-v8a') { return 'arm64-v8a' }
  if ($list -match 'x86') { return 'x86' }
  return 'universal'
}

function Get-SmartTubeSource {
  # Релиз с тегом latest обновляется на месте и хранит файлы с постоянными именами.
  $abi = Get-Abi
  $name = 'smarttube_stable.apk'
  if ($abi -ne 'universal') { $name = "smarttube_stable_$abi.apk" }
  return [pscustomobject]@{ Name = $name; Url = "https://github.com/yuliskov/SmartTube/releases/download/latest/$name"; Fresh = $true }
}

function Test-SubscriptionUrl([string]$Url) {
  # Ссылка уходит в shell телевизора внутри одинарных кавычек: кавычки и пробелы недопустимы.
  return ($Url -match '^https?://[A-Za-z0-9\-\._~:/\?#\[\]@!\$\(\)\*\+,;=%&]+$')
}

function Send-HappSubscription([string]$Sub) {
  $out = Sh "am start -a android.intent.action.VIEW -p $($Script:HappPackage) -d 'happ://add/$Sub'"
  if ($out -notmatch 'Error|Exception|unable to resolve') {
    Ok 'Подписка отправлена в Happ. На телевизоре подтвердите добавление и разрешите VPN-подключение.'
    return $true
  }
  Warn "Happ не принял ссылку напрямую: $((($out -split "`n") | Where-Object { $_ -match 'Error|Exception' } | Select-Object -First 1))"
  if ($Yes) { return $false }
  Say '  Есть официальный способ Happ для ТВ: в Happ на телевизоре выберите «Web Import» — появится код из пяти латинских букв или цифр.' 'White'
  Say '  Ссылка подписки при этом пройдёт через сервер Happ (check.happ.su).' 'DarkGray'
  if (-not (Confirm 'Отправить подписку через сервер Happ?')) {
    Say '  Тогда добавьте вручную: Happ → «+» → вставьте ссылку подписки с пульта.' 'DarkGray'
    return $false
  }
  # Код часто вводят с пробелом или дефисом, как он разбит на экране
  $code = (Ask 'Код с экрана телевизора') -replace '[ -]', ''
  if ($code -cnotmatch '\A[A-Za-z0-9]{5}\z') { Fail 'Введите 5 символов (латинские буквы или цифры) с экрана «Web Import» в Happ.'; return $false }
  $body = @{ data = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($Sub)) } | ConvertTo-Json -Compress
  try {
    Invoke-RestMethod -UseBasicParsing -Method Post -Uri "https://check.happ.su/sendtv/$code" -ContentType 'application/json' -Body $body | Out-Null
    Ok 'Отправлено. Подтвердите добавление подписки в Happ на телевизоре.'
    return $true
  } catch {
    Fail "Сервер Happ не принял код: $($_.Exception.Message)"
    return $false
  }
}

function Invoke-YouTube {
  Title 'YouTube без тормозов'
  Say '  1) SmartTube — открытый клиент YouTube для ТВ: без рекламы, со SponsorBlock и 4K.' 'White'
  $installedTube = @($Script:SmartTubePackages | Where-Object { $Script:Info.Installed -contains $_ })
  if ($installedTube -contains 'org.smarttube.stable' -or $installedTube -contains 'org.smarttube.beta') {
    Ok 'SmartTube уже установлен'
  } else {
    if ($installedTube.Count) {
      Warn "Стоит старая сборка SmartTube ($($installedTube -join ', ')): после смены ключа разработчика она не обновляется. Поставлю новую рядом, старую потом можно удалить."
    }
    if (Confirm 'Установить SmartTube (с официального GitHub)?') {
      $apk = Get-Apk 'smarttube' { Get-SmartTubeSource }
      if (Install-Apk $apk 'SmartTube') {
        Say '    Реклама убирается только в SmartTube: в обычном приложении YouTube она останется. Смотрите через SmartTube.' 'DarkGray'
      }
    }
  }

  Say ''
  Say '  2) VPN на телевизор — без него YouTube в России тормозит.' 'White'
  if ($Script:Info.Installed -contains $Script:HappPackage) { Ok 'Happ уже установлен' }
  elseif (Confirm 'Установить VPN-клиент Happ (с официального GitHub)?') {
    $apk = Get-Apk 'happ' { [pscustomobject]@{ Name = 'Happ.apk'; Url = 'https://github.com/Happ-proxy/happ-android/releases/latest/download/Happ.apk'; Fresh = $true } }
    Install-Apk $apk 'Happ' | Out-Null
  }

  $sub = $Subscription
  if (-not $sub -and -not $Yes) {
    Say ''
    Say "  Ссылка подписки — из вашего VPN-бота. Нет VPN? $($Script:Vpn.Name): бесплатный пробный период → $($Script:Vpn.Url)" 'Yellow'
    $sub = Ask 'Вставьте ссылку подписки (https://…) или Enter — пропустить'
  }
  if ($sub) {
    if (-not (Test-SubscriptionUrl $sub)) { Fail 'Это не похоже на ссылку подписки.'; return }
    if (Send-HappSubscription $sub) {
      Say '  В Happ выберите сервер (лучше «Автовыбор») и включите VPN, затем откройте SmartTube.' 'DarkGray'
    }
  }
}

# Находит ли ТВ адрес по имени. Строку «PING host (ip)» ping печатает только после того, как имя нашлось,
# поэтому проверка не зависит от того, отвечает ли сервер на ping.
# ─── Клавиатура: Gboard из файла или LeanKey ─────────────────────────────

$Script:GboardPackage = 'com.google.android.inputmethod.latin'
$Script:LeanKeyPackage = 'org.liskovsoft.androidtv.rukeyboard'
$Script:GboardUrl = 'https://www.apkmirror.com/apk/google-inc/gboard-the-google-keyboard-android-tv/'
$Script:TvKeyboardBefore = '/data/local/tmp/chistytv/keyboard-before.txt'
$Script:ImeId = '^[\w.]+/[\w.$]+$'
# Ключи Google, которыми подписан Gboard: SHA-256 ключа 58:E1:C4:13… сверен с Gboard и GmsCore из образа
# Android TV, второй ключ APKMirror называет только по SHA-1. Те же значения — в android/core ApkSignature.kt.
$Script:GoogleCerts = @('1975b2f17177bc89a5dff31f9e64a6cae281a53dc1d1d59b1d147fe1c82afa00')
$Script:GoogleCertsSha1 = @('38918a453d07199354f8b19af05ec6562ced5788', '58e1c4133f7441ec3d2c270270a14802da47ba0e')
$Script:KeyboardHint = 'Вручную: на ТВ Настройки → Устройство (или «Система») → Клавиатура / «Язык и ввод» → «Текущая клавиатура»'

function Get-CurrentKeyboard { return "$(Sh 'settings get secure default_input_method')".Trim() }

function Get-Keyboards {
  return @((Sh 'ime list -a -s') -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match $Script:ImeId })
}

function Get-KeyboardBefore {
  $v = "$(Sh "cat $($Script:TvKeyboardBefore) 2>/dev/null")".Trim()
  if ($v -match $Script:ImeId) { return $v }
  return $null
}

function Get-KeyboardName([string]$Id) {
  $pkg = ($Id -split '/')[0]
  if ($pkg -eq $Script:GboardPackage) { return 'Gboard' }
  if ($pkg -eq $Script:LeanKeyPackage) { return 'LeanKey' }
  if ($pkg -eq 'ru.yandex.androidkeyboard.tv') { return 'Клавиатура Яндекса' }
  if (-not $pkg) { return '—' }
  return $pkg
}

function Switch-Keyboard([string]$Pkg, [string]$Label) {
  # О только что установленной клавиатуре система узнаёт из рассылки, на медленном ТВ — через несколько секунд
  foreach ($i in 0..5) {
    if ($i) { Start-Sleep -Seconds 2 }
    $id = Get-Keyboards | Where-Object { ($_ -split '/')[0] -eq $Pkg } | Select-Object -First 1
    if ($id) { break }
  }
  if (-not $id) { Fail "$Label установлен, но система не видит его как клавиатуру. Перезагрузите телевизор и попробуйте снова."; return $false }
  $before = Get-CurrentKeyboard
  # Запоминаем только самую первую, штатную: при переходе LeanKey → Gboard откат всё равно вернёт штатную
  if (-not (Get-KeyboardBefore) -and $before -match $Script:ImeId -and $before -ne $id) {
    Sh "mkdir -p /data/local/tmp/chistytv && echo '$before' > $($Script:TvKeyboardBefore)" | Out-Null
  }
  Sh "ime enable '$id'" | Out-Null
  $out = Sh "ime set '$id'"
  if ((Get-CurrentKeyboard) -ne $id) {
    Warn "Прошивка не дала включить $Label`: $(Get-ShortError $out)"
    Say "  $($Script:KeyboardHint) → $Label." 'White'
    return $false
  }
  Ok "Клавиатура по умолчанию — $Label. Откройте поиск на телевизоре и проверьте."
  Say '  Прежнюю клавиатуру вернёт «Вернуть как было». Сама она не удаляется и не отключается.' 'DarkGray'
  return $true
}

# Вернуть клавиатуру, которая была до ЧистогоТВ. $null — менять было нечего.
function Restore-Keyboard {
  $before = Get-KeyboardBefore
  if (-not $before) { return $null }
  if ((Get-CurrentKeyboard) -eq $before) { Sh "rm -f $($Script:TvKeyboardBefore)" | Out-Null; return $null }
  if ((Get-Keyboards) -notcontains $before) {
    Warn "Прежней клавиатуры ($before) на телевизоре больше нет — оставляю текущую."
    Sh "rm -f $($Script:TvKeyboardBefore)" | Out-Null
    return $false
  }
  Sh "ime enable '$before'" | Out-Null
  $out = Sh "ime set '$before'"
  if ((Get-CurrentKeyboard) -ne $before) {
    Warn "Не удалось вернуть прежнюю клавиатуру: $(Get-ShortError $out)"
    Say "  $($Script:KeyboardHint)." 'White'
    return $false
  }
  Sh "rm -f $($Script:TvKeyboardBefore)" | Out-Null
  Ok "Клавиатура снова прежняя ($(($before -split '/')[0]))."
  return $true
}

# Старая схема подписи v1 (файлы .RSA в META-INF): у части сборок Google нет блока v2/v3
function Get-ApkV1Certs([string]$File) {
  $certs = New-Object Collections.ArrayList
  try {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    Add-Type -AssemblyName System.Security
    $zip = [IO.Compression.ZipFile]::OpenRead($File)
    try {
      foreach ($e in @($zip.Entries | Where-Object { $_.FullName -match '^META-INF/[^/]+\.(RSA|DSA|EC)$' })) {
        $ms = New-Object IO.MemoryStream
        $s = $e.Open(); try { $s.CopyTo($ms) } finally { $s.Dispose() }
        $cms = New-Object Security.Cryptography.Pkcs.SignedCms
        $cms.Decode($ms.ToArray())
        foreach ($c in $cms.Certificates) { [void]$certs.Add($c.RawData) }
      }
    } finally { $zip.Dispose() }
  } catch { }
  return , $certs
}

# Gboard человек скачивает сам, поэтому до установки проверяем: обычный APK (не BUNDLE), пакет Gboard, подписан Google.
# $null — всё в порядке, иначе — что сказать человеку.
function Test-GboardApk([string]$File) {
  $name = Split-Path $File -Leaf
  try {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($File)
  } catch { return "$name`: это не APK. На APKMirror скачайте вариант с пометкой APK." }
  try {
    $manifest = $zip.GetEntry('AndroidManifest.xml')
    if (-not $manifest) {
      if (@($zip.Entries | Where-Object { $_.FullName -like '*.apk' }).Count) { return "$name`: это сборка из нескольких файлов (BUNDLE). На APKMirror выберите вариант с пометкой APK." }
      return "$name`: это не APK."
    }
    $ms = New-Object IO.MemoryStream
    $s = $manifest.Open(); try { $s.CopyTo($ms) } finally { $s.Dispose() }
    $bytes = $ms.ToArray()
  } finally { $zip.Dispose() }
  # Строки бинарного манифеста — в UTF-16 или UTF-8; ищем имя пакета в обеих
  $u16 = [Text.Encoding]::Unicode.GetString($bytes)
  $u8 = [Text.Encoding]::UTF8.GetString($bytes)
  if (-not $u16.Contains($Script:GboardPackage) -and -not $u8.Contains($Script:GboardPackage)) {
    return "$name`: это не Gboard. Нужен «Gboard - the Google Keyboard (Android TV)»."
  }
  $byGoogle = { $Script:GoogleCerts -contains $_.Sha256 -or $Script:GoogleCertsSha1 -contains $_.Sha1 }
  $signers = @(Get-ApkSigners $File)
  if ($signers.Count) {
    # Ключ Google должен стоять в каждой схеме: какую из них проверит телевизор, зависит от версии Android
    $google = @($signers | Group-Object Scheme | Where-Object { -not @($_.Group | Where-Object $byGoogle).Count }).Count -eq 0
  } else {
    # Схему v1 Android проверяет, только когда новых нет. Подписавший там — любой из сертификатов, поэтому нужны все
    $v1 = @(foreach ($der in (Get-ApkV1Certs $File)) {
        [pscustomobject]@{
          Sha256 = ([BitConverter]::ToString([Security.Cryptography.SHA256]::Create().ComputeHash([byte[]]$der)) -replace '-', '').ToLower()
          Sha1   = ([BitConverter]::ToString([Security.Cryptography.SHA1]::Create().ComputeHash([byte[]]$der)) -replace '-', '').ToLower()
        }
      })
    $google = $v1.Count -gt 0 -and @($v1 | Where-Object $byGoogle).Count -eq $v1.Count
  }
  if (-not $google) { return "$name`: файл не подписан Google — не ставлю. Скачайте Gboard заново с APKMirror." }
  return $null
}

# Скачанный с APKMirror Gboard: путь из -GboardApk или самый свежий подходящий файл в «Загрузках»
function Find-GboardApk {
  if ($GboardApk) { return $GboardApk }
  $downloads = Join-Path $env:USERPROFILE 'Downloads'
  $f = Get-ChildItem $downloads -Filter '*.apk' -ErrorAction SilentlyContinue | Where-Object { $_.Name -match 'gboard|inputmethod\.latin' } |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
  if ($f) { return $f.FullName }
  return $null
}

function Invoke-Keyboard {
  Title 'Клавиатура'
  Say '  Поставлю клавиатуру, в которой хорошо видно выбранную кнопку, с русской раскладкой, и сделаю её основной.' 'White'
  Say '  Штатная не удаляется и не отключается: вернуть её можно в «Вернуть как было».' 'DarkGray'
  Say "  Сейчас: $(Get-KeyboardName (Get-CurrentKeyboard))" 'DarkGray'

  # Gboard уже в прошивке (Google TV): только включаем. Поверх системного не ставим — на Android 9 неудачное
  # обновление системной клавиатуры убирает её до перезагрузки (проверено на эмуляторе Android TV 9).
  if ($Script:Info.Installed -contains $Script:GboardPackage) {
    if ((Get-CurrentKeyboard) -like "$($Script:GboardPackage)/*") {
      Ok 'Gboard уже основная клавиатура.'
      if (-not (Confirm 'Поставить вместо него LeanKey?' $false)) { return }
    } elseif (Confirm 'Gboard уже есть на телевизоре. Включить его?') { Switch-Keyboard $Script:GboardPackage 'Gboard' | Out-Null; return }
  } else {
    $file = Find-GboardApk
    if ($file -and -not (Test-Path -LiteralPath $file)) { Fail "Нет такого файла: $file" }
    elseif ($file) {
      Say "  Нашёл Gboard: $file" 'White'
      $problem = Test-GboardApk $file
      if ($problem) { Fail $problem }
      elseif (Confirm 'Файл проверен: Gboard, подписан Google. Установить и включить?') {
        if (Install-Apk $file 'Gboard') {
          $Script:Info = Get-TvInfo
          Switch-Keyboard $Script:GboardPackage 'Gboard' | Out-Null
        }
        return
      }
    } else {
      Say ''
      Say '  Gboard от Google — лучшая клавиатура для ТВ, но для телевизоров без Google её нет ни в одном магазине.' 'White'
      Say "  Откройте $($Script:GboardUrl)" 'White'
      Say "  выберите последнюю версию «Gboard (Android TV)», вариант APK (не BUNDLE) для $(Get-Abi), скачайте в «Загрузки»" 'DarkGray'
      Say '  и запустите этот пункт снова: файл найду и проверю подпись Google сам.' 'DarkGray'
    }
  }

  Say ''
  Say '  LeanKey — открытая клавиатура для ТВ от автора SmartTube. Работает без сервисов Google, ставится сразу.' 'White'
  if ($Script:Info.Installed -contains $Script:LeanKeyPackage) {
    if (Confirm 'LeanKey уже установлен. Включить его?') { Switch-Keyboard $Script:LeanKeyPackage 'LeanKey' | Out-Null }
  } elseif (Confirm 'Установить LeanKey (с официального GitHub)?') {
    $apk = Get-Apk 'leankey' { Get-GitHubAsset 'yuliskov/LeanKeyboard' @('\.apk$') }
    if (Install-Apk $apk 'LeanKey') {
      $Script:Info = Get-TvInfo
      Switch-Keyboard $Script:LeanKeyPackage 'LeanKey' | Out-Null
    }
  }
}

function Test-TvResolves([string]$Name) {
  $out = "$(Sh "ping -c 1 -W 2 $Name 2>&1")"
  return ($out -match 'PING \S+ \(\d')
}

# Есть ли у ТВ интернет сейчас — до смены DNS
function Test-TvDns { return (Test-TvResolves 'connectivitycheck.gstatic.com') }

$Script:AdGuardDns = 'dns.adguard-dns.com'
$Script:DnsHost = '^[A-Za-z0-9][A-Za-z0-9.-]*$'
$Script:DnsMode = '^(off|opportunistic|hostname|null)$'
$Script:TvDnsBefore = '/data/local/tmp/chistytv/dns-before.txt'
# Запасные имена для проверки, если sslip.io недоступен: телевизор вряд ли искал их недавно
$Script:FreshHosts = @('dns.google', 'one.one.one.one', 'dns.quad9.net', 'cloudflare-dns.com')

# Работает ли интернет с новым DNS. Имя, которое ТВ уже искал, приходит из кэша даже при сломанном DNS
# (так на Android 9), поэтому спрашиваем свежее: sslip.io отвечает адресом, зашитым в само имя, и такого
# имени в кэше нет. Android 10+ после смены DNS сам перепроверяет сеть, вместе с HTTPS, — без VALIDATED интернета нет.
function Test-NewDns([int]$Attempt) {
  $fresh = "ct$(Get-Random -Minimum 100000 -Maximum 999999).1-1-1-1.sslip.io"
  if (-not (Test-TvResolves $fresh) -and -not (Test-TvResolves $Script:FreshHosts[$Attempt % $Script:FreshHosts.Count])) { return $false }
  return ($Script:Info.Sdk -lt 29 -or (Get-NetworkValidated) -ne $false)
}

# Вердикт Android по активной сети: проверена ли она и не сломан ли частный DNS; $null — не разобрали вывод
function Get-NetworkValidated {
  $dump = "$(Sh 'dumpsys connectivity')"
  if ($dump -notmatch 'Active default network: (\d+)') { return $null }
  $id = $Matches[1]
  $line = $dump -split "`n" | Where-Object { $_.Contains("network{$id}") -and $_.Contains('Capabilities: ') } | Select-Object -First 1
  if (-not $line -or $line -notmatch 'Capabilities: (\S+)') { return $null }
  $caps = $Matches[1] -split '&'
  return ($caps -contains 'VALIDATED' -and $caps -notcontains 'PRIVATE_DNS_BROKEN')
}

function Get-DnsState { return [pscustomobject]@{ Mode = "$(Sh 'settings get global private_dns_mode')".Trim(); Spec = "$(Sh 'settings get global private_dns_specifier')".Trim() } }

function Get-DnsTitle($S) {
  if ($S.Mode -eq 'hostname') { return "частный DNS $($S.Spec)" }
  if ($S.Mode -eq 'off') { return 'частный DNS выключен' }
  return 'автоматический режим'
}

# Вернуть настройку DNS в точности: и режим, и сервер; чего не было — удалить
function Set-Dns($S) {
  if ($S.Mode -in @('off', 'opportunistic', 'hostname')) { Sh "settings put global private_dns_mode $($S.Mode)" | Out-Null }
  else { Sh 'settings delete global private_dns_mode' | Out-Null }
  if ($S.Spec -ne 'null' -and $S.Spec -match $Script:DnsHost) { Sh "settings put global private_dns_specifier $($S.Spec)" | Out-Null }
  else { Sh 'settings delete global private_dns_specifier' | Out-Null }
}

# Настройка DNS до ЧистогоТВ — на сам телевизор: «Выключить» вернёт её и отсюда, и из приложения
function Save-DnsBefore($S) {
  if ($S.Mode -notmatch $Script:DnsMode -or -not ($S.Spec -eq 'null' -or $S.Spec -match $Script:DnsHost)) { return }
  Sh "mkdir -p /data/local/tmp/chistytv && echo '$($S.Mode) $($S.Spec)' > $($Script:TvDnsBefore)" | Out-Null
}

function Get-DnsBefore {
  $parts = "$(Sh "cat $($Script:TvDnsBefore) 2>/dev/null")".Trim() -split ' '
  if ($parts.Count -ne 2 -or $parts[0] -notmatch $Script:DnsMode) { return $null }
  if ($parts[1] -ne 'null' -and $parts[1] -notmatch $Script:DnsHost) { return $null }
  return [pscustomobject]@{ Mode = $parts[0]; Spec = $parts[1] }
}

function Test-AdGuardDns($S) { return ($S.Mode -eq 'hostname' -and $S.Spec -eq $Script:AdGuardDns) }

$Script:DefaultDns = [pscustomobject]@{ Mode = 'opportunistic'; Spec = 'null' }

function Disable-AdGuardDns {
  $was = Get-DnsBefore
  if ($was -and -not (Test-AdGuardDns $was)) { Set-Dns $was; Ok "AdGuard DNS выключен, вернул как было: $(Get-DnsTitle $was)" }
  else { Set-Dns $Script:DefaultDns; Ok 'Частный DNS выключен' }
  Sh "rm -f $($Script:TvDnsBefore)" | Out-Null
}

# Откат DNS: вернуть настройку до ЧистогоТВ. $null — менять нечего, в том числе если AdGuard человек настроил сам.
function Restore-Dns {
  if (-not (Get-DnsBefore) -or -not (Test-AdGuardDns (Get-DnsState))) { return $null }
  Disable-AdGuardDns
  return (-not (Test-AdGuardDns (Get-DnsState)))
}

function Invoke-Dns {
  Title 'Блокировка рекламы через DNS'
  if ($Script:Info.Sdk -lt 28) { Warn "Нужен Android 9 и новее. $(Get-RouterDnsHint)"; return }
  $before = Get-DnsState
  if (Test-AdGuardDns $before) {
    Say "  Сейчас включён AdGuard DNS."
    if (Confirm 'Выключить?' $false) { Disable-AdGuardDns }
    return
  }
  Say '  AdGuard DNS режет рекламу и трекеры в приложениях. Рекламу внутри YouTube не убирает — для неё SmartTube.' 'DarkGray'
  if ($before.Mode -eq 'hostname') { Say "  Сейчас стоит ваш $(Get-DnsTitle $before). AdGuard заменит его, при выключении вернётся ваш." 'DarkGray' }
  if (-not (Confirm 'Включить AdGuard DNS?')) { return }
  Save-DnsBefore $before
  $online = Test-TvDns
  if (-not $online) { Warn 'У телевизора сейчас нет интернета — проверить DNS не получится.' }
  Sh "settings put global private_dns_specifier $($Script:AdGuardDns)" | Out-Null
  Sh 'settings put global private_dns_mode hostname' | Out-Null
  if (-not $online) { Ok 'Включено. Если после появления интернета ТВ напишет «нет связи» — выключите здесь же.'; return }

  # Частный DNS ходит по порту 853. Если его режет провайдер или роутер, ТВ остаётся без интернета —
  # проверяем и при неудаче сразу возвращаем как было.
  Say '  Проверяю, что интернет на ТВ работает с новым DNS…' 'DarkGray'
  foreach ($i in 0..3) {
    Start-Sleep -Seconds 2
    if (Test-NewDns $i) { Ok 'Включено, интернет работает. Отключить можно здесь же или в настройках сети ТВ.'; return }
  }

  Set-Dns $before
  Sh "rm -f $($Script:TvDnsBefore)" | Out-Null
  Warn 'С AdGuard DNS телевизор остался без интернета: провайдер или роутер не пропускают DNS-over-TLS (порт 853).'
  Ok "Вернул DNS как было ($(Get-DnsTitle $before))."
  Say '  Можно прописать AdGuard DNS в роутере (94.140.14.14 и 94.140.15.15) — тогда реклама режется у всех устройств дома.' 'DarkGray'
}

function Get-BundledLauncherApk {
  $name = 'CleanYourTV-Launcher-3.6.apk'
  $hash = '2711f35b112a9f645c97e5a857f2c5e366c775a43354f1b8667d2aa2ad186318'
  if ($LauncherApkPath -and (Test-Path -LiteralPath $LauncherApkPath -PathType Leaf)) {
    if ((Get-FileHash -LiteralPath $LauncherApkPath -Algorithm SHA256).Hash -eq $hash) { return $LauncherApkPath }
    Fail 'Контрольная сумма встроенного CleanYourTV Launcher не совпала. Скачайте ЧистыйТВ заново.'
    return $null
  }
  $cache = Join-Path $WorkDir 'apk'
  New-Item -ItemType Directory -Force -Path $cache | Out-Null
  $file = Join-Path $cache $name
  if ((Test-Path -LiteralPath $file) -and (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -eq $hash) { return $file }
  $temp = Join-Path $cache ([guid]::NewGuid().ToString() + '.tmp')
  try {
    $uri = "https://raw.githubusercontent.com/$($Script:Repo)/android-v1.0.10/data/$name"
    Say '  Скачиваю CleanYourTV Launcher из выпуска ЧистыйТВ…' 'DarkGray'
    Invoke-WebRequest -UseBasicParsing -Uri $uri -OutFile $temp
    if ((Get-FileHash -LiteralPath $temp -Algorithm SHA256).Hash -ne $hash) { throw 'Контрольная сумма APK не совпала.' }
    Move-Item -LiteralPath $temp -Destination $file -Force
    return $file
  } catch {
    Fail "Не удалось получить CleanYourTV Launcher: $($_.Exception.Message)"
    Say "  При недоступном GitHub скопируйте $name из папки data выпуска ЧистыйТВ в $cache." 'DarkGray'
    return $null
  } finally {
    if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp -Force }
  }
}

function Get-FocusedActivity {
  $out = Sh 'dumpsys activity activities'
  $line = ($out -split "`n" | Where-Object { $_ -match 'topResumedActivity|mResumedActivity|mFocusedApp' } | Select-Object -First 1)
  return "$line"
}

function Test-HomeOpens([string]$Pkg) {
  Sh 'input keyevent KEYCODE_HOME' | Out-Null
  # На медленном ТВ новый главный экран в первый раз открывается дольше трёх секунд
  foreach ($pause in 3, 2, 2) {
    Start-Sleep -Seconds $pause
    if ((Get-FocusedActivity) -match [regex]::Escape($Pkg)) { return $true }
  }
  return $false
}

function Invoke-Launcher {
  try { Set-TvLauncher }
  catch [IO.IOException] { Fail $_.Exception.Message }
}

function Set-TvLauncher {
  Title 'Новый главный экран без рекламы'
  $bundled = $Script:Info.Sdk -ge 26
  if ($bundled) {
    $package = $Script:LauncherPackage
    $name = 'CleanYourTV Launcher'
  } else {
    $package = $Script:LegacyLauncherPackage
    $name = 'LTvLauncher'
  }
  Say "  $name — главный экран без рекламных рядов и рекомендаций." 'White'
  Say '  Штатный главный экран не удаляется и не отключается, пока вы сами не попросите.' 'DarkGray'
  if ($Script:Info.Installed -notcontains $package) {
    if (-not (Confirm "Установить $name?")) { return }
    if ($bundled) { $apk = Get-BundledLauncherApk }
    else {
      $abi = Get-Abi
      $apk = Get-Apk 'ltvlauncher' { Get-GitHubAsset 'leanbitlab-org/LtvLauncher' @("$abi-release\.apk$", 'universal-release\.apk$') }
    }
    if (-not (Install-Apk $apk $name)) { return }
  }

  if ($Script:Info.Sdk -lt 24) {
    # Назначить главный экран командой можно с Android 7. Раньше система сама спрашивает по кнопке «Домой»
    Warn "Android $($Script:Info.Android) не умеет назначать главный экран по ADB: это делается на самом телевизоре."
    Say "  Нажмите «Домой» на пульте. Если ТВ спросит, чем открывать, выберите $name и «Всегда». Не спросил — прошивка закрепила свой экран, и $name открывается только из списка приложений." 'White'
    return
  }

  $component = (Sh "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME -p $package") -split "`n" |
    ForEach-Object { $_.Trim() } | Where-Object { $_.StartsWith("$package/") -and $_ -match '^[\w.]+/[\w.$]+$' } | Select-Object -Last 1
  if (-not $component) { Fail "Не нашёл экран лаунчера — откройте $name вручную один раз и запустите пункт снова."; return }
  $out = Sh "cmd package set-home-activity $component"
  if ($out -notmatch 'Success') { Warn "set-home-activity: $out" }

  if (Test-HomeOpens $package) {
    Ok "Кнопка «Домой» открывает $name."
    return
  }

  Warn 'Прошивка всё равно открывает штатный главный экран (так делает Google TV и часть Яндекс ТВ).'
  if ($bundled) { Say '  Откройте приложение «Главный экран». Удерживайте OK на плитке настроек → Настройки главного экрана → Главный экран по умолчанию. Если ТВ предлагает выбор, укажите CleanYourTV.' 'White' }
  else { Say '  Мягкий способ: на ТВ откройте Настройки → Специальные возможности → «Home Button Fix» (LTvLauncher) и включите.' 'White' }
  Say '  Затем нажмите «Домой» на пульте.' 'DarkGray'
  if ($Yes) { return }
  if (Confirm 'Проверить кнопку «Домой» ещё раз?') {
    if (Test-HomeOpens $package) { Ok "Готово: «Домой» открывает $name."; return }
  }

  $stock = @()
  foreach ($e in @($Script:Db.packages | Where-Object { $_.launcher -and $Script:Info.Installed -contains $_.id -and $Script:Info.Disabled -notcontains $_.id })) {
    $stock += $e
    # Парные пакеты: на Google TV 14 без setupwraith система уходит в цикл перезагрузок.
    foreach ($req in @($e.requires)) {
      if (-not $req) { continue }
      if ($Script:Info.Installed -contains $req -and $Script:Info.Disabled -notcontains $req) {
        $reqEntry = $Script:Db.packages | Where-Object { $_.id -eq $req } | Select-Object -First 1
        $title = $req
        if ($reqEntry) { $title = $reqEntry.title }
        $stock += [pscustomobject]@{ id = $req; title = $title }
      }
    }
  }
  if (-not $stock.Count) {
    Warn 'Проверенного способа заменить штатный лаунчер на этой прошивке нет — оставляю как есть.'
    Warn 'Не удаляйте и не отключайте его сами или через ИИ-ассистента: телевизор может перестать загружаться дальше логотипа.'
    Say "  $name установлен: его можно открывать из списка приложений." 'DarkGray'
    return
  }
  Say ''
  Say '  Жёсткий способ — отключить штатный лаунчер. Обратимо через «Вернуть как было».' 'Yellow'
  foreach ($e in $stock) { Say "    • $($e.title) ($($e.id))" 'DarkGray' }
  if (-not (Confirm 'Отключить штатный лаунчер?' $false)) { return }

  # Пакет-владелец сохранённой сети Wi-Fi при отключении удаляет её — ТВ отвалится от Wi-Fi и ADB.
  # Лаунчер и его парные пакеты отключаются только все вместе, поэтому при любой помехе отменяем всё.
  $wifiOwners = Sh "dumpsys wifi | grep -o 'cname=[^ ]*'"
  $owners = @($stock | Where-Object { $wifiOwners -match [regex]::Escape($_.id) })
  if ($owners.Count) {
    Warn "$(($owners | ForEach-Object { $_.id }) -join ', ') владеет сохранённой сетью Wi-Fi: после отключения ТВ потеряет Wi-Fi."
    Say '    Настройки → Сеть → «Забыть сеть», подключитесь к ней заново и запустите этот пункт ещё раз.' 'DarkGray'
    return
  }
  # Сначала парные пакеты, лаунчер последним: launcherx без setupwraith уводит ТВ в перезагрузку по кругу,
  # а наоборот безопасно. Если связь оборвётся посередине, телевизор останется со штатным экраном.
  $toDisable = @($stock | Where-Object { -not $_.launcher }) + @($stock | Where-Object { $_.launcher })
  Disable-Packages $toDisable | Out-Null
  $still = @(Get-StillEnabled $toDisable)
  if (-not $still.Count -and (Test-HomeOpens $package)) { Ok "Готово: «Домой» открывает $name."; return }
  Fail 'Не помогло. Возвращаю штатный лаунчер.'
  foreach ($e in $stock) { Sh "pm enable $($e.id)" | Out-Null }
  $ids = @($stock | ForEach-Object { $_.id })
  $back = @(Get-StillEnabled $stock | ForEach-Object { $_.id })
  $lost = @($ids | Where-Object { $back -cnotcontains $_ })
  if ($lost.Count) { Fail "Не подтверждено включение: $($lost -join ', '). Выберите «Вернуть как было»."; return }
  Remove-RestoreLog $ids
  Ok 'Штатные пакеты снова включены.'
}

function Get-StillEnabled($Entries) {
  $off = @((Sh 'pm list packages -d') -split "`n" | ForEach-Object { ($_ -replace '^package:', '').Trim() })
  return @($Entries | Where-Object { $off -cnotcontains $_.id })
}

# ─── Отчёт ───────────────────────────────────────────────────────────────

# В сообщениях об ошибках бывают адреса, ссылка подписки и пути: в отчёт они не идут
function Protect-ReportLine([string]$Line) {
  $t = $Line -replace 'https?://\S+', '<ссылка>'
  $t = $t -replace '(?<![\w:])[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}(?![\w:])', '<mac>'
  $ipv6 = '(?:[0-9A-Fa-f]{0,4}:){2,7}[0-9A-Fa-f:.]*(?:%[\w.-]+)?'
  $t = $t -replace ('\[{0}\](?::\d+)?|(?<![\w:]){0}(?![\w:])' -f $ipv6), '<ip>'
  $t = $t -replace '\b\d{1,3}(\.\d{1,3}){3}(:\d+)?\b', '<ip>'
  $t = $t -replace '[A-Za-z]:\\[^)\r\n]*', '<папка>'
  if ($t.Length -gt 200) { $t = $t.Substring(0, 200) + '…' }
  return $t
}

# Тот же текст, что у приложения. Только модель, сборка и системные пакеты:
# ни IP, ни MAC, ни серийного номера, ни сторонних приложений.
function Get-TvReport {
  $now = $Script:Info
  $packages = {
    param([string]$Command)
    @((Sh $Command) -split "`n" | ForEach-Object { ($_ -replace '^package:', '').Trim() } | Where-Object { $_ -and $_ -notmatch '[\s:]' })
  }
  $system = @(& $packages 'pm list packages -s')
  $third = @(& $packages 'pm list packages -3')
  # Приложения человека в отчёт не идут, даже если он отключил их через ЧистыйТВ. Свои — называем
  $own = @($Script:LauncherPackage, $Script:LegacyLauncherPackage, $Script:HappPackage, $Script:GboardPackage, $Script:LeanKeyPackage) + $Script:SmartTubePackages
  $personal = @($third | Where-Object { $own -cnotcontains $_ })
  $names = {
    param($List)
    $shown = @($List | Where-Object { $_ -and $personal -cnotcontains $_ })
    $hidden = @($List | Where-Object { $_ -and $personal -ccontains $_ }).Count
    if (-not $hidden) { if ($shown.Count) { $shown -join ', ' } else { 'ничего' } }
    elseif ($shown.Count) { "$($shown -join ', ') и ещё $hidden из ваших приложений" }
    else { "$hidden из ваших приложений" }
  }
  $known = @($Script:Db.packages | ForEach-Object { $_.id })
  $unknown = @($system | Where-Object { $known -cnotcontains $_ } | Sort-Object)
  $off = @($now.Disabled | Where-Object { $system -ccontains $_ } | Sort-Object)
  # Сторонний главный экран называем только свой: остальные — выбор человека
  $homes = {
    param([string]$Command)
    @((Sh $Command) -split "`n" | ForEach-Object { $_.Trim() } | Where-Object {
      $_ -match '^[\w.]+/[\w.$]+$' -and ($system -contains $_.Split('/')[0] -or $_.Split('/')[0] -in @($Script:LauncherPackage, $Script:LegacyLauncherPackage))
    })
  }
  $homeArgs = '--brief -a android.intent.action.MAIN -c android.intent.category.HOME'
  $current = @(& $homes "cmd package resolve-activity $homeArgs") | Select-Object -Last 1
  $candidates = @(& $homes "cmd package query-activities $homeArgs") | Select-Object -Unique
  $dnsNow = Get-DnsState
  $dns = if (Test-AdGuardDns $dnsNow) { 'AdGuard DNS' } elseif ($dnsNow.Mode -eq 'hostname') { 'свой частный DNS' } else { Get-DnsTitle $dnsNow }
  $platforms = @(Get-Platforms | ForEach-Object { $_.name })
  $tvName = @($now.Manufacturer, $now.Model | Where-Object { $_ -and $_ -ne 'unknown' })
  $journal = @(Get-RestorePackages)
  $none = { param($List) if (@($List).Count) { @($List) -join ', ' } else { 'ничего' } }
  $versionLine = "- **Собран:** скрипт $($Script:Version)"
  $androidLine = "- **Android:** $($now.Android) (SDK $($now.Sdk)), $($now.AbiList)"
  $platformLine = "- **Платформа:** $(if ($platforms.Count) { $platforms -join ', ' } else { 'не распознана' })"
  $dnsLine = "- **Частный DNS:** $dns"
  $homeLine = "- **Главный экран:** $(if ($current) { $current } else { 'не определён' })"
  $homesLine = "- **Кандидаты:** $(if (@($candidates).Count) { @($candidates) -join ', ' } else { 'нет данных' })"
  $journalLine = "- **Отключил ЧистыйТВ:** $(& $names $journal)"
  $problems = @($Script:Problems | Select-Object -Last 15 | ForEach-Object {
      $line = Protect-ReportLine $_
      foreach ($p in $personal) { $line = $line.Replace($p, '<приложение>') }
      $line
    })
  if (-not $problems.Count) { $problems = @('ошибок в этом запуске нет') }
  $head = @(
    '### Отчёт о телевизоре', ''
    $versionLine
    "- **Телевизор:** $($now.Manufacturer) / $($now.Brand) / $($now.Model), устройство $(Sh 'getprop ro.product.device')"
    $androidLine
    "- **Сборка:** $(Sh 'getprop ro.build.fingerprint')"
    "- **Чип:** $(Sh 'getprop ro.board.platform') / $(Sh 'getprop ro.hardware')"
    $platformLine
    $homeLine
    $homesLine
    "- **Приложения:** всего $($now.Installed.Count), системных $($system.Count), сторонних $($third.Count)"
    $dnsLine
    $journalLine
    "- **Отключено на ТВ:** $(& $none $off)"
  )
  # Отключал ЧистыйТВ, назад не возвращали, а пакет снова включён: его включила прошивка или магазин
  $back = @($journal | Where-Object { $now.Installed -ccontains $_ -and $now.Disabled -cnotcontains $_ })
  if ($back.Count) { $head += "- **Включились снова (не через ЧистыйТВ):** $(& $names $back)" }
  $head += @('', '**Что не получилось:**') + @($problems | ForEach-Object { "- $_" })
  $tail = @('', "**Системные пакеты не из базы ($($unknown.Count)):**", '', '```text') + $unknown + @('```')
  $ask = @('', '**Что случилось:** (опишите своими словами)')
  return [pscustomobject]@{
    Title = "Отчёт: $(if ($tvName.Count) { $tvName -join ' ' } else { 'Телевизор' }), Android $($now.Android)"
    Full  = ($head + $tail + $ask) -join "`n"
    Short = ($head + $ask) -join "`n"
    # Чаще всего доходит только краткий отчёт: главный экран и отключённое в нём нужнее всего
    Summary = @($versionLine, $androidLine, $platformLine, $dnsLine, "- **Последнее сообщение:** $($problems[-1])", $homeLine, $journalLine, $homesLine)
  }
}

# Адрес нового issue. Windows не откроет адрес длиннее 2 КБ, поэтому полный текст — в буфере обмена
function Get-ReportUrl($Report, [int]$Max = 2000) {
  $issue = "https://github.com/$($Script:Repo)/issues/new"
  $paste = 'Вставьте сюда отчёт: он уже в буфере обмена.'
  if ($Report.Title.Length -gt ($Max - $issue.Length)) { return $issue }
  $head = "$($issue)?title=$([uri]::EscapeDataString($Report.Title))&body="
  $encode = {
    param([string]$Body)
    if ($Body.Length -gt ($Max - $head.Length)) { return }
    $url = $head + [uri]::EscapeDataString($Body)
    if ($url.Length -le $Max) { return $url }
  }
  foreach ($body in @($Report.Full, $Report.Short)) {
    $url = & $encode $body
    if ($url) { return $url }
  }
  $summary = "Краткий отчёт. Чтобы приложить полный, замените этот текст содержимым буфера обмена.`n"
  $ask = "`n`n**Что случилось:** (опишите своими словами)"
  $summaryUrl = $null
  foreach ($line in $Report.Summary) {
    $candidate = "$summary`n$line"
    $url = & $encode ($candidate + $ask)
    if ($url) {
      $summary = $candidate
      $summaryUrl = $url
    }
  }
  if ($summaryUrl) { return $summaryUrl }
  $url = & $encode $paste
  if ($url) { return $url }
  return $issue
}

function Invoke-Report {
  Title 'Отчёт о телевизоре'
  Say '  Модель, сборка, системные пакеты и что не получилось. IP, MAC, серийный номер и ваши приложения в отчёт не попадают.' 'DarkGray'
  $report = Get-TvReport
  $dir = Join-Path $WorkDir (Get-TvKey)
  New-Item -ItemType Directory -Force -Path $dir | Out-Null
  $file = Join-Path $dir "report-$(Get-Date -Format 'yyyyMMdd-HHmmss').md"
  Set-Content -Path $file -Value $report.Full -Encoding UTF8
  Say ''
  Say $report.Short
  Say ''
  Ok "Полный отчёт: $file"
  if (-not (Confirm 'Открыть новый issue на GitHub? Отчёт скопируется в буфер, отправите его вы сами' $false)) {
    Say "  Нет аккаунта GitHub? Пришлите этот файл в Telegram $($Script:Author)." 'DarkGray'
    return
  }
  try {
    Set-Clipboard -Value $report.Full -ErrorAction Stop
    Ok 'Полный отчёт скопирован. Если GitHub покажет краткий отчёт или пустое описание, вставьте полный отчёт в поле описания.'
  } catch { Warn "Буфер обмена недоступен, возьмите текст из файла $file" }
  try { Start-Process (Get-ReportUrl $report) } catch { Warn "Браузер не открылся: https://github.com/$($Script:Repo)/issues/new" }
}

function Show-Finish {
  Title 'Напоследок'
  Say '  Когда закончите, выключите на ТВ «Отладку по сети» и «Отладку по USB»: порт 5555 открыт для всей домашней сети.' 'Yellow'
  Say "  Исходники и вопросы: https://github.com/$($Script:Repo) · автор $($Script:Author)" 'DarkGray'
  Invoke-Adb disconnect $Script:Serial | Out-Null
}

function Show-Menu {
  while ($true) {
    Title 'Что делаем?'
    Say '  1. Убрать рекламу и мусор (рекомендуется начать с этого)'
    Say '  2. YouTube без тормозов: SmartTube + VPN'
    Say '  3. Новый главный экран без рекламных рядов'
    Say '  4. Блокировка рекламы через DNS'
    Say '  5. Вернуть как было'
    Say '  6. Отчёт о телевизоре (что-то не получилось? соберёт данные для разработчика)'
    Say '  7. Клавиатура: Gboard или LeanKey вместо штатной'
    Say '  0. Выход'
    $item = Ask 'Пункт' '1'
    if ($item -eq '0') { return }
    try {
      switch ($item) {
        '1' { Invoke-Clean }
        '2' { Invoke-YouTube }
        '3' { Invoke-Launcher }
        '4' { Invoke-Dns }
        '5' { Invoke-Restore }
        '6' { Invoke-Report }
        '7' { Invoke-Keyboard }
        default { Warn 'Нет такого пункта' }
      }
    } catch [IO.IOException] { Fail $_.Exception.Message }
    if (-not (Update-TvInfo)) { return }
  }
}

# Перечитать сведения о ТВ. Связь пропала — предложить подключиться снова, а не падать со стектрейсом
function Update-TvInfo {
  $target = $Script:Serial
  while ($true) {
    try { $Script:Info = Get-TvInfo; return $true }
    catch [IO.IOException] {
      Warn 'Связи с телевизором нет.'
      if ($Yes -or -not (Confirm 'Подключиться снова?')) { return $false }
      Connect-Tv $target | Out-Null
      # Без адреса adb взял бы любое другое подключённое устройство
      $Script:Serial = $target
    }
  }
}

# ─── Запуск ──────────────────────────────────────────────────────────────

function Main {
  Say ''
  Say "  ЧистыйТВ $($Script:Version) — телевизор без рекламы и YouTube без тормозов" 'Cyan'
  Say '  Ничего не удаляется: приложения только отключаются, вернуть можно одной командой.' 'DarkGray'

  Title 'Подготовка'
  Say '  На ТВ: Настройки → Система → Об устройстве → 7 раз «Сборка» → «Для разработчиков» → «Отладка по USB»'
  Say '  и «Отладка по сети» (если есть). Компьютер и ТВ — в одной Wi-Fi сети.'
  Say "  Яндекс ТВ, Салют ТВ и другие платформы — пошагово: https://github.com/$($Script:Repo)/blob/main/docs/ADB.md" 'DarkGray'
  $Script:Adb = Get-AdbPath
  Invoke-Adb start-server | Out-Null
  if (-not (Select-Tv)) { return }

  try {
    $Script:Info = Get-TvInfo
    $Script:Db = Load-Db
    Show-Info

    switch ($Action) {
      'menu' { Show-Menu }
      'clean' { Invoke-Clean }
      'restore' { Invoke-Restore }
      'youtube' { Invoke-YouTube }
      'launcher' { Invoke-Launcher }
      'keyboard' { Invoke-Keyboard }
      'dns' { Invoke-Dns }
      'report' { Invoke-Report }
      'info' { }
    }
  } catch [IO.IOException] { Fail $_.Exception.Message }
  Show-Finish
}

Main
