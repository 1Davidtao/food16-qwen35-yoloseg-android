param(
    [string]$AndroidRoot = "D:\Android",
    [string]$MnnRoot = "",
    [switch]$SkipMnnLibBuild
)

$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $PSScriptRoot
$SdkRoot = Join-Path $AndroidRoot "Sdk"
$JdkHome = Join-Path $AndroidRoot "jdk-17"
$GradleHome = Join-Path $AndroidRoot ".gradle"
$AndroidUserHome = Join-Path $AndroidRoot ".android"
if ([string]::IsNullOrWhiteSpace($MnnRoot)) {
    $SiblingMnnRoot = Join-Path (Split-Path -Parent $ProjectRoot) "MNN"
    if (Test-Path $SiblingMnnRoot) {
        $MnnRoot = (Resolve-Path $SiblingMnnRoot).Path
    } else {
        $MnnRoot = "D:\llm\MNN"
    }
}
$MnnLibDir = Join-Path $MnnRoot "project\android\build_64\lib"

$env:JAVA_HOME = $JdkHome
$env:ANDROID_HOME = $SdkRoot
$env:ANDROID_SDK_ROOT = $SdkRoot
$env:ANDROID_USER_HOME = $AndroidUserHome
$env:GRADLE_USER_HOME = $GradleHome
$env:CMAKE_BUILD_PARALLEL_LEVEL = "1"
$env:ORG_GRADLE_PROJECT_kotlin_compiler_execution_strategy = "in-process"
$env:Path = "$JdkHome\bin;$SdkRoot\platform-tools;$SdkRoot\cmdline-tools\latest\bin;$env:Path"

if (!$SkipMnnLibBuild) {
    $missingLibs = @("libMNN.so", "libMNN_Express.so", "libllm.so") | Where-Object {
        !(Test-Path (Join-Path $MnnLibDir $_))
    }
    if ($missingLibs.Count -gt 0) {
        & (Join-Path $PSScriptRoot "build_mnn_android_libs.ps1") -AndroidRoot $AndroidRoot -MnnRoot $MnnRoot
    }
}

Push-Location $ProjectRoot
try {
    & .\gradlew.bat --no-daemon --max-workers=1 `
        "-Dorg.gradle.parallel=false" `
        "-Dkotlin.compiler.execution.strategy=in-process" `
        :app:assembleStandardDebug
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build failed with exit code $LASTEXITCODE"
    }
}
finally {
    Pop-Location
}

Write-Host "APK:"
Write-Host (Join-Path $ProjectRoot "app\build\outputs\apk\standard\debug\app-standard-debug.apk")
