<#
.SYNOPSIS
    TV-Suchttest: unscharfe Suche per Deep-Link (--es query) auf dem Fire TV.
.DESCRIPTION
    Startet SearchActivity mit Query-Extra, dumpet die UI und prüft, ob der
    erwartete Titel in der Trefferliste steht. Deckt ab: Punktuation-Umwege
    ("swat" -> "S.W.A.T."), Squash-Treffer, Umlaut-Umwege ("turkisch").
    Exit 0 = alles gruen.
.EXAMPLE
    powershell -File tools/tv-search-test.ps1
#>
param(
    [string]$TvIp = "192.168.178.74",
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$dev = "${TvIp}:5555"
& $Adb connect $dev | Out-Null
& $Adb -s $dev shell input keyevent 224 | Out-Null   # wake

$cases = @(
    @{ q = "swat";       expect = "S.W.A.T." },          # Punktuation-Umweg
    @{ q = "swatexiles"; expect = "S.W.A.T. Exiles" },   # Squash ohne Wortgrenze
    @{ q = "turkisch";   expect = "Türkisch" },          # Umlaut-Umweg (Base-Fold)
    @{ q = "fuer";       expect = "Alarm für Cobra 11" },# Transliteration ("für"->"fuer")
    @{ q = "fur";        expect = "Alles für die Liebe" } # Basis-Fold ("für"->"fur",frueher im Index)
)

$pass = 0; $fail = 0
foreach ($c in $cases) {
    & $Adb -s $dev shell "am start -n de.serienstream.firetv/.SearchActivity --es query '$($c.q)'" | Out-Null
    Start-Sleep -Seconds 4
    & $Adb -s $dev shell "uiautomator dump /sdcard/tv-search.xml" | Out-Null
    $xml = (& $Adb -s $dev shell "cat /sdcard/tv-search.xml" | Out-String)
    if ($xml.Contains($c.expect)) {
        $pass++
        Write-Host ("[PASS] query '{0}' -> '{1}' gefunden" -f $c.q, $c.expect)
    }
    else {
        $fail++
        Write-Host ("[FAIL] query '{0}' -> '{1}' fehlt im Dump" -f $c.q, $c.expect)
    }
    & $Adb -s $dev shell input keyevent 4 | Out-Null   # zurueck (Stack raeumen)
    Start-Sleep -Seconds 1
}

Write-Host ("=== Ergebnis: {0} PASS, {1} FAIL ===" -f $pass, $fail)
if ($fail -gt 0) { exit 1 } else { exit 0 }
