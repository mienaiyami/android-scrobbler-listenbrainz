# Downloads a portable JDK 17 and the Android command-line SDK into .toolchain,
# then runs unit tests and assembleDebug. Nothing is installed system-wide.
$ErrorActionPreference = "Stop"
$repo = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$tool = Join-Path $repo ".toolchain"
$jdkHome = Join-Path $tool "jdk"
$sdk = Join-Path $tool "sdk"
$gradleHome = Join-Path $tool "gradle"
New-Item -ItemType Directory -Force -Path $tool | Out-Null

function Expand-Zip($zipPath, $destination) {
    if (Test-Path $destination) {
        Remove-Item $destination -Recurse -Force
    }
    New-Item -ItemType Directory -Force -Path $destination | Out-Null
    tar -xf $zipPath -C $destination
    if ($LASTEXITCODE -ne 0) {
        throw "tar failed to expand $zipPath"
    }
}

$javaExe = Join-Path $jdkHome "bin\java.exe"
if (-not (Test-Path $javaExe)) {
    Write-Output "Downloading Temurin JDK 17"
    $jdkZip = Join-Path $tool "jdk.zip"
    & curl.exe -fsSL -o $jdkZip "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk"
    if ($LASTEXITCODE -ne 0) { throw "JDK download failed" }
    $stage = Join-Path $tool "jdk-stage"
    Expand-Zip $jdkZip $stage
    $extracted = Get-ChildItem $stage -Directory | Select-Object -First 1
    if ($null -eq $extracted) { throw "JDK archive had no top-level directory" }
    if (Test-Path $jdkHome) { Remove-Item $jdkHome -Recurse -Force }
    Move-Item $extracted.FullName $jdkHome
    Remove-Item $stage -Recurse -Force
    Remove-Item $jdkZip -Force
}

$sdkmanager = Join-Path $sdk "cmdline-tools\latest\bin\sdkmanager.bat"
if (-not (Test-Path $sdkmanager)) {
    Write-Output "Downloading Android command-line tools"
    $toolsZip = Join-Path $tool "cmdline-tools.zip"
    & curl.exe -fsSL -o $toolsZip "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip"
    if ($LASTEXITCODE -ne 0) { throw "Android command-line tools download failed" }
    $stage = Join-Path $tool "cmdline-stage"
    Expand-Zip $toolsZip $stage
    $latestParent = Join-Path $sdk "cmdline-tools"
    New-Item -ItemType Directory -Force -Path $latestParent | Out-Null
    $latest = Join-Path $latestParent "latest"
    if (Test-Path $latest) { Remove-Item $latest -Recurse -Force }
    Move-Item (Join-Path $stage "cmdline-tools") $latest
    Remove-Item $stage -Recurse -Force
    Remove-Item $toolsZip -Force
}

$env:JAVA_HOME = $jdkHome
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:GRADLE_USER_HOME = $gradleHome
$env:PATH = "$(Join-Path $jdkHome "bin");$env:PATH"

$licenses = Join-Path $sdk "licenses"
New-Item -ItemType Directory -Force -Path $licenses | Out-Null
# Hash of the standard Android SDK license, so sdkmanager does not prompt.
Set-Content -Path (Join-Path $licenses "android-sdk-license") -Value "24333f8a63b6825ea9c5514f83c2829b004d1fee" -Encoding ascii

Write-Output "Installing Android platform 34 and build-tools"
& $sdkmanager --sdk_root=$sdk "platforms;android-34" "build-tools;34.0.0"
if ($LASTEXITCODE -ne 0) { throw "sdkmanager failed with exit $LASTEXITCODE" }

$sdkDir = $sdk -replace '\\', '/'
Set-Content -Path (Join-Path $repo "local.properties") -Value "sdk.dir=$sdkDir" -Encoding ascii

$gradleDist = Join-Path $tool "gradle-8.2"
$gradleBat = Join-Path $gradleDist "bin\gradle.bat"
if (-not (Test-Path $gradleBat)) {
    Write-Output "Downloading Gradle 8.2"
    $gradleZip = Join-Path $tool "gradle-8.2-bin.zip"
    & curl.exe -fL --retry 5 --retry-all-errors --connect-timeout 60 --max-time 900 -o $gradleZip "https://services.gradle.org/distributions/gradle-8.2-bin.zip"
    if ($LASTEXITCODE -ne 0) { throw "Gradle download failed" }
    $stage = Join-Path $tool "gradle-stage"
    Expand-Zip $gradleZip $stage
    if (Test-Path $gradleDist) { Remove-Item $gradleDist -Recurse -Force }
    Move-Item (Join-Path $stage "gradle-8.2") $gradleDist
    Remove-Item $stage -Recurse -Force
    Remove-Item $gradleZip -Force
}
if (-not (Test-Path $gradleBat)) { throw "Gradle binary was not found after extract" }

Write-Output "Running unit tests and assembleDebug"
& $gradleBat --no-daemon test assembleDebug
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Output "APK: $(Join-Path $repo "app\build\outputs\apk\debug\app-debug.apk")"
