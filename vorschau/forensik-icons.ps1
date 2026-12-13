# Forensik: Was ist wirklich im Icon? Histogramm + Pixel-Proben + APK-Icon + altes Screenshot.
$proj = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv"
Add-Type -AssemblyName System.Drawing

function Show-Histogram([string]$path, [string]$label) {
    Write-Host "--- Histogramm $label ---"
    $bmp = New-Object System.Drawing.Bitmap($path)
    $colors = @{}
    for ($y = 0; $y -lt $bmp.Height; $y++) {
        for ($x = 0; $x -lt $bmp.Width; $x++) {
            $c = $bmp.GetPixel($x, $y)
            # Auf 32er-Raster quantisieren
            $q = "{0:X1}-{1:X1}-{2:X1}" -f [int]($c.R/32), [int]($c.G/32), [int]($c.B/32)
            if ($colors.ContainsKey($q)) { $colors[$q]++ } else { $colors[$q] = 1 }
        }
    }
    $bmp.Dispose()
    $total = ($colors.Values | Measure-Object -Sum).Sum
    $colors.GetEnumerator() | Sort-Object Value -Descending | Select-Object -First 8 | ForEach-Object {
        Write-Host ("  Farbe {0}: {1:P1}" -f $_.Key, ($_.Value / $total))
    }
}

function Probe([string]$path, [string]$label, [int]$cx, [int]$cy) {
    Write-Host "--- Pixel-Proben $label (Bezugspunkt $cx,$cy) ---"
    $bmp = New-Object System.Drawing.Bitmap($path)
    #比例 skaliert: Icon ist 192px, Proben relativ dazu
    $pts = [ordered]@{
        'Kopf-Mitte (soll WEISS sein)'   = @($cx, [int]($cy * 1.0))
        'Stirn (ueber Augen)'            = @($cx, [int]($cy * 0.82))
        'Kinn (unter Nase)'              = @($cx, [int]($cy * 1.30))
        'linkes Ohr (soll SCHWARZ)'      = @([int]($cx * 0.60), [int]($cy * 0.59))
        'rechtes Ohr (soll SCHWARZ)'     = @([int]($cx * 1.40), [int]($cy * 0.59))
        'linker-Augenpatch (SCHWARZ)'    = @([int]($cx * 0.76), [int]($cy * 0.97))
        'Nase (soll SCHWARZ)'            = @($cx, [int]($cy * 1.18))
        'Hintergrund oben-links'         = @([int]($cx * 0.18), [int]($cy * 0.18))
    }
    foreach ($k in $pts.Keys) {
        $p = $pts[$k]
        $x = [Math]::Max(0, [Math]::Min($bmp.Width - 1, $p[0]))
        $y = [Math]::Max(0, [Math]::Min($bmp.Height - 1, $p[1]))
        $c = $bmp.GetPixel($x, $y)
        Write-Host ("  {0,-34} ({1,3},{2,3}) = RGB({3,3},{4,3},{5,3}) A={6}" -f $k, $x, $y, $c.R, $c.G, $c.B, $c.A)
    }
    $bmp.Dispose()
}

$icon = "$proj\vorschau\icon.png"
Show-Histogram $icon 'AKTUELLS vorschau\icon.png'
Probe $icon 'AKTUELLS' 96 100

$apkIcon = Join-Path $env:TEMP 'opencode\apk-icon.png'
if (Test-Path $apkIcon) {
    Show-Histogram $apkIcon 'APK-Icon (entpackt)'
    Probe $apkIcon 'APK-ICON' 96 100
}

Write-Host '--- Git: alten Icon-Stand pruefen ---'
Set-Location $proj
git log --oneline -5 -- app/res 2>&1 | ForEach-Object { Write-Host $_ }
git status --short app/res 2>&1 | Select-Object -First 8 | ForEach-Object { Write-Host $_ }

Write-Host '--- Alte Browser-Screenshots (Vergleich old vs new) ---'
$cache = 'C:\Users\ipadi\.cache\opencode'
Get-ChildItem $cache -Directory -ErrorAction SilentlyContinue | Where-Object { $_.Name -like 'browser*' } | ForEach-Object {
    Get-ChildItem $_.FullName -Recurse -Include *.jpeg, *.png -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 6 |
        ForEach-Object { Write-Host ("  {0}  {1} B  {2}" -f $_.FullName, $_.Length, $_.LastWriteTime.ToString('HH:mm:ss')) }
}