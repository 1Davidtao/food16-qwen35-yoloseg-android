@echo off
setlocal

set "ROOT=%~dp0"
set "PKG=com.yuke.mnnllm.android"
set "APK=%ROOT%apk\YukeMnnLlmChat-standard-debug-with-model.apk"

echo [1/3] Checking adb device...
adb devices
if errorlevel 1 exit /b 1

echo [2/3] Installing APK with builtin model...
adb install -r "%APK%"
if errorlevel 1 exit /b 1

echo [3/3] Restarting app...
adb shell am force-stop %PKG%

echo Done. The model is packaged in the APK and will be copied on first app launch.
endlocal
