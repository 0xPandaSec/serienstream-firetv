# Klont die serienstream.to-Startseite lokal (Assets via --resolve auf die echte IP,
# weil die Domain beim Anbieter DNS-gesperrt ist), damit sie in der App-Vorschau
#Gerendert werden kann.
$ErrorActionPreference = 'SilentlyContinue'
$src = "$env:TEMP\opencode\real-to.html"
$base = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\vorschau"
$dst = Join-Path $base 'clone'
New-Item -ItemType Directory -Force -Path $dst | Out-Null

$ip = '186.2.163.190'
$ua = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36'
$html = Get-Content $src -Raw

# Alle serienstream.to-URLs sammeln
$urls = [regex]::Matches($html, 'https://serienstream\.to/[^"''<>\s\)]+') | ForEach-Object { $_.Value.TrimEnd('"', "'", '>', ')', ';') } | Sort-Object -Unique
Write-Host ("Gefundene URLs: " + $urls.Count)

$assetPattern = '\.(css|js|mjs|png|jpe?g|webp|svg|gif|ico|woff2?|woff|ttf|otf|eot|mp4|webm|avif)(\?|$)'
$downloaded = 0; $skipped = 0
foreach ($u in $urls) {
    $isAsset = ($u -match $assetPattern) -or ($u -match '/(build|assets|images?|img|favicon)')
    if (-not $isAsset) { $skipped++; continue }
    $rel = ($u -replace '^https://serienstream\.to/', '') -replace '\?.*$', ''
    if ([string]::IsNullOrWhiteSpace($rel)) { continue }
    $local = Join-Path $dst ($rel -replace '/', '\')
    New-Item -ItemType Directory -Force -Path (Split-Path $local -Parent) | Out-Null
    if (-not (Test-Path $local)) {
        curl.exe -sSLk --max-time 25 --resolve "serienstream.to:443:$ip" -A $ua -o $local $u 2>$null
        if ((Test-Path $local) -and ((Get-Item $local).Length -gt 0)) { $downloaded++ }
        else { Remove-Item $local -ErrorAction SilentlyContinue }
    } else { $downloaded++ }
}
Write-Host ("Assets geladen: $downloaded  (nicht-Asset-URLs uebersprungen: $skipped)")

# HTML umschreiben: absolute URLs -> lokale relative Pfade (ohne Query)
foreach ($u in $urls) {
    if ($u -notmatch $assetPattern -and $u -notmatch '/(build|assets|images?|img|favicon)') { continue }
    $rel = ($u -replace '^https://serienstream\.to/', '') -replace '\?.*$', ''
    if ($rel -ne $u) { $html = $html.Replace($u, $rel) }
}
# Bare-Domain-Faelle
$html = $html.Replace('https://serienstream.to/', '')
$outFile = Join-Path $dst 'index.html'
Set-Content -Path $outFile -Value $html -Encoding UTF8
Write-Host ("Clone geschrieben: " + $outFile + " (" + (Get-Item $outFile).Length + " Bytes)")

# Grob pruefen: wichtigste Assets vorhanden?
$check = @('build\assets\app-BaltnzcE.css', 'build\assets\app-BaltnzcE.js')
foreach ($c in $check) {
    $p = Join-Path $dst $c
    if (Test-Path $p) { Write-Host ("OK  " + $c + " (" + (Get-Item $p).Length + " B)") }
    else {
        $alt = Get-ChildItem (Join-Path $dst 'build\assets') -Filter (Split-Path $c -Leaf) -ErrorAction SilentlyContinue
        if ($alt) { Write-Host ("OK (andere version) " + $alt.Name) } else { Write-Host ("FEHLT " + $c) }
    }
}