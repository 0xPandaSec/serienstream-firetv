# Entfernt srcset/sizes aus dem Klon, damit die Bilder auf das (Jetzt korrigierte) src-Fallback fallen.
$ErrorActionPreference = 'Stop'
$idx = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\vorschau\clone\index.html"
$html = Get-Content $idx -Raw

$c1 = ([regex]::Matches($html, 'srcset=')).Count
$html = [regex]::Replace($html, '\s+srcset="[^"]*"', '')
$html = [regex]::Replace($html, "\s+srcset='[^']*'", '')
$html = [regex]::Replace($html, '\s+sizes="[^"]*"', '')

Set-Content -Path $idx -Value $html -Encoding UTF8
$c2 = ([regex]::Matches($html, 'srcset=')).Count
$c3 = ([regex]::Matches($html, '\?format=')).Count
Write-Host "srcset-Attrs vorher: $c1  nachher: $c2"
Write-Host "Restliche ?format=-Refs in HTML: $c3"