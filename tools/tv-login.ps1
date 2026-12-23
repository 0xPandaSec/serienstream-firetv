<#
.SYNOPSIS
    Login-Handoff: schickt die serienstream.to-Credentials an die Fire-TV-App.
.DESCRIPTION
    Liesst tools/credentials.local.txt (Zeile 1 = E-Mail, Zeile 2 = Passwort),
    startet die LoginActivity auf dem TV mit den Extras (--es auto 1) —
    die App meldet sich selbst an, kein Tippen auf der TV noetig.
    Danach: gesehene Episoden + Wunschliste synchronisieren (PC <-> TV).
.EXAMPLE
    powershell -File tools\tv-login.ps1
    powershell -File tools\tv-login.ps1 -TvIp 192.168.178.99
#>
param(
    [string]$TvIp = "192.168.178.74",
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe",
    [string]$CredFile = "$PSScriptRoot\credentials.local.txt"
)

$ErrorActionPreference = "Continue"
$dev = "${TvIp}:5555"

if (-not (Test-Path $CredFile)) {
    Write-Host "[FAIL] $CredFile fehlt."
    Write-Host "       Anlegen mit zwei Zeilen: E-Mail, Passwort (gitignored)."
    exit 1
}
$lines = @(Get-Content $CredFile | ForEach-Object { $_.Trim() } | Where-Object { $_ })
if ($lines.Count -lt 2) {
    Write-Host "[FAIL] Credentials-File unvollstaendig (Zeile 1 E-Mail, Zeile 2 Passwort)."
    exit 1
}
$email = $lines[0]
$pass = $lines[1]

& $Adb connect $dev | Out-Null
& $Adb -s $dev shell input keyevent 224 | Out-Null   # wake
& $Adb -s $dev shell "am start -n de.serienstream.firetv/.LoginActivity --es email '$email' --es pass '$pass' --es auto 1" | Out-Null
Write-Host "[OK] Login-Handoff gesendet ($email) — Status erscheint auf der TV."
Write-Host "     Danach: Browse -> 'Wunschliste (Konto)' + Detailseiten zeigen gesehene Folgen."
