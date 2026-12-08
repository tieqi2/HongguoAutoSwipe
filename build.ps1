$ErrorActionPreference = 'Stop'

$projDir = Split-Path -Parent $MyInvocation.MyCommand.Path

# Resolve JDK and Android SDK from environment variables or local toolchain fallback
$defaultToolchain = Join-Path (Split-Path -Parent $projDir) ".android-toolchain"
$jdk = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { Join-Path $defaultToolchain "jdk" }
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $defaultToolchain "sdk" }

$bt = Join-Path $sdk "build-tools\34.0.0"
$androidJar = Join-Path $sdk "platforms\android-34\android.jar"

if (-not (Test-Path (Join-Path $jdk "bin\javac.exe"))) {
    throw "JDK not found at '$jdk'. Please set JAVA_HOME to a valid JDK 17+ directory."
}
if (-not (Test-Path $androidJar)) {
    throw "android.jar not found at '$androidJar'. Please set ANDROID_HOME with platforms;android-34 and build-tools;34.0.0 installed."
}

$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$bt;$env:PATH"

$buildDir = Join-Path $projDir "build"
if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force -Path "$buildDir\res_compiled", "$buildDir\gen", "$buildDir\classes", "$buildDir\dex", "$projDir\dist" | Out-Null

Write-Host "[1/6] Compiling resources with aapt2..."
& "$bt\aapt2.exe" compile --dir "$projDir\res" -o "$buildDir\res_compiled\resources.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[2/6] Linking resources and manifest..."
& "$bt\aapt2.exe" link `
    -I $androidJar `
    --manifest "$projDir\AndroidManifest.xml" `
    --java "$buildDir\gen" `
    -o "$buildDir\unaligned.apk" `
    "$buildDir\res_compiled\resources.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[3/6] Compiling Java sources..."
$javaFiles = @(Get-ChildItem -Recurse -Path "$projDir\src", "$buildDir\gen" -Filter "*.java" | ForEach-Object { $_.FullName })
& "$jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -classpath $androidJar -d "$buildDir\classes" $javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[4/6] Converting bytecode to DEX with d8..."
$classFiles = @(Get-ChildItem -Recurse -Path "$buildDir\classes" -Filter "*.class" | ForEach-Object { $_.FullName })
& "$bt\d8.bat" --min-api 26 --lib $androidJar --output "$buildDir\dex" $classFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[5/6] Packaging classes.dex and aligning APK..."
Push-Location "$buildDir\dex"
& "$jdk\bin\jar.exe" -uf "$buildDir\unaligned.apk" classes.dex
if ($LASTEXITCODE -ne 0) { Pop-Location; throw "jar update failed" }
Pop-Location

& "$bt\zipalign.exe" -p -f 4 "$buildDir\unaligned.apk" "$buildDir\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "[6/6] Signing APK..."
$keystore = if ($env:KEYSTORE_PATH) { $env:KEYSTORE_PATH } else { Join-Path $projDir "local-debug.jks" }
$ksPass = if ($env:KEYSTORE_PASS) { $env:KEYSTORE_PASS } else { "android123456" }
$ksAlias = if ($env:KEY_ALIAS) { $env:KEY_ALIAS } else { "hongguo" }

if (-not (Test-Path $keystore)) {
    Write-Host "Generating local signing keystore at $keystore ..."
    & "$jdk\bin\keytool.exe" -genkeypair -v `
        -keystore $keystore `
        -storepass $ksPass `
        -keypass $ksPass `
        -alias $ksAlias `
        -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=HongguoAutoSwipe, OU=Dev, O=HongguoAutoSwipe, L=Beijing, ST=Beijing, C=CN"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

$outApk = Join-Path $projDir "dist\HongguoAutoSwipe_v2.2.1.apk"
& "$bt\apksigner.bat" sign `
    --ks $keystore `
    --ks-key-alias $ksAlias `
    --ks-pass "pass:$ksPass" `
    --key-pass "pass:$ksPass" `
    --out $outApk `
    "$buildDir\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

Write-Host "Verifying APK signature..."
& "$bt\apksigner.bat" verify --verbose $outApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

$sizeKb = [math]::Round((Get-Item $outApk).Length / 1KB, 1)
Write-Host "BUILD_SUCCESS: $outApk ($sizeKb KB)"
