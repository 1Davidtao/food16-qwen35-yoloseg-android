param(
    [string]$AndroidRoot = "D:\Android",
    [string]$ModelDir = "",
    [string]$PackageName = "com.yuke.mnnllm.android",
    [string]$DeviceSerial = "",
    [switch]$SkipApkInstall
)

$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $PSScriptRoot
$PackageRoot = Split-Path -Parent $ProjectRoot
if ([string]::IsNullOrWhiteSpace($ModelDir)) {
    $PortableModelDir = Join-Path $PackageRoot "models\qwen3vl-yuke-food16-best-v2-v8-lmfp16"
    if (Test-Path $PortableModelDir) {
        $ModelDir = (Resolve-Path $PortableModelDir).Path
    } else {
        $ModelDir = "D:\llm\mnn_output\qwen3vl-yuke-food16-best-v2-v8-lmfp16"
    }
}
$SdkRoot = Join-Path $AndroidRoot "Sdk"
$Adb = Join-Path $SdkRoot "platform-tools\adb.exe"
$Apk = Join-Path $ProjectRoot "app\build\outputs\apk\standard\debug\app-standard-debug.apk"

if (!(Test-Path $Adb)) {
    throw "adb not found. Run scripts\setup_d_drive_android_env.ps1 first."
}
if (!(Test-Path $ModelDir)) {
    throw "Model directory not found: $ModelDir"
}

$AdbArgs = @()
if ($DeviceSerial) {
    $AdbArgs += @("-s", $DeviceSerial)
}

$modelName = Split-Path -Leaf $ModelDir
$remoteRoot = "/data/local/tmp/mnn_models"
$remoteModel = "$remoteRoot/$modelName"

& $Adb devices
& $Adb @AdbArgs shell "mkdir -p $remoteRoot"
& $Adb @AdbArgs shell "chmod 755 $remoteRoot"
& $Adb @AdbArgs shell "rm -rf $remoteModel"
& $Adb @AdbArgs push $ModelDir $remoteRoot/
& $Adb @AdbArgs shell "chmod -R 755 $remoteModel"

if (!$SkipApkInstall) {
    if (!(Test-Path $Apk)) {
        throw "APK not found: $Apk. Run scripts\build_debug_apk.ps1 first."
    }
    & $Adb @AdbArgs install -r $Apk
    & $Adb @AdbArgs shell "pm clear $PackageName" | Out-Host
}

Write-Host "Model deployed to $remoteModel"
Write-Host "Package: $PackageName"
if ($DeviceSerial) {
    Write-Host "Device: $DeviceSerial"
}
