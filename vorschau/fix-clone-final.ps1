# Finaler Klon-Fix:
# 1) Alle <source>-Elemente loeschen (avif/webp-Varianten existieren nicht lokal)
# 2) srcset/sizes nur in <img>-Tags entfernen (JS-Strings bleiben unangetastet)
# 3) Root-relative Asset-Refs (/media/...) relative machen (/media -> media)
#    => im Vorschau-Origin zeigt /media sonst nach vorschau/ statt vorschau/clone/
$ErrorActionPreference = 'Stop'
$idx = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\vorschau\clone\index.html"
$html = Get-Content $idx -Raw

$sBefore = ([regex]::Matches($html, '<source\b')).Count
$html = [regex]::Replace($html, '<source\b[^>]*>', '')
$ssBefore = ([regex]::Matches($html, 'srcset=')).Count
$html = [regex]::Replace($html, '<img[^>]*>', {
    param($m)
    $t = $m.Value
    $t = [regex]::Replace($t, '\s+srcset="[^"]*"', '')
    $t = [regex]::Replace($t, "\s+srcset='[^']*'", '')
    $t = [regex]::Replace($t, '\s+sizes="[^"]*"', '')
    return $t
})
$ssAfter = ([regex]::Matches($html, 'srcset=')).Count

$lrBefore = ([regex]::Matches($html, '(src|href|data-src)="/(?:media|build|assets|covers|images|img|favicon|icons)/')).Count
$html = [regex]::Replace($html, '(src|href|data-src)="/(media|build|assets|covers|images|img|favicon|icons)/', '$1="$2/')
$urlFixed = 0
foreach ($q in @('url(/media/', "url('/media/", 'url("/media/')) {
    $c = ([regex]::Matches($html, [regex]::Escape($q))).Count
    $html = $html.Replace($q, $q.Replace('/media/', 'media/'))
    $urlFixed += $c
}

Set-Content -Path $idx -Value $html -Encoding UTF8
Write-Host "source-Elemente entfernt: $sBefore"
Write-Host "srcset: $ssBefore -> $ssAfter (Rest = JS-Strings, egal fuer statische Refs)"
Write-Host "root-relative Asset-Refs fixiert: $lrBefore"
Write-Host "inline url(/media/) gefixt: $urlFixed"