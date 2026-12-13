# Investigiert: Sind die Panda-Icons wirklich in res/, vorschau/ und APK?
$proj = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv"
Add-Type -AssemblyName System.Drawing

Write-Host '=== 1. Zeitstempel (vollstaendig) ==='
Get-ChildItem "$proj\app\res" -Recurse -Include ic_launcher.png, tv_banner.png | ForEach-Object {
    Write-Host ("{0}  {1} B  {2}" -f $_.FullName.Replace($proj, ''), $_.Length, $_.LastWriteTime.ToString('dd.MM HH:mm:ss'))
}
Get-Item "$proj\vorschau\icon.png", "$proj\vorschau\banner.png", "$proj\build\SerienStream-firetv.apk" -ErrorAction SilentlyContinue | ForEach-Object {
    Write-Host ("{0}  {1} B  {2}" -f $_.Name, $_.Length, $_.LastWriteTime.ToString('dd.MM HH:mm:ss'))
}

Write-Host '=== 2. Hash: vorschau-Kopie vs. res-Original ==='
$h1 = (Get-FileHash "$proj\vorschau\icon.png" -Algorithm MD5).Hash
$h2 = (Get-FileHash "$proj\app\res\mipmap-xxxhdpi\ic_launcher.png" -Algorithm MD5).Hash
Write-Host "vorschau\icon.png : $h1"
Write-Host "res xxxhdpi       : $h2"
Write-Host ("identisch        : " + ($h1 -eq $h2))

Write-Host '=== 3. Pixel-Analyse (Panda = viel Weiss + Schwarz, kein Rot) ==='
function Analyze([string]$path) {
    $bmp = New-Object System.Drawing.Bitmap($path)
    $white = 0; $black = 0; $red = 0; $total = 0
    for ($y = 0; $y -lt $bmp.Height; $y += 2) {
        for ($x = 0; $x -lt $bmp.Width; $x += 2) {
            $c = $bmp.GetPixel($x, $y); $total++
            if ($c.R -gt 200 -and $c.G -gt 200 -and $c.B -gt 200) { $white++ }
            elseif ($c.R -lt 60 -and $c.G -lt 60 -and $c.B -lt 60) { $black++ }
            elseif ($c.R -gt 140 -and $c.G -lt 100 -and $c.B -lt 100) { $red++ }
        }
    }
    $bmp.Dispose()
    Write-Host ("{0}: Samples={1} Weiss={2:P1} Schwarz={3:P1} Rot={4:P1}" -f (Split-Path $path -Leaf), $total, ($white/$total), ($black/$total), ($red/$total))
}
Analyze "$proj\app\res\mipmap-xxxhdpi\ic_launcher.png"
Analyze "$proj\vorschau\icon.png"
Analyze "$proj\app\res\drawable\tv_banner.png"

Write-Host '=== 4. Icon direkt aus der APK ==='
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead("$proj\build\SerienStream-firetv.apk")
$entry = $zip.Entries | Where-Object { $_.FullName -like '*xxxhdpi*ic_launcher*' } | Select-Object -First 1
if ($entry) {
    Write-Host ("APK-Eintrag: " + $entry.FullName + " (" + $entry.Length + " B)")
    $tmp = Join-Path $env:TEMP 'opencode\apk-icon.png'
    [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $tmp, $true)
    $h3 = (Get-FileHash $tmp -Algorithm MD5).Hash
    Write-Host "APK-Icon MD5 : $h3"
    Write-Host ("gleich wie res-Datei: " + ($h3 -eq $h2))
} else {
    Write-Host 'KEIN xxxhdpi-Icon im APK gefunden. PNG-Eintraege:'
    $zip.Entries | Where-Object { $_.FullName -like '*.png' } | ForEach-Object { Write-Host ("  " + $_.FullName) }
}
$zip.Dispose()

Write-Host '=== 5. make-icons.ps1: Panda-Code + Fix vorhanden? ==='
$mc = Get-Content "$proj\make-icons.ps1" -Raw
Write-Host ("Draw-PandaHead Definition : " + ($mc -match 'function Draw-PandaHead'))
Write-Host ("ResetTransform (Fix)      : " + ($mc -match 'ResetTransform'))
Write-Host ("$g.Restore() (alter Bug)  : " + ($mc -match [regex]::Escape('$g.Restore()')))