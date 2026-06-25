param(
    [string]$AndroidRoot = "D:\Android",
    [string]$CmdlineToolsUrl = "https://dl.google.com/android/repository/commandlinetools-win-14742923_latest.zip",
    [string]$JdkUrl = "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse"
)

$ErrorActionPreference = "Stop"

$SdkRoot = Join-Path $AndroidRoot "Sdk"
$GradleHome = Join-Path $AndroidRoot ".gradle"
$AndroidUserHome = Join-Path $AndroidRoot ".android"
$Downloads = Join-Path $AndroidRoot "downloads"
$JdkHome = Join-Path $AndroidRoot "jdk-17"
$CmdlineToolsHome = Join-Path $SdkRoot "cmdline-tools\latest"

function Add-UserPathEntry([string]$PathEntry) {
    $current = [Environment]::GetEnvironmentVariable("Path", "User")
    $parts = @()
    if ($current) {
        $parts = $current -split ";"
    }
    if ($parts -notcontains $PathEntry) {
        $newValue = (($parts + $PathEntry) | Where-Object { $_ -and $_.Trim() -ne "" }) -join ";"
        [Environment]::SetEnvironmentVariable("Path", $newValue, "User")
    }
}

New-Item -ItemType Directory -Force -Path $AndroidRoot, $SdkRoot, $GradleHome, $AndroidUserHome, $Downloads | Out-Null

if (!(Test-Path (Join-Path $JdkHome "bin\java.exe"))) {
    $jdkZip = Join-Path $Downloads "temurin-jdk17.zip"
    $jdkTmp = Join-Path $Downloads "jdk17_tmp"
    if (!(Test-Path $jdkZip)) {
        Write-Host "Downloading JDK 17 to $jdkZip"
        Invoke-WebRequest -Uri $JdkUrl -OutFile $jdkZip
    }
    if (Test-Path $jdkTmp) {
        Remove-Item -LiteralPath $jdkTmp -Recurse -Force
    }
    New-Item -ItemType Directory -Force -Path $jdkTmp | Out-Null
    Expand-Archive -LiteralPath $jdkZip -DestinationPath $jdkTmp -Force
    $extractedJdk = Get-ChildItem -LiteralPath $jdkTmp -Directory | Select-Object -First 1
    if (!$extractedJdk) {
        throw "JDK archive extraction failed."
    }
    if (Test-Path $JdkHome) {
        Remove-Item -LiteralPath $JdkHome -Recurse -Force
    }
    Move-Item -LiteralPath $extractedJdk.FullName -Destination $JdkHome
    Remove-Item -LiteralPath $jdkTmp -Recurse -Force
}

if (!(Test-Path (Join-Path $CmdlineToolsHome "bin\sdkmanager.bat"))) {
    $toolsZip = Join-Path $Downloads "android-commandlinetools.zip"
    $toolsTmp = Join-Path $Downloads "cmdline-tools-tmp"
    if (!(Test-Path $toolsZip)) {
        Write-Host "Downloading Android command line tools to $toolsZip"
        Invoke-WebRequest -Uri $CmdlineToolsUrl -OutFile $toolsZip
    }
    if (Test-Path $toolsTmp) {
        Remove-Item -LiteralPath $toolsTmp -Recurse -Force
    }
    New-Item -ItemType Directory -Force -Path $toolsTmp | Out-Null
    Expand-Archive -LiteralPath $toolsZip -DestinationPath $toolsTmp -Force
    New-Item -ItemType Directory -Force -Path $CmdlineToolsHome | Out-Null
    Copy-Item -Path (Join-Path $toolsTmp "cmdline-tools\*") -Destination $CmdlineToolsHome -Recurse -Force
    Remove-Item -LiteralPath $toolsTmp -Recurse -Force
}

$env:JAVA_HOME = $JdkHome
$env:ANDROID_HOME = $SdkRoot
$env:ANDROID_SDK_ROOT = $SdkRoot
$env:ANDROID_USER_HOME = $AndroidUserHome
$env:GRADLE_USER_HOME = $GradleHome
$env:Path = "$JdkHome\bin;$SdkRoot\platform-tools;$CmdlineToolsHome\bin;$env:Path"

[Environment]::SetEnvironmentVariable("JAVA_HOME", $JdkHome, "User")
[Environment]::SetEnvironmentVariable("ANDROID_HOME", $SdkRoot, "User")
[Environment]::SetEnvironmentVariable("ANDROID_SDK_ROOT", $SdkRoot, "User")
[Environment]::SetEnvironmentVariable("ANDROID_USER_HOME", $AndroidUserHome, "User")
[Environment]::SetEnvironmentVariable("GRADLE_USER_HOME", $GradleHome, "User")
Add-UserPathEntry "$JdkHome\bin"
Add-UserPathEntry "$SdkRoot\platform-tools"
Add-UserPathEntry "$CmdlineToolsHome\bin"

$sdkManager = Join-Path $CmdlineToolsHome "bin\sdkmanager.bat"
(1..80 | ForEach-Object { "y" }) | & $sdkManager --sdk_root=$SdkRoot --licenses
(1..80 | ForEach-Object { "y" }) | & $sdkManager --sdk_root=$SdkRoot "platform-tools" "platforms;android-35" "build-tools;35.0.0" "ndk;27.2.12479018" "cmake;3.22.1"

Write-Host "Android environment is ready on D drive."
Write-Host "JAVA_HOME=$JdkHome"
Write-Host "ANDROID_SDK_ROOT=$SdkRoot"
Write-Host "GRADLE_USER_HOME=$GradleHome"
