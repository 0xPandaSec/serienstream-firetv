# Zweiter Pass: root-relative Asset-Pfade (/build/..., /assets/...) herunterladen.
$ErrorActionPreference = 'SilentlyContinue'
$src = "$env:TEMP\opencode\real-to.html"
$dst = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\vorschau\clone"
$ip = '186.2.163.190'
$ua = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36'
$html = Get-Content $src -Raw

$paths = [regex]::Matches($html, '["''](/(?:build|assets|images?|img|favicon|icons?|media|uploads)[^"''\s>]*)["'']') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique
Write-Host ("Relative Asset-Pfade: " + $paths.Count)

$downloaded = 0
foreach ($p in $paths) {
    $clean = ($p -replace '\?.*$', '')
    if ([string]::IsNullOrWhiteSpace($clean)) { continue }
    $local = Join-Path $dst ($clean.TrimStart('/') -replace '/', '\')
    New-Item -ItemType Directory -Force -Path (Split-Path $local -Parent) | Out-Null
    if (-not (Test-Path $local) -or (Get-Item $local).Length -eq 0) {
        $full = 'https://serienstream.to' + $p
        curl.exe -sSLk --max-time 25 --resolve "serienstream.to:443:$ip" -A $ua -o $local $full 2>$null
        if ((Test-Path $local) -and ((Get-Item $local).Length -gt 0)) { $downloaded++ }
        else { Remove-Item $local -ErrorAction SilentlyContinue }
    } else { $downloaded++ }
}
Write-Host ("Zusätzlich geladen/vorhanden: $downloaded")

# CSS/JS-Dateien pruefen
Get-ChildItem (Join-Path $dst 'build\assets') -ErrorAction SilentlyContinue | Select-Object Name, Length | Format-Table -AutoSize

# Icons/Banner fuer die Vorschau-Seite in den vorschau-Ordner kopieren
# (Browser: Parent-Ordner sind fuer Dateien nicht verfuegbar)
$vbase = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\vorschau"
Copy-Item "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\app\res\mipmap-xxxhdpi\ic_launcher.png" (Join-Path $vbase 'icon.png') -Force
Copy-Item "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\app\res\drawable\tv_banner.png" (Join-Path $vbase 'banner.png') -Force
Write-Host 'icon.png + banner.png kopiert'