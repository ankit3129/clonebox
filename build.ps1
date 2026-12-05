# Builds CloneBox with the Android SDK command-line tools.
#
# No Gradle, no AndroidX, no downloads at build time. You need:
#   * a JDK 17 (or newer) with javac
#   * Android SDK build-tools 30+ and a platform (android-34 preferred)
#
# Examples:
#   .\build.ps1
#   .\build.ps1 -SdkRoot "C:\Android\Sdk" -JdkRoot "C:\Program Files\Java\jdk-17"
#   .\build.ps1 -Keystore .\my-release.jks -StorePass secret -KeyAlias clonebox -KeyPass secret

param(
    [string]$SdkRoot = $env:ANDROID_SDK_ROOT,
    [string]$JdkRoot = $env:JAVA_HOME,
    [string]$Keystore = "",
    [string]$StorePass = "android",
    [string]$KeyAlias = "clonebox",
    [string]$KeyPass = "android",
    [string]$VersionName = "1.0.0",
    [int]$VersionCode = 1
)

$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$app = Join-Path $root "app\src\main"
$out = Join-Path $root "build"

function Fail($message) {
    Write-Host ""
    Write-Host "  build failed: $message" -ForegroundColor Red
    Write-Host ""
    exit 1
}

# ---------------------------------------------------------------- locate SDK
if (-not $SdkRoot) {
    $candidates = @(
        (Join-Path $env:LOCALAPPDATA "Android\Sdk"),
        "C:\Android\Sdk",
        (Join-Path $env:LOCALAPPDATA "Temp\opencode\sdk")
    )
    foreach ($candidate in $candidates) {
        if (Test-Path (Join-Path $candidate "platforms")) {
            $SdkRoot = $candidate
            break
        }
    }
}
if (-not $SdkRoot -or -not (Test-Path $SdkRoot)) {
    Fail "Android SDK not found. Install it with Android Studio, then pass -SdkRoot."
}

$buildTools = Get-ChildItem (Join-Path $SdkRoot "build-tools") -Directory -ErrorAction SilentlyContinue |
    Sort-Object { [int]($_.Name.Split('.')[0]) } -Descending |
    Where-Object { Test-Path (Join-Path $_.FullName "aapt2.exe") } |
    Select-Object -First 1
if (-not $buildTools) {
    Fail "No Android build-tools found under $SdkRoot\build-tools."
}

$platforms = Get-ChildItem (Join-Path $SdkRoot "platforms") -Directory -ErrorAction SilentlyContinue |
    Sort-Object Name -Descending
$platform = $platforms | Where-Object { $_.Name -eq "android-34" } | Select-Object -First 1
if (-not $platform) { $platform = $platforms | Select-Object -First 1 }
if (-not $platform) {
    Fail "No Android platform found under $SdkRoot\platforms."
}

$androidJar = Join-Path $platform.FullName "android.jar"
# android.jar has no java.lang.invoke.LambdaMetafactory, so lambdas will not
# compile against it alone. Build-tools ships the missing stubs here.
$lambdaStubs = Join-Path $buildTools.FullName "core-lambda-stubs.jar"
$aapt2 = Join-Path $buildTools.FullName "aapt2.exe"
$d8 = Join-Path $buildTools.FullName "d8.bat"
$zipalign = Join-Path $buildTools.FullName "zipalign.exe"
$apksigner = Join-Path $buildTools.FullName "apksigner.bat"

# ---------------------------------------------------------------- locate JDK
if (-not $JdkRoot -or -not (Test-Path (Join-Path $JdkRoot "bin\javac.exe"))) {
    $fromPath = Get-Command javac.exe -ErrorAction SilentlyContinue
    if ($fromPath) {
        $JdkRoot = Split-Path (Split-Path $fromPath.Source -Parent) -Parent
    }
}
if (-not $JdkRoot -or -not (Test-Path (Join-Path $JdkRoot "bin\javac.exe"))) {
    Fail "A JDK (not just a JRE) is required. Pass -JdkRoot or set JAVA_HOME."
}
$env:JAVA_HOME = $JdkRoot
$env:PATH = (Join-Path $JdkRoot "bin") + ";" + $env:PATH
$javac = Join-Path $JdkRoot "bin\javac.exe"
$keytool = Join-Path $JdkRoot "bin\keytool.exe"

Write-Host ""
Write-Host "  clonebox" -ForegroundColor Green
Write-Host "  sdk        $SdkRoot"
Write-Host "  build-tools $($buildTools.Name)"
Write-Host "  platform    $($platform.Name)"
Write-Host "  jdk         $JdkRoot"
Write-Host ""

# ---------------------------------------------------------------- prepare
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory -Force -Path $out | Out-Null
$classes = Join-Path $out "classes"
$gen = Join-Path $out "gen"
$dex = Join-Path $out "dex"
New-Item -ItemType Directory -Force -Path $classes, $gen, $dex | Out-Null

# ---------------------------------------------------------------- resources
Write-Host "  [1/6] resources"
$compiled = Join-Path $out "resources.zip"
& $aapt2 compile --dir (Join-Path $app "res") -o $compiled
if ($LASTEXITCODE -ne 0) { Fail "aapt2 compile failed" }

$baseApk = Join-Path $out "base.apk"
& $aapt2 link `
    -o $baseApk `
    -I $androidJar `
    --manifest (Join-Path $app "AndroidManifest.xml") `
    --java $gen `
    --min-sdk-version 28 `
    --target-sdk-version 34 `
    --version-code $VersionCode `
    --version-name $VersionName `
    --auto-add-overlay `
    $compiled
if ($LASTEXITCODE -ne 0) { Fail "aapt2 link failed" }

# ---------------------------------------------------------------- java
Write-Host "  [2/6] java"
$sources = Get-ChildItem (Join-Path $app "java"), $gen -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
& $javac -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options `
    -bootclasspath "$androidJar;$lambdaStubs" -d $classes $sources
if ($LASTEXITCODE -ne 0) { Fail "javac failed" }

# ---------------------------------------------------------------- dex
Write-Host "  [3/6] dex"
$classFiles = Get-ChildItem $classes -Recurse -Filter *.class |
    ForEach-Object { $_.FullName }
& $d8 --release --lib $androidJar --min-api 28 --output $dex $classFiles
if ($LASTEXITCODE -ne 0) { Fail "d8 failed" }

# ---------------------------------------------------------------- package
Write-Host "  [4/6] package"
$unsigned = Join-Path $out "unsigned.apk"
Copy-Item $baseApk $unsigned
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($unsigned, "Update")
$entry = $zip.GetEntry("classes.dex")
if ($entry) { $entry.Delete() }
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
    $zip, (Join-Path $dex "classes.dex"), "classes.dex") | Out-Null
$zip.Dispose()

$aligned = Join-Path $out "aligned.apk"
& $zipalign -f -p 4 $unsigned $aligned
if ($LASTEXITCODE -ne 0) { Fail "zipalign failed" }

# ---------------------------------------------------------------- sign
Write-Host "  [5/6] sign"
if (-not $Keystore) {
    $Keystore = Join-Path $root ".keystore\clonebox.jks"
    if (-not (Test-Path $Keystore)) {
        New-Item -ItemType Directory -Force -Path (Split-Path $Keystore) | Out-Null
        & $keytool -genkeypair -keystore $Keystore -storepass $StorePass -keypass $KeyPass `
            -alias $KeyAlias -keyalg RSA -keysize 2048 -validity 10000 -noprompt `
            -dname "CN=CloneBox, O=CloneBox, C=US"
        if ($LASTEXITCODE -ne 0) { Fail "keytool failed" }
    }
}

$finalApk = Join-Path $out "CloneBox-$VersionName.apk"
& $apksigner sign --ks $Keystore --ks-pass "pass:$StorePass" --key-pass "pass:$KeyPass" `
    --ks-key-alias $KeyAlias --v1-signing-enabled true --v2-signing-enabled true `
    --out $finalApk $aligned
if ($LASTEXITCODE -ne 0) { Fail "apksigner failed" }

# ---------------------------------------------------------------- verify
Write-Host "  [6/6] verify"
$verifyOutput = & $apksigner verify --verbose --print-certs $finalApk 2>&1
$verifyCode = $LASTEXITCODE
$verifyOutput | ForEach-Object { Write-Host "    $_" }
if ($verifyCode -ne 0) { Fail "apksigner verify failed" }

Write-Host ""
Write-Host "  built $finalApk" -ForegroundColor Green
Write-Host ""
exit 0
