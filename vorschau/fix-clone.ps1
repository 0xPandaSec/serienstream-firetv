# Fixt den Klon: Medien-Referenzen mit Query (?format=jpg) zeigen auf Dateien ohne
# Query. -> Dateien korrekt umbenennen (.jpg/.webp/...) und HTML-Refs bereinigen.
$ErrorActionPreference = 'SilentlyContinue'
$clone = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\vorschau\clone"
$idx = Join-Path $clone 'index.html'
$html = Get-Content $idx -Raw

$renamed = 0; $refsFixed = 0

# 1) Media-Refs mit ?format=xxx -> Extension anhaengen (Datei + Ref)
$m1 = [regex]::Matches($html, '(src|href|data-src)="(/media/[^"?]+)\?format=(\w+)"')
foreach ($m in $m1) {
    $attr = $m.Groups[1].Value; $path = $m.Groups[2].Value; $ext = $m.Groups[3].Value
    $old = Join-Path $clone ($path.TrimStart('/') -replace '/', '\')
    $newName = [System.IO.Path]::GetFileName($old) + '.' + $ext
    $new = Join-Path (Split-Path $old -Parent) $newName
    if ((Test-Path $old) -and -not (Test-Path $new)) { Rename-Item -Path $old -NewName $newName; $renamed++ }
    $html = $html.Replace($m.Value, ($attr + '="' + $path + '.' + $ext + '"'))
    $refsFixed++
}

# 2) Alle weiteren lokalen Refs mit Query: Query strippen, wenn Datei ohne Query existiert
$m2 = [regex]::Matches($html, '(src|href|data-src)="(/[^"]+\?[^"]+)"')
foreach ($m in $m2) {
    $attr = $m.Groups[1].Value; $p = $m.Groups[2].Value
    $clean = ($p -replace '\?.*$', '')
    $local = Join-Path $clone ($clean.TrimStart('/') -replace '/', '\')
    if (Test-Path $local) {
        $html = $html.Replace($m.Value, ($attr + '="' + $clean + '"'))
        $refsFixed++
    }
}

# 3) CSS url(...)-Refs mit Query (falls vorhanden)
$m3 = [regex]::Matches($html, 'url\((/[^)?]+\?[^)]+)\)')
foreach ($m in $m3) {
    $p = $m.Groups[1].Value
    $clean = ($p -replace '\?.*$', '')
    $local = Join-Path $clone ($clean.TrimStart('/') -replace '/', '\')
    if (Test-Path $local) { $html = $html.Replace($m.Value, 'url(' + $clean + ')'); $refsFixed++ }
}

Set-Content -Path $idx -Value $html -Encoding UTF8
Write-Host ("Umbenannt: $renamed  Refs gefixt: $refsFixed")

# 4) Pruefen: Restliche Refs mit Query?
$rest = [regex]::Matches($html, '(src|href|data-src)="[^"]*\?[^"]*"') | ForEach-Object { $_.Value } | Where-Object { $_ -notmatch 'https?://' } | Select-Object -First 5
if ($rest) { Write-Host 'Restliche lokale Query-Refs:'; $rest } else { Write-Host 'Keine restlichen lokalen Query-Refs.' }