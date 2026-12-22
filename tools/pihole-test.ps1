<#
.SYNOPSIS
    Testumgebung: prueft die Pi-hole-Blockliste fuer serienstream-firetv.
.DESCRIPTION
    Fragt den Pi-hole per DNS ab:
      - alle 27 Domainn aus pihole-blocklist.txt muessen GEBLOCKT sein
        (0.0.0.0 / NXDOMAIN / keine A-Antwort)
      - Subdomain-Stichproben pruefen die Wildcard-Wirkung (cdn.*)
      - Player-/Seiten-Domains muessen AUFLOENSEN (sonst stirbt das Video)
    Exit 0 = alles gruen, Exit 1 = mindestens ein FAIL.
.EXAMPLE
    pwsh tools/pihole-test.ps1
    pwsh tools/pihole-test.ps1 -Pi 10.0.0.5
#>
param(
    [string]$Pi = "192.168.178.167",
    [string]$BlocklistFile = (Join-Path $PSScriptRoot "..\pihole-blocklist.txt")
)

$ErrorActionPreference = "Continue"

$blocked = @(Get-Content $BlocklistFile | ForEach-Object { $_.Trim() } |
    Where-Object { $_ -and $_ -notmatch '^#' })

# Subdomain-Stichproben fuer die ersten 3 Eintraege (Wildcard-Check)
$wildSamples = @($blocked | Select-Object -First 3 | ForEach-Object { "cdn.$_" })

# Domains, die AUFLOENSEN muessen (Serie + Player + Sanity-Check)
$allowed = @(
    "serienstream.to",
    "voe.sx",
    "dood.stream",
    "allisonargueworker.com",
    "google.com"
)

function Resolve-Check([string]$Domain) {
    # Liefert @{ Blocked = bool; Ip = string }
    try {
        $r = @(Resolve-DnsName -Name $Domain -Server $Pi -Type A -ErrorAction Stop)
        $ips = @($r | Where-Object { $_.IPAddress } | ForEach-Object { $_.IPAddress })
        $real = @($ips | Where-Object { $_ -and $_ -ne "0.0.0.0" })
        if ($real.Count -gt 0) { return @{ Blocked = $false; Ip = ($real -join ", ") } }
        if ($ips.Count -gt 0)  { return @{ Blocked = $true;  Ip = "0.0.0.0" } }
        return @{ Blocked = $true; Ip = "(keine A-Antwort / NODATA)" }
    }
    catch {
        # NXDOMAIN / SERVFAIL / Timeout -> als blockiert werten
        $msg = ($_.Exception.Message -split "`n")[0]
        return @{ Blocked = $true; Ip = "(NXDOMAIN/Fehler: $msg)" }
    }
}

$pass = 0; $fail = 0
Write-Host "=== Pi-hole-Test gegen $Pi ==="
Write-Host "Blockliste: $BlocklistFile ($($blocked.Count) Domainn)"

Write-Host "`n--- MUSS geblockt sein ($($blocked.Count) + $($wildSamples.Count) Subdomain-Stichproben):"
foreach ($d in ($blocked + $wildSamples)) {
    $res = Resolve-Check $d
    if ($res.Blocked) {
        $pass++
        Write-Host ("  [PASS] {0,-32} {1}" -f $d, $res.Ip)
    }
    else {
        $fail++
        Write-Host ("  [FAIL] {0,-32} loest auf als {1} -- nicht blockiert!" -f $d, $res.Ip)
    }
}

Write-Host "`n--- MUSS aufloesen (Serie/Player/Sanity):"
foreach ($d in $allowed) {
    $res = Resolve-Check $d
    if (-not $res.Blocked) {
        $pass++
        Write-Host ("  [PASS] {0,-32} {1}" -f $d, $res.Ip)
    }
    else {
        $fail++
        Write-Host ("  [FAIL] {0,-32} wird geblockt / toter DNS!  {1}" -f $d, $res.Ip)
    }
}

Write-Host ("`n=== Ergebnis: {0} PASS, {1} FAIL ===" -f $pass, $fail)
if ($fail -gt 0) { exit 1 } else { exit 0 }
