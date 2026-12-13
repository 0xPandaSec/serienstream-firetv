# Buildt die SerienStream Fire-TV-APK OHNE Gradle (reine Android-SDK-Toolchain).
#
# Voraussetzung:
#   - JDK (javac, keytool) im PATH
#   - Android SDK mit:  platform-tools, platforms;android-34, build-tools;34.0.0
#     (Standardort: %LOCALAPPDATA%\Android\Sdk, oder ANDROID_HOME setzen)
#
# Aufruf:
#   powershell -ExecutionPolicy Bypass -File build.ps1
#
# Ergebnis: build\SerienStream-firetv.apk  (signiert mit debug.keystore aus dem Projekt)

param(
    [string]$SdkPath = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" })
)

$ErrorActionPreference = 'Stop'
$root    = $PSScriptRoot
$build   = Join-Path $root 'build'
$gen     = Join-Path $build 'gen'
$classes = Join-Path $build 'classes'
$dex     = Join-Path $build 'dex'
$btName  = '34.0.0'
$bt      = Join-Path $SdkPath "build-tools\$btName"
$platformJar = Join-Path $SdkPath 'platforms\android-34\android.jar'

function Assert-Cond($cond, $msg) { if (-not $cond) { throw $msg } }

Assert-Cond (Test-Path $bt)            "Build-Tools $btName nicht gefunden ($bt). Schritt: sdkmanager `"build-tools;$btName`""
Assert-Cond (Test-Path $platformJar)   "Platform android-34 nicht gefunden ($platformJar). Schritt: sdkmanager `"platforms;android-34`""

$javaCmd = Get-Command javac -ErrorAction SilentlyContinue
Assert-Cond ($null -ne $javaCmd) "javac nicht gefunden – JDK muss installiert sein."
$jdkBin   = Split-Path $javaCmd.Source
$keytool  = Join-Path $jdkBin 'keytool.exe'

$aapt2    = Join-Path $bt 'aapt2.exe'
$zipalign = Join-Path $bt 'zipalign.exe'
$d8bat    = Join-Path $bt 'd8.bat'
$apsigner = Join-Path $bt 'apksigner.bat'
$d8jar    = Join-Path $bt 'lib\d8.jar'
$apsjar   = Join-Path $bt 'lib\apksigner.jar'

# --- 0) Icons/Banner erzeugen (falls nicht vorhanden) ---
& (Join-Path $root 'make-icons.ps1')
Assert-Cond (Test-Path (Join-Path $root 'app\res\mipmap-mdpi\ic_launcher.png')) 'Icon-Erzeugung fehlgeschlagen'
Assert-Cond (Test-Path (Join-Path $root 'app\res\drawable\tv_banner.png'))      'Banner-Erzeugung fehlgeschlagen'

# --- Build-Verzeichnis frisch machen ---
if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force -Path $build, $gen, $classes, $dex | Out-Null

# --- 1) Ressourcen kompilieren ---
$resZip = Join-Path $build 'res.zip'
& $aapt2 compile --dir (Join-Path $root 'app\res') -o $resZip
Assert-Cond ($LASTEXITCODE -eq 0) 'aapt2 compile fehlgeschlagen'

# --- 2) Linken (Manifest + Ressourcen -> base.apk, R.java erzeugen) ---
$baseApk = Join-Path $build 'base.apk'
& $aapt2 link -o $baseApk -I $platformJar --manifest (Join-Path $root 'app\AndroidManifest.xml') --java $gen $resZip
Assert-Cond ($LASTEXITCODE -eq 0) 'aapt2 link fehlgeschlagen'

# --- 3) Java kompilieren ---
$sources = @()
$sources += (Get-ChildItem -Recurse -Filter *.java (Join-Path $root 'app\src')).FullName
$sources += (Get-ChildItem -Recurse -Filter *.java $gen).FullName
Assert-Cond ($sources.Count -gt 0) 'Keine Java-Quellen gefunden'
& javac -source 8 -target 8 -encoding UTF-8 -bootclasspath $platformJar -d $classes $sources '-Xlint:-options'
Assert-Cond ($LASTEXITCODE -eq 0) 'javac fehlgeschlagen'

# --- 4) DEXen ---
# Hinweis: Das d8 aus build-tools 34.0.0 (R8 8.2.2-dev) crascht unter JDK 21 mit
# internem NPE ("String.length() because <parameter1> is null"). Deshalb wird ein
# aktuelles R8-Jar von Google Maven verwendet (einmalig gecacht in %LOCALAPPDATA%).
$classFiles = (Get-ChildItem -Recurse -Filter *.class $classes).FullName
Assert-Cond ($classFiles.Count -gt 0) 'Keine .class-Dateien erzeugt'

$javaExe = Join-Path $jdkBin 'java.exe'
$r8Dir   = Join-Path $env:LOCALAPPDATA 'android-tools\r8'
$r8Jar   = Join-Path $r8Dir 'r8-9.6.1.jar'
if (-not ((Test-Path $r8Jar) -and ((Get-Item $r8Jar).Length -gt 1MB))) {
    New-Item -ItemType Directory -Force -Path $r8Dir | Out-Null
    Write-Host 'Lade R8 (com.android.tools:r8:9.6.1) von Google Maven...'
    curl.exe -sL --retry 2 -o $r8Jar 'https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.6.1/r8-9.6.1.jar'
}

if ((Test-Path $r8Jar) -and ((Get-Item $r8Jar).Length -gt 1MB)) {
    & $javaExe -cp $r8Jar com.android.tools.r8.D8 --release --min-api 21 --lib $platformJar --output $dex $classFiles
    Assert-Cond ($LASTEXITCODE -eq 0) 'R8/d8 (9.6.1) fehlgeschlagen'
} else {
    Write-Host 'WARNUNG: R8-Jar nicht verfügbar – Fallback auf SDK-d8 (unter JDK 21 bekanntermaßen defekt).'
    if (Test-Path $d8bat) {
        & $d8bat --release --min-api 21 --lib $platformJar --output $dex $classFiles
    } else {
        Assert-Cond (Test-Path $d8jar) 'weder R8-Jar noch SDK-d8 gefunden'
        & $javaExe -cp $d8jar com.android.tools.r8.D8 --release --min-api 21 --lib $platformJar --output $dex $classFiles
    }
    Assert-Cond ($LASTEXITCODE -eq 0) 'd8 fehlgeschlagen'
}
$dexFile = Join-Path $dex 'classes.dex'
Assert-Cond (Test-Path $dexFile) 'classes.dex fehlt nach d8'

# --- 5) classes.dex ins APK legen (stored/ungecompressiert, wie es Android will) ---
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($baseApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    $entry = $zip.CreateEntry('classes.dex', [System.IO.Compression.CompressionLevel]::NoCompression)
    $es = $entry.Open()
    $fs = [System.IO.File]::OpenRead($dexFile)
    try { $fs.CopyTo($es) } finally { $fs.Dispose(); $es.Dispose() }
} finally { $zip.Dispose() }

# --- 6) zipalign ---
$aligned = Join-Path $build 'aligned.apk'
& $zipalign -f 4 $baseApk $aligned
Assert-Cond ($LASTEXITCODE -eq 0) 'zipalign fehlgeschlagen'

# --- 7) Keystore (einmalig; muss im Projekt bleiben, damit Updates dieselbe Signatur haben) ---
$ks = Join-Path $root 'debug.keystore'
if (-not (Test-Path $ks)) {
    & $keytool -genkeypair -keystore $ks -storepass android -keypass android `
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
        -dname 'CN=SerienStream Dev, OU=Private, O=Private, L=Internet, C=DE'
    Assert-Cond ($LASTEXITCODE -eq 0) 'keytool fehlgeschlagen'
    Write-Host 'Neuer Signatur-Keystore erzeugt: debug.keystore (sicher backuppen!)'
}

# --- 8) Signieren ---
$final = Join-Path $build 'SerienStream-firetv.apk'
if (Test-Path $apsigner) {
    & $apsigner sign --ks $ks --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out $final $aligned
} else {
    Assert-Cond (Test-Path $apsjar) 'apksigner nicht gefunden'
    & java -cp $apsjar com.android.apksigner.ApkSignerTool sign --ks $ks --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out $final $aligned
}
Assert-Cond ($LASTEXITCODE -eq 0) 'apksigner fehlgeschlagen'

# --- Verifizieren ---
if (Test-Path $apsigner) {
    & $apsigner verify $final
    Assert-Cond ($LASTEXITCODE -eq 0) 'apksigner verify fehlgeschlagen'
    Write-Host 'Signatur verifiziert.'
}

Write-Host ''
Write-Host ('FERTIG: ' + $final)
Write-Host ('Groesse: ' + [math]::Round((Get-Item $final).Length / 1KB) + ' KB')
Write-Host 'Installieren: install-apk.ps1 (ADB) oder via Downloader-App auf dem Fire TV.'
exit 0