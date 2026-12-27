# UltimateLink'i Windows'ta çalıştırılabilir bir uygulama (UltimateLink.exe) olarak paketler (jpackage).
# Neden: IDE'den başlatınca süreç "java.exe" olur; güvenlik duvarı izni ona verilir ve karışır.
# Paketlenmiş uygulama kendi adıyla ("UltimateLink") görünür, başlat menüsüne/masaüstüne kısayol eklenebilir.
#
# Kullanım (proje kökünden, PowerShell):
#   powershell -ExecutionPolicy Bypass -File tools\make-windows-app.ps1
#   ... -Installer     : ayrıca kurulum sihirbazı (.exe) üretir (WiX Toolset 3.x gerekir)
#   ... -Firewall      : (yönetici) gelen bağlantılar için güvenlik duvarı kuralı ekler
# Gereken: Windows, JDK 21 (jpackage içerir), JAVA_HOME ya da PATH'te.
param(
    [switch]$Installer,
    [switch]$Firewall
)
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')

function Find-JPackage {
    $cmd = Get-Command jpackage -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $roots = @()
    if ($env:JAVA_HOME) { $roots += $env:JAVA_HOME }
    # Amper'in kendi indirdiği JDK'lar, IntelliJ'in indirdikleri ve yaygin kurulum klasorleri
    $roots += @(
        "$env:LOCALAPPDATA\JetBrains\Amper\jdks",
        "$env:LOCALAPPDATA\Programs\Amper\jdks",
        "$env:USERPROFILE\.jdks",
        "$env:ProgramFiles\Java",
        "$env:ProgramFiles\Eclipse Adoptium",
        "$env:ProgramFiles\Microsoft",
        "$env:ProgramFiles\Amazon Corretto",
        "$env:ProgramFiles\BellSoft",
        "$env:ProgramFiles\Zulu",
        "$env:ProgramFiles\JetBrains"
    )
    foreach ($root in $roots) {
        if (-not $root -or -not (Test-Path $root)) { continue }
        $hit = Get-ChildItem -Path $root -Recurse -Filter jpackage.exe -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($hit) { return $hit.FullName }
    }
    return $null
}

$jpackage = Find-JPackage
if (-not $jpackage) {
    throw "jpackage.exe bulunamadi. JDK 21 kur (ornegin: winget install EclipseAdoptium.Temurin.21.JDK), yeni bir PowerShell ac ve tekrar dene."
}
Write-Host "==> jpackage: $jpackage"

Write-Host '==> Çalıştırılabilir jar derleniyor'
# Amper sarmalayıcısı Windows'ta kotlin.bat'tır.
$wrapper = if (Test-Path '.\kotlin.bat') { '.\kotlin.bat' } else { throw 'kotlin.bat bulunamadı (proje kökünde miyiz?)' }
& $wrapper package -m desktopApp
if ($LASTEXITCODE -ne 0) { throw "Derleme başarısız (kod $LASTEXITCODE)" }

# Önceki çalıştırmanın kopyalarını (build\windows-app) yok say; yalnızca Amper'in ürettiği çalıştırılabilir jar.
$jar = Get-ChildItem -Path build -Recurse -Filter *.jar |
    Where-Object { $_.FullName -notmatch 'windows-app' -and $_.FullName -match 'desktopApp' -and $_.Name -match 'executable' } |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $jar) { throw "Çalıştırılabilir jar bulunamadı. 'Get-ChildItem build -Recurse -Filter *.jar' çıktısını gönder." }
Write-Host "==> Jar: $($jar.FullName)"

$work = 'build\windows-app'
$inputDir = Join-Path $work 'input'
if (Test-Path $work) { Remove-Item $work -Recurse -Force }
New-Item -ItemType Directory -Force -Path $inputDir | Out-Null
Copy-Item $jar.FullName $inputDir

$common = @(
    '--name', 'UltimateLink',
    '--input', $inputDir,
    '--main-jar', $jar.Name,
    '--icon', 'tools\icon.ico',
    '--add-modules', 'java.base,java.desktop,java.logging,java.management,java.naming,java.net.http,java.prefs,java.sql,java.xml,jdk.unsupported,jdk.crypto.ec,jdk.localedata',
    '--java-options', '--enable-native-access=ALL-UNNAMED',
    '--dest', $work
)

Write-Host '==> Uygulama klasörü (UltimateLink.exe) oluşturuluyor'
& $jpackage --type app-image @common
if ($LASTEXITCODE -ne 0) { throw "jpackage basarisiz (kod $LASTEXITCODE)" }

if ($Installer) {
    Write-Host '==> Kurulum sihirbazı oluşturuluyor (WiX gerekir)'
    & $jpackage --type exe @common --win-menu --win-shortcut --win-dir-chooser --win-per-user-install
    if ($LASTEXITCODE -ne 0) { Write-Warning 'Kurulum sihirbazı üretilemedi (WiX Toolset 3.x kurulu mu?). Uygulama klasörü yine de hazır.' }
}

$exe = Join-Path $work 'UltimateLink\UltimateLink.exe'

if ($Firewall) {
    $isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
    if (-not $isAdmin) {
        Write-Warning 'Güvenlik duvarı kuralı için PowerShell yönetici olarak açılmalı; bu adım atlandı.'
    } else {
        $full = (Resolve-Path $exe).Path
        Get-NetFirewallRule -DisplayName 'UltimateLink' -ErrorAction SilentlyContinue | Remove-NetFirewallRule
        New-NetFirewallRule -DisplayName 'UltimateLink' -Direction Inbound -Program $full -Action Allow -Profile Any -RemoteAddress LocalSubnet | Out-Null
        Write-Host "==> Güvenlik duvarı: $full için yerel ağdan gelen bağlantılara izin verildi"
    }
}

Write-Host ''
Write-Host "Hazır: $exe"
Write-Host '1) İstediğin yere kopyala (ör. C:\Program Files\UltimateLink ya da masaüstü) ve UltimateLink.exe ile aç.'
Write-Host '2) İlk açılışta Windows güvenlik duvarı sorarsa "Özel" ve "Genel" ağları işaretle (ya da -Firewall ile çalıştır).'
Write-Host '3) Başlangıçta açılsın istersen UltimateLink.exe kısayolunu shell:startup klasörüne koy.'
