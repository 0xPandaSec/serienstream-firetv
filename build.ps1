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
$assetsDir = Join-Path $root 'app\assets'
$aaptLinkArgs = @('link', '-o', $baseApk, '-I', $platformJar, '--manifest', (Join-Path $root 'app\AndroidManifest.xml'), '--java', $gen, $resZip)
if (Test-Path $assetsDir) { $aaptLinkArgs += @('-A', $assetsDir) }
& $aapt2 @aaptLinkArgs
Assert-Cond ($LASTEXITCODE -eq 0) 'aapt2 link fehlgeschlagen'

# --- 3) Java kompilieren (Media3-Jars im Klassenpfad) ---
$sources = @()
$sources += (Get-ChildItem -Recurse -Filter *.java (Join-Path $root 'app\src')).FullName
$sources += (Get-ChildItem -Recurse -Filter *.java $gen).FullName
Assert-Cond ($sources.Count -gt 0) 'Keine Java-Quellen gefunden'
$libDir = Join-Path $root 'libs'
$libArgs = @()
if (Test-Path $libDir) { $libArgs = @('-cp', "$libDir\*") }
& javac -source 8 -target 8 -encoding UTF-8 -bootclasspath $platformJar @libArgs -d $classes $sources '-Xlint:-options'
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

# Media3-Jars direkt an d8 uebergeben (d8 dexed sie mit; bei >64K Methoden
# erzeugt er automatisch classes2.dex — ab API 21 nativ supportet).
$d8Inputs = @($classFiles)
if (Test-Path $libDir) { $d8Inputs += (Get-ChildItem -Filter *.jar $libDir).FullName }

if ((Test-Path $r8Jar) -and ((Get-Item $r8Jar).Length -gt 1MB)) {
    & $javaExe -cp $r8Jar com.android.tools.r8.D8 --release --min-api 21 --lib $platformJar --output $dex @d8Inputs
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

# --- 5) APK-Zip normalisieren + classes.dex als STORED-Eintrag anhaengen ---
# Zwei Probleme, die .NET unter Windows nicht loest:
#   a) aapt2 schreibt Asset-Namen mit '\' statt '/' -> AssetManager findet sie nicht
#   b) .NET Framework 4.x deflateed trotz CompressionLevel.NoCompression
# Deshalb macht das ein kleines Java-Tool (tools\FixApkZip.java, JDK ist immer da).
$toolsSrc = Join-Path $root 'tools'
$toolsOut = Join-Path $build 'toolsrc'
New-Item -ItemType Directory -Force -Path $toolsOut | Out-Null
$fixClass = Join-Path $toolsOut 'FixApkZip.class'
if (-not (Test-Path $fixClass)) {
    & javac -d $toolsOut (Join-Path $toolsSrc 'FixApkZip.java')
    Assert-Cond ($LASTEXITCODE -eq 0) 'javac (FixApkZip) fehlgeschlagen'
}
$baseFixed = Join-Path $build 'base-fixed.apk'
if (Test-Path $baseFixed) { Remove-Item $baseFixed -Force }
& $javaExe -cp $toolsOut FixApkZip $baseApk $baseFixed --dexdir $dex
Assert-Cond ($LASTEXITCODE -eq 0) 'FixApkZip fehlgeschlagen'

# --- 6) zipalign ---
$aligned = Join-Path $build 'aligned.apk'
& $zipalign -f 4 $baseFixed $aligned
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