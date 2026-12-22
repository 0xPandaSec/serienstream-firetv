<#
.SYNOPSIS
    Smoke-Test fuer die Fire-TV-App (serienstream-firetv) per adb.
.DESCRIPTION
    Prueft: Verbindung + Wake, installierte versionCode, Launcher-Start,
    Crash-freien Lauf (logcat FATAL-Check), UI im Vordergrund (uiautomator-Dump)
    und meldet die TV-DNS-Server (fuer die Pi-hole-Deckungsfrage).
    Exit 0 = alles gruen, Exit 1 =FAIL.
.EXAMPLE
    pwsh tools/tv-smoke-test.ps1
    pwsh tools/tv-smoke-test.ps1 -TvIp 192.168.178.99
#>
param(
    [string]$TvIp = "192.168.178.74",
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe",
    [string]$Pkg = "de.serienstream.firetv"
)

$ErrorActionPreference = "Continue"
$dev = "${TvIp}:5555"
$pass = 0; $fail = 0

Write-Host "=== TV-Smoke-Test ($dev) ==="

# 0) Verbindung + Wecken
$connect = (& $Adb connect $dev 2>&1 | Out-String).Trim()
Write-Host "[INFO] adb connect: $connect"
if ($connect -notmatch "connected") { Write-Host "[FAIL] TV nicht erreichbar ($dev)"; exit 1 }
& $Adb -s $dev shell input keyevent 224 | Out-Null   # KEYCODE_WAKEUP
Start-Sleep -Seconds 2

# 1) App installiert + versionCode
$dump = (& $Adb -s $dev shell dumpsys package $Pkg 2>&1 | Out-String)
if ($dump -match "versionCode=(\d+)") {
    $vc = [int]$Matches[1]
    $pass++
    Write-Host "[PASS] App installiert (versionCode=$vc)"
}
else {
    $fail++
    Write-Host "[FAIL] App $Pkg nicht installiert (oder dumpsys leer)"
    exit 1
}

# 2) Launcher-Start
& $Adb -s $dev shell monkey -p $Pkg -c android.intent.category.LAUNCHER 1 2>&1 | Out-Null
Start-Sleep -Seconds 6

# 3) Crash-Check via logcat
$logs = (& $Adb -s $dev shell "logcat -d -t 400" 2>&1 | Out-String)
$crashLines = @(($logs -split "`n") | Select-String "FATAL EXCEPTION|E AndroidRuntime" | Select-Object -First 5)
if ($crashLines.Count -gt 0) {
    $fail++
    Write-Host "[FAIL] Crash in logcat:"
    $crashLines | ForEach-Object { Write-Host "        $_" }
}
else {
    $pass++
    Write-Host "[PASS] kein FATAL EXCEPTION / AndroidRuntime-Crash"
}
$ssLines = @(($logs -split "`n") | Select-String "SerienStream" | Select-Object -First 5)
if ($ssLines.Count -gt 0) {
    Write-Host "[INFO] SerienStream-Tags im Log:"
    $ssLines | ForEach-Object { Write-Host "        $_" }
}

# 4) UI-Dump: App im Vordergrund / gerendert?
& $Adb -s $dev shell "uiautomator dump /sdcard/tv-smoke.xml" 2>&1 | Out-Null
$xml = (& $Adb -s $dev shell "cat /sdcard/tv-smoke.xml" 2>&1 | Out-String)
if ($xml -match [regex]::Escape($Pkg)) {
    $pass++
    Write-Host "[PASS] UI-Dump enthaelt $Pkg (App gerendert)"
}
else {
    Write-Host "[WARN] UI-Dump enthaelt $Pkg nicht (Dump waehrend Wiedergabe oft stale - bekannt)"
}

# 5) TV-DNS (Pi-hole-Deckung)
$dns1 = ((& $Adb -s $dev shell getprop net.dns1 2>&1 | Out-String) -replace "`r|`n", "").Trim()
$dns2 = ((& $Adb -s $dev shell getprop net.dns2 2>&1 | Out-String) -replace "`r|`n", "").Trim()
Write-Host "[INFO] TV-DNS: dns1='$dns1' dns2='$dns2'"

Write-Host ("`n=== Ergebnis: {0} PASS, {1} FAIL ===" -f $pass, $fail)
if ($fail -gt 0) { exit 1 } else { exit 0 }
