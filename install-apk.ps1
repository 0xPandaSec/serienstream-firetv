# Installiert build\SerienStream-firetv.apk auf einem Fire TV via ADB.
#
# 1. Auf dem Fire TV: Einstellungen → Gerät (My Fire TV) → Entwickleroptionen
#    → "ADB-Debugging" = EIN  (Entwickleroptionen ggf. vorher freischalten:
#    Einstellungen → Gerät → Über → "Build"/Gerätename ~7x anwählen)
# 2. Fire TV IP ablesen (Einstellungen → Netzwerk → aktuelles Netzwerk)
# 3. Dieses Skript starten.

$ErrorActionPreference = 'Stop'
$adb = if ($env:ADB) { $env:ADB } else { "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" }
$apk = Join-Path $PSScriptRoot 'build\SerienStream-firetv.apk'

if (-not (Test-Path $adb)) { throw "adb nicht gefunden: $adb" }
if (-not (Test-Path $apk)) { throw "APK nicht gefunden – zuerst: powershell -File build.ps1" }

Write-Host 'Geräte:'
& $adb devices | ForEach-Object { Write-Host "  $_" }

$lines = & $adb devices | Select-Object -Skip 1 | Where-Object { $_ -match "\sdevice$" -and $_ -notmatch "offline|unauthorized" }
if (-not $lines -or $lines.Count -eq 0) {
    $ip = Read-Host 'Fire TV IP-Adresse (z.B. 192.168.1.20)'
    & $adb connect ($ip + ':5555') | Out-Null
    Start-Sleep -Seconds 2
    # Auf dem Fire TV ggf. den Bestätigungsdialog ("ADB debugging erlauben") mit OK bestätigen
    & $adb devices | ForEach-Object { Write-Host "  $_" }
}

& $adb install -r $apk
if ($LASTEXITCODE -ne 0) { throw "Installation fehlgeschlagen (Exit $LASTEXITCODE)" }

Write-Host 'Starte App...'
& $adb shell monkey -p de.serienstream.firetv -c android.intent.category.LAUNCHER 1 | Out-Null
Write-Host 'Fertig. Die App "SerienStream" sollte in der Apps-Reihe erscheinen.'