param(
    [string]$AndroidRoot = "D:\Android",
    [string]$MnnRoot = "",
    [int]$Jobs = 4
)

$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($MnnRoot)) {
    $SiblingMnnRoot = Join-Path (Split-Path -Parent $ProjectRoot) "MNN"
    if (Test-Path $SiblingMnnRoot) {
        $MnnRoot = (Resolve-Path $SiblingMnnRoot).Path
    } else {
        $MnnRoot = "D:\llm\MNN"
    }
}

$SdkRoot = Join-Path $AndroidRoot "Sdk"
$JdkHome = Join-Path $AndroidRoot "jdk-17"
$NdkRoot = Join-Path $SdkRoot "ndk\27.2.12479018"
$CMakeExe = Join-Path $SdkRoot "cmake\3.22.1\bin\cmake.exe"
$NinjaExe = Join-Path $SdkRoot "cmake\3.22.1\bin\ninja.exe"
$BuildDir = Join-Path $MnnRoot "project\android\build_64"

if (!(Test-Path $CMakeExe)) {
    throw "CMake not found. Run scripts\setup_d_drive_android_env.ps1 first."
}
if (!(Test-Path $NdkRoot)) {
    throw "NDK not found. Run scripts\setup_d_drive_android_env.ps1 first."
}

$env:JAVA_HOME = $JdkHome
$env:ANDROID_HOME = $SdkRoot
$env:ANDROID_SDK_ROOT = $SdkRoot
$env:ANDROID_NDK = $NdkRoot
$env:Path = "$JdkHome\bin;$(Split-Path $CMakeExe);$env:Path"

New-Item -ItemType Directory -Force -Path $BuildDir | Out-Null
Push-Location $BuildDir
try {
    & $CMakeExe $MnnRoot -G "Ninja" `
        "-DCMAKE_MAKE_PROGRAM=$NinjaExe" `
        "-DCMAKE_TOOLCHAIN_FILE=$NdkRoot\build\cmake\android.toolchain.cmake" `
        "-DCMAKE_BUILD_TYPE=Release" `
        "-DANDROID_ABI=arm64-v8a" `
        "-DANDROID_STL=c++_static" `
        "-DANDROID_NATIVE_API_LEVEL=android-21" `
        "-DMNN_USE_LOGCAT=false" `
        "-DMNN_USE_SSE=OFF" `
        "-DMNN_BUILD_TEST=OFF" `
        "-DMNN_BUILD_BENCHMARK=OFF" `
        "-DMNN_BUILD_FOR_ANDROID_COMMAND=true" `
        "-DMNN_LOW_MEMORY=ON" `
        "-DMNN_BUILD_LLM=ON" `
        "-DMNN_BUILD_LLM_OMNI=ON" `
        "-DMNN_BUILD_DIFFUSION=ON" `
        "-DMNN_BUILD_OPENCV=ON" `
        "-DMNN_IMGCODECS=ON" `
        "-DMNN_OPENCL=ON" `
        "-DMNN_SEP_BUILD=ON" `
        "-DMNN_SUPPORT_TRANSFORMER_FUSE=ON" `
        "-DNATIVE_LIBRARY_OUTPUT=." `
        "-DNATIVE_INCLUDE_OUTPUT=."

    & $CMakeExe --build . --target MNN MNN_Express llm --parallel $Jobs
    if ($LASTEXITCODE -ne 0) {
        throw "MNN native library build failed."
    }

    $LibDir = Join-Path $BuildDir "lib"
    New-Item -ItemType Directory -Force -Path $LibDir | Out-Null
    foreach ($libName in @("libMNN.so", "libMNN_Express.so", "libllm.so", "libMNN_CL.so", "libMNNOpenCV.so", "libMNNAudio.so")) {
        $found = Get-ChildItem -LiteralPath $BuildDir -Recurse -Filter $libName | Select-Object -First 1
        if (!$found) {
            throw "$libName was not produced under $BuildDir"
        }
        Copy-Item -LiteralPath $found.FullName -Destination (Join-Path $LibDir $libName) -Force
    }
}
finally {
    Pop-Location
}

Write-Host "MNN Android libraries are ready in $BuildDir\lib"
