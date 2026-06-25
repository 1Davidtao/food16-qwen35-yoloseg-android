# 昱科自有微调模型 Android App

工程位置: `D:\llm\YukeMnnLlmChat`

这个工程是从 MNN 官方 `MnnLlmChat` 复制出来的独立 App 副本。它按你的流程文档使用“小 APK + 手机外置模型目录”，不会把 1GB+ 的模型打进 APK。

## 已做设置

- Android SDK、JDK、Gradle 缓存固定放到 `D:\Android`
- App 包名改为 `com.yuke.mnnllm.android`
- App 名称改为 `昱科助手`
- CMake 固定引用 `D:\llm\MNN`
- 本地外置模型默认关闭原生历史上下文，避免第二次视觉提问复用第一次图片/答案
- 默认部署模型目录: `D:\llm\mnn_output\qwen3vl-yuke-balanced-v8`
- 手机模型目录: `/data/local/tmp/mnn_models/qwen3vl-yuke-balanced-v8`

## 一次性环境安装

在 PowerShell 里执行:

```powershell
cd D:\llm\YukeMnnLlmChat
.\scripts\setup_d_drive_android_env.ps1
```

这个脚本会把 JDK 17、Android SDK、platform-tools、build-tools 35、NDK 27.2、CMake 3.22.1 和 Gradle 缓存全部放到 D 盘。

## 构建 APK

```powershell
cd D:\llm\YukeMnnLlmChat
.\scripts\build_debug_apk.ps1
```

输出 APK:

```text
D:\llm\YukeMnnLlmChat\app\build\outputs\apk\standard\debug\app-standard-debug.apk
```

## 推模型并安装到手机

手机打开 USB 调试后执行:

```powershell
cd D:\llm\YukeMnnLlmChat
.\scripts\deploy_yuke_model_and_app.ps1
```

脚本会先删除手机旧模型，再推送:

```text
/data/local/tmp/mnn_models/qwen3vl-yuke-balanced-v8/
```

然后安装 APK 并清理 App 数据，避免旧缓存干扰。

## 关于“第二次问题回答第一次答案”

原因主要是 App 原生层保留历史时，上一轮图片标签 `<img>...</img>` 会留在 prompt history 里，下一轮文本或新图片会和旧视觉上下文混在一起。这个工程已改成对本地/昱科模型默认单轮原生推理，界面仍保留聊天记录，但模型每次只看当前输入。
