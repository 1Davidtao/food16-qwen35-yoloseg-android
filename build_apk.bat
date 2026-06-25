@echo off
setlocal

set "ROOT=%~dp0"
set "APP_DIR=%ROOT%android_source\YukeMnnLlmChat"

if exist "D:\Android\jdk-17\bin\java.exe" set "JAVA_HOME=D:\Android\jdk-17"
if exist "D:\Android\Sdk" set "ANDROID_HOME=D:\Android\Sdk"

cd /d "%APP_DIR%"

echo Building standard debug APK...
powershell -ExecutionPolicy Bypass -File "%APP_DIR%\scripts\build_debug_apk.ps1"
if errorlevel 1 exit /b 1

if not exist "%ROOT%apk" mkdir "%ROOT%apk"
copy /Y "%APP_DIR%\app\build\outputs\apk\standard\debug\app-standard-debug.apk" "%ROOT%apk\YukeMnnLlmChat-standard-debug-with-model.apk"
copy /Y "%APP_DIR%\app\build\outputs\apk\standard\debug\app-standard-debug.apk" "%ROOT%apk\app-standard-debug-qwen35-class-yolo-percent.apk"

echo Done: %ROOT%apk\YukeMnnLlmChat-standard-debug-with-model.apk
endlocal
