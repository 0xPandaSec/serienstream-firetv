# Erzeugt App-Icon (alle Dichten) + Fire-TV-Banner als PNG via System.Drawing.
# Motiv: Panda-Kopf auf dunklem Verlauf-Hintergrund.
# Wird von build.ps1 automatisch aufgerufen (-Force forciertNeuerzeugung).
param([switch]$Force)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$root = $PSScriptRoot
$res  = Join-Path $root 'app\res'

$BLACK = [System.Drawing.Color]::FromArgb(255, 20, 20, 22)
$WHITE = [System.Drawing.Color]::FromArgb(255, 250, 250, 247)

function New-RoundedPath([int]$w, [int]$h, [int]$r) {
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $d = $r * 2
    $p.AddArc(0, 0, $d, $d, 180, 90)
    $p.AddArc($w - $d, 0, $d, $d, 270, 90)
    $p.AddArc($w - $d, $h - $d, $d, $d, 0, 90)
    $p.AddArc(0, $h - $d, $d, $d, 90, 90)
    $p.CloseFigure()
    return $p
}

function Draw-PandaHead([System.Drawing.Graphics]$g, [double]$cx, [double]$cy, [double]$s) {
    # s = Kopf-Referenzbreite. Alles relativ zu cx/cy/s gezeichnet.
    $black = New-Object System.Drawing.SolidBrush($BLACK)
    $white = New-Object System.Drawing.SolidBrush($WHITE)
    $penW = [single]([Math]::Max(1.4, $s * 0.032))
    $pen = New-Object System.Drawing.Pen($BLACK, $penW)
    $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round

    # Ohren (schwarz, hinter dem Kopf)
    $earR = [single]($s * 0.185)
    $g.FillEllipse($black, [single]($cx - $s * 0.335 - $s * 0.185), [single]($cy - $s * 0.355 - $s * 0.185), [single]($earR * 2), [single]($earR * 2))
    $g.FillEllipse($black, [single]($cx + $s * 0.335 - $s * 0.185), [single]($cy - $s * 0.355 - $s * 0.185), [single]($earR * 2), [single]($earR * 2))

    # Kopf (weiss)
    $hw = [single]($s * 0.92); $hh = [single]($s * 0.84)
    $g.FillEllipse($white, [single]($cx - $hw / 2), [single]($cy - $hh / 2 + $s * 0.03), $hw, $hh)

    # Augen-Patches (schwarz, leicht gekippt)
    $pw = [single]($s * 0.235); $ph = [single]($s * 0.30)
    foreach ($side in @(-1, 1)) {
        $px = [single]($cx + $side * $s * 0.20)
        $py = [single]($cy - $s * 0.025)
        $g.TranslateTransform($px, $py)
        $g.RotateTransform([single]($side * -20))
        $g.FillEllipse($black, [single](-$pw / 2), [single](-$ph / 2), $pw, $ph)
        $g.ResetTransform()
    }

    # Augen (Weiss + Pupille + Glanzpunkt im Patch)
    $eyeR = [single]($s * 0.060)
    $pupR = [single]($s * 0.034)
    $glR  = [single]($s * 0.013)
    foreach ($side in @(-1, 1)) {
        $ex = [single]($cx + $side * $s * 0.20)
        $ey = [single]($cy - $s * 0.035)
        $g.FillEllipse($white, [single]($ex - $eyeR), [single]($ey - $eyeR), [single]($eyeR * 2), [single]($eyeR * 2))
        $g.FillEllipse($black, [single]($ex - $pupR), [single]($ey - $pupR + $s * 0.006), [single]($pupR * 2), [single]($pupR * 2))
        $g.FillEllipse($white, [single]($ex - $glR * 1.7), [single]($ey - $glR * 2.1), [single]($glR * 2), [single]($glR * 2))
    }

    # Nase
    $nw = [single]($s * 0.15); $nh = [single]($s * 0.095)
    $ny = [single]($cy + $s * 0.16)
    $g.FillEllipse($black, [single]($cx - $nw / 2), $ny, $nw, $nh)

    # Maul: kurzer senkrechter Strich + zwei Bogen ("w"-Form)
    $topY = [single]($ny + $nh)
    $g.DrawLine($pen, [single]$cx, $topY, [single]$cx, [single]($topY + $s * 0.04))
    $aw = [single]($s * 0.125); $ah = [single]($s * 0.09)
    $ay = [single]($topY + $s * 0.028)
    $g.DrawArc($pen, [single]($cx - $aw), $ay, $aw, $ah, 15, 150)
    $g.DrawArc($pen, [single]$cx, $ay, $aw, $ah, 15, 150)

    $pen.Dispose(); $black.Dispose(); $white.Dispose()
}

# ---- App-Icons ----
$icons = [ordered]@{
    'mipmap-mdpi'    = 48
    'mipmap-hdpi'    = 72
    'mipmap-xhdpi'   = 96
    'mipmap-xxhdpi'  = 144
    'mipmap-xxxhdpi' = 192
}
foreach ($k in $icons.Keys) {
    $size = $icons[$k]
    $dir  = Join-Path $res $k
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $file = Join-Path $dir 'ic_launcher.png'
    if ((Test-Path $file) -and -not $Force) { continue }

    $bmp = New-Object System.Drawing.Bitmap($size, $size)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias

    $path = New-RoundedPath $size $size ([int]($size * 0.22))
    $g.SetClip($path)
    $rect  = New-Object System.Drawing.Rectangle(0, 0, $size, $size)
    $brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
        $rect,
        [System.Drawing.Color]::FromArgb(255, 26, 34, 58),
        [System.Drawing.Color]::FromArgb(255, 9, 11, 20),
        [System.Drawing.Drawing2D.LinearGradientMode]::ForwardDiagonal)
    $g.FillRectangle($brush, $rect)

    Draw-PandaHead $g ($size * 0.5) ($size * 0.52) ($size * 0.60)

    $g.Dispose(); $brush.Dispose(); $path.Dispose()
    $bmp.Save($file, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    Write-Host "icon geschrieben: $file"
}

# ---- Fire-TV-Banner (320x180) ----
$bw = 320; $bh = 180
$bannerDir = Join-Path $res 'drawable'
New-Item -ItemType Directory -Force -Path $bannerDir | Out-Null
$bannerFile = Join-Path $bannerDir 'tv_banner.png'
if ((Test-Path $bannerFile) -and -not $Force) {
    Write-Host "banner existiert bereits (ueberspringen, -Force forciert): $bannerFile"
} else {
    $bmp = New-Object System.Drawing.Bitmap($bw, $bh)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAlias

    $rect  = New-Object System.Drawing.Rectangle(0, 0, $bw, $bh)
    $brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
        $rect,
        [System.Drawing.Color]::FromArgb(255, 26, 34, 58),
        [System.Drawing.Color]::FromArgb(255, 9, 11, 20),
        [System.Drawing.Drawing2D.LinearGradientMode]::ForwardDiagonal)
    $g.FillRectangle($brush, $rect)

    # dezenters Akzentbalken unten
    $accent = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(255, 229, 9, 20))
    $g.FillRectangle($accent, 0, ($bh - 6), $bw, 6)
    $accent.Dispose()

    Draw-PandaHead $g 82 88 105

    $font  = New-Object System.Drawing.Font('Segoe UI', 30, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
    $font2 = New-Object System.Drawing.Font('Segoe UI', 13, [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
    $white = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::White)
    $gray  = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(255, 160, 168, 184))
    $g.DrawString('SerienStream', $font, $white, 152, 50)
    $g.DrawString('ohne Werbung - fuer Fire TV', $font2, $gray, 154, 96)
    $white.Dispose(); $gray.Dispose(); $font.Dispose(); $font2.Dispose()

    $g.Dispose(); $brush.Dispose()
    $bmp.Save($bannerFile, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    Write-Host "banner geschrieben: $bannerFile"
}