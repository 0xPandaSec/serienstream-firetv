# 1) Icons mit dem (korrigierten) Skript neu zeichnen
# 2) Pixel-Proben: Sind Ohren, Patches, Nase diesmal wirklich gesetzt?
$proj = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv"
Add-Type -AssemblyName System.Drawing

Write-Host '=== NEU ZEICHNEN ==='
& "$proj\make-icons.ps1" -Force

Write-Host ''
Write-Host '=== PROBE: xxxhdpi-Icon (192x192, cx=96 cy=99.8 s=115.2) ==='
function Probe([string]$path, [object[]]$points) {
    $bmp = New-Object System.Drawing.Bitmap($path)
    foreach ($p in $points) {
        $x = [Math]::Max(0, [Math]::Min($bmp.Width - 1, [int]$p[1]))
        $y = [Math]::Max(0, [Math]::Min($bmp.Height - 1, [int]$p[2]))
        $c = $bmp.GetPixel($x, $y)
        Write-Host ("  {0,-38} ({1,3},{2,3}) = RGB({3,3},{4,3},{5,3})" -f $p[0], $x, $y, $c.R, $c.G, $c.B)
    }
    $bmp.Dispose()
}

$icon = "$proj\app\res\mipmap-xxxhdpi\ic_launcher.png"
Probe $icon @(
    @('Ohr links  Mitte  (erwarte Schwarz ~20,20,22)', 57, 59),
    @('Ohr rechts Mitte  (erwarte Schwarz)',           135, 59),
    @('Ohr links  aussen (erwarte Schwarz)',           42, 48),
    @('Patch links aussen (erwarte Schwarz)',          63, 88),
    @('Nase       Mitte  (erwarte Schwarz)',           96, 123),
    @('Kopf       Mitte  (erwarte Weiss 250,250,247)', 96, 100),
    @('Kinn                 (erwarte Weiss)',          96, 145),
    @('Hintergrund       (erwarte Dunkelblau)',        20, 100)
)

Write-Host ''
Write-Host '=== PROBE: Banner (320x180, Panda bei 82,88 s=105) ==='
$banner = "$proj\app\res\drawable\tv_banner.png"
Probe $banner @(
    @('Ohr links  (erwarte Schwarz)',                  47, 51),
    @('Ohr rechts (erwarte Schwarz)',                  117, 51),
    @('Kopf       (erwarte Weiss)',                    82, 91),
    @('Nase       (erwarte Schwarz)',                  82, 111),
    @('Hintergrund (erwarte Dunkelblau)',              250, 30)
)