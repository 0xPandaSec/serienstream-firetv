# Laedt alle fernsehserien.de-Cover lokal herunter und rewritten die URLs im Klon,
# damit die Vorschau nicht von externen Hostern abhaengt.
$ErrorActionPreference = 'SilentlyContinue'
$clone = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\vorschau\clone"
$idx = Join-Path $clone 'index.html'
$html = Get-Content $idx -Raw

$urls = [regex]::Matches($html, 'https://bilder\.fernsehserien\.de/[^"''\s>]+') | ForEach-Object { $_.Value } | Sort-Object -Unique
Write-Host ("Cover-URLs gefunden: " + $urls.Count)

$covDir = Join-Path $clone 'covers'
New-Item -ItemType Directory -Force -Path $covDir | Out-Null

$ok = 0; $fail = 0; $i = 0
foreach ($u in $urls) {
    $i++
    $name = [System.IO.Path]::GetFileName(($u -replace '\?.*$', ''))
    if ([string]::IsNullOrWhiteSpace($name)) { $name = "img_$i" }
    $local = Join-Path $covDir ("{0:d3}_{1}" -f $i, $name)
    if (-not ((Test-Path $local) -and ((Get-Item $local).Length -gt 0))) {
        curl.exe -sSL --max-time 20 -o $local $u 2>$null
        if ((Test-Path $local) -and ((Get-Item $local).Length -gt 0)) { $ok++ }
        else { Remove-Item $local -ErrorAction SilentlyContinue; $fail++; continue }
    } else { $ok++ }
    $rel = 'covers/' + (Split-Path $local -Leaf)
    $html = $html.Replace($u, $rel)
}

Set-Content -Path $idx -Value $html -Encoding UTF8
$size = (Get-ChildItem $covDir -File | Measure-Object -Property Length -Sum).Sum
Write-Host ("Covers geladen: $ok  Fehlgeschlagen: $fail  Groesse: " + [math]::Round($size/1MB,2) + " MB")