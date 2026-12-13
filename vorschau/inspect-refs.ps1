# Untersucht, wo restliche srcset-/format-Refs stecken.
$ErrorActionPreference = 'Stop'
$idx = "C:\Users\ipadi\Documents\Default Project\serienstream-firetv\vorschau\clone\index.html"
$html = Get-Content $idx -Raw

Write-Host '=== srcset-Varianten zaehlen ==='
Write-Host ('srcset=" (Attr dbl): ' + ([regex]::Matches($html, 'srcset="')).Count)
Write-Host ("srcset=' (Attr sgl): " + ([regex]::Matches($html, "srcset='")).Count)
Write-Host ('srcset= total:       ' + ([regex]::Matches($html, 'srcset=')).Count)

Write-Host '=== Kontext der ersten 5 nicht-Attribut-srcset ==='
$n = 0
foreach ($m in [regex]::Matches($html, '.{60}srcset=.{60}')) {
    $v = $m.Value -replace "`r`n|`n|`t", ' '
    if ($v -notmatch 'srcset="[^ ]' ) {
        Write-Host ('  > ' + $v)
        $n++
        if ($n -ge 5) { break }
    }
}

Write-Host '=== ?format= in echten src-Attributen? ==='
$inSrc = [regex]::Matches($html, 'src="[^"]*\?format=[^"]*"')
Write-Host ('src="-Attributen mit ?format=: ' + $inSrc.Count)
$inSrc | Select-Object -First 3 | ForEach-Object { Write-Host ('  ! ' + ($_.Value.Substring(0, [Math]::Min(120, $_.Value.Length)))) }

Write-Host '=== ?format= Kontext (erste 6, gekuerzt) ==='
$n2 = 0
foreach ($m in [regex]::Matches($html, '.{50}\?format=\w+.{30}')) {
    $v = $m.Value -replace "`r`n|`n|`t", ' '
    Write-Host ('  > ' + $v)
    $n2++
    if ($n2 -ge 6) { break }
}