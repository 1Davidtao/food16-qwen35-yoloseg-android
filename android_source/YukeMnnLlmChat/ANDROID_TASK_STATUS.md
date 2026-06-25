# Android App Task Status

Updated: 2026-04-29

## Completed
- App fork is at `D:\llm\YukeMnnLlmChat`.
- Android environment is on D drive:
  - JDK: `D:\Android\jdk-17`
  - SDK: `D:\Android\Sdk`
  - Gradle cache: `D:\Android\.gradle`
- Android emulator is installed on D drive:
  - AVD home: `D:\Android\.android`
  - Running AVD: `YukeFood16_API35_X64`
  - AVD path: `D:\Android\.android\avd\YukeFood16_API35_X64.avd`
  - ARM64 AVD is also present, but cannot run on this x86_64 host with the stock emulator.
- Final food16 MNN model is at:
  `D:\llm\mnn_output\qwen3vl-yuke-food16-best-v2-v8-lmfp16`
- `scripts\deploy_yuke_model_and_app.ps1` defaults to that model directory and supports `-DeviceSerial` when a phone and emulator are both connected.
- `scripts\build_debug_apk.ps1` was fixed to quote Gradle `-D...` arguments correctly.
- APK build succeeded:
  `D:\llm\YukeMnnLlmChat\app\build\outputs\apk\standard\debug\app-standard-debug.apk`

## App Behavior Changes
- For the food16/Yuke model, image input is treated as 16-class food ingredient recognition.
- Before each image recognition, native LLM history/cache is cleared and `keepHistory` is disabled.
- The recognition prompt only allows these labels:
  烤鸡, 鸡腿, 鸡翅, 薯条, 土豆块, 牛排, 培根, 肉, 虾, 鱼, 烤肠, 糕点, 蔬菜, 排骨, 披萨, 洋葱圈.
- Text-only input no longer uses the food classifier prompt.
- Identity questions return the fixed 昱科 assistant identity.
- Other text-only input tells the user to upload/select an image, avoiding the previous “text question returns food label” failure mode.

- Invalid/empty benchmark metrics no longer show `generateBenchMarkString error` in chat.

## Verification
- Build command:

```powershell
cd D:\llm\YukeMnnLlmChat
.\scripts\build_debug_apk.ps1 -SkipMnnLibBuild
```

- Result: `BUILD SUCCESSFUL in 3m 57s`
- APK size: about 43.95 MB.
- Emulator deployment succeeded on `emulator-5554`.
- App opened successfully to `com.yuke.mnnllm.android/com.alibaba.mnnllm.android.main.MainActivity`.
- Screenshots:
  - `D:\Android\yuke_app_screen_after_fix.png`
  - `D:\Android\yuke_chat_screen.png`
- Real phone deployment succeeded:
  - Device serial: `3B15BS016E600000`
  - Model: `PLQ110`
  - Android release: `16`
  - ABI: `arm64-v8a`
  - Model on phone: `/data/local/tmp/mnn_models/qwen3vl-yuke-food16-best-v2-v8-lmfp16`
  - App opened successfully to `com.yuke.mnnllm.android/com.alibaba.mnnllm.android.chat.ChatActivity`.
  - Screenshot: `D:\Android\yuke_phone_after_metric_fix.png`
  - Note: this phone restricts adb `pm clear` and `pm grant`; accept camera/gallery permission prompts on the phone when testing.

## Restart Emulator And App

```powershell
$env:ANDROID_AVD_HOME="D:\Android\.android\avd"
D:\Android\Sdk\emulator\emulator.exe -avd YukeFood16_API35_X64 -gpu host -memory 4096
D:\Android\Sdk\platform-tools\adb.exe shell monkey -p com.yuke.mnnllm.android -c android.intent.category.LAUNCHER 1
```

## Deploy To This Phone

```powershell
cd D:\llm\YukeMnnLlmChat
.\scripts\deploy_yuke_model_and_app.ps1 -DeviceSerial 3B15BS016E600000
```

This installs the APK and pushes the final MNN model to `/data/local/tmp/mnn_models/qwen3vl-yuke-food16-best-v2-v8-lmfp16`.
