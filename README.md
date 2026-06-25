# Food16 Qwen3.5 + YOLO-seg Android App

这是一个 Android 端食物识别与食物面积占比估计项目。项目把两个模型组合在一起使用：

- Qwen3.5-0.8B 微调 MNN 模型：负责识别 16 类食材名称。
- YOLO-seg MNN 模型：负责分割食物区域，并计算 mask 面积占整张图的百分比。
- App 最终输出格式：`食材名,百分比`，例如 `薯条,55%`。

当前实现会忽略 YOLO 的类别结果，只使用 YOLO 的 mask 面积结果，避免分割模型类别误判影响最终食材名称。

## 功能特点

- Android 本地端推理，包名为 `com.yuke.mnnllm.android`。
- 使用 Qwen3.5 视觉模型做 16 类食材分类。
- 使用 YOLO-seg 做食物区域分割和面积占比计算。
- YOLO 后处理会合并所有有效检测 mask 后再计算百分比。
- Qwen 首次输出无法匹配 16 类食材关键词时，会自动用更强约束 prompt 重试一次。
- 调试日志包含 Qwen 类别、Qwen 原始输出、YOLO 原类别、YOLO 并集百分比和最终答案。

## 目录结构

```text
.
├── android_source/
│   ├── YukeMnnLlmChat/        # Android App 工程
│   └── MNN/                   # MNN 相关源码/Android framework 模块
├── docs/                      # 迁移、微调、导出等历史文档
├── models/                    # 本地模型产物目录，不建议直接提交大模型文件
├── scripts/
│   ├── food16_seg_experiments/ # YOLO-seg 训练、导出、预测脚本
│   └── llamafactory_configs/   # Qwen/LLaMA-Factory 微调配置
├── build_apk.bat              # Windows 一键构建 APK
├── install_to_phone.bat       # Windows 一键安装到手机
└── README_移植与二次开发教程.md
```

## 大文件说明

GitHub 普通仓库不适合直接提交几百 MB 的 APK、MNN 权重和训练结果。本仓库默认通过 `.gitignore` 排除了这些文件：

- `apk/`
- `models/**/*.mnn`
- `models/**/*.weight`
- `models/**/*.onnx`
- `models/**/*.pt`
- `android_source/YukeMnnLlmChat/app/src/main/assets/builtin_models/`
- `scripts/food16_seg_experiments/runs/`

建议把模型和 APK 放到 GitHub Releases、Git LFS、Hugging Face、ModelScope 或网盘，然后在 README 或 Release 页面写清楚下载地址。

## 构建环境

推荐环境：

- Windows 10/11
- JDK 17
- Android SDK
- Android NDK 27.2
- CMake 3.22.1

如果本机 SDK 路径不同，需要创建或修改：

```text
android_source/YukeMnnLlmChat/local.properties
```

示例：

```properties
sdk.dir=D\:\\Android\\Sdk
```

`local.properties` 是本机配置文件，不应该上传到 GitHub。

## 构建 APK

在项目根目录执行：

```bat
build_apk.bat
```

脚本会进入 `android_source/YukeMnnLlmChat`，执行：

```bat
gradlew.bat assembleStandardDebug
```

构建产物会复制到 `apk/` 目录。该目录默认不提交到 Git。

如果 MNN 原生库不存在，可以先执行 Android 工程内的构建脚本：

```powershell
cd android_source\YukeMnnLlmChat
.\scripts\build_debug_apk.ps1
```

该脚本会在缺少 `android_source/MNN/project/android/build_64/lib` 时尝试自动构建 MNN Android 原生库。

## 安装到手机

前提：

- 手机开启开发者模式和 USB 调试。
- 电脑已安装 ADB。
- `adb devices` 能看到设备状态为 `device`。

执行：

```bat
install_to_phone.bat
```

## 关键源码

组合推理主流程：

```text
android_source/YukeMnnLlmChat/app/src/main/java/com/alibaba/mnnllm/android/chat/ChatPresenter.kt
```

YOLO 百分比检测相关代码：

```text
android_source/YukeMnnLlmChat/app/src/main/java/com/alibaba/mnnllm/android/chat/FoodSegPercentDetector.kt
android_source/YukeMnnLlmChat/app/src/main/cpp/food_seg_jni.cpp
android_source/YukeMnnLlmChat/app/src/main/java/com/alibaba/mnnllm/android/MNN.kt
android_source/YukeMnnLlmChat/app/src/main/cpp/CMakeLists.txt
```

调试日志关键词：

```bat
adb logcat -s FoodSegJNI FoodSegPercentDetector ChatPresenter
```

## GitHub 仓库简介建议

Repository name 可以填写：

```text
food16-qwen35-yoloseg-android
```

Description 可以填写：

```text
Android app combining Qwen3.5 food classification and YOLO-seg food area percentage estimation with MNN inference.
```

如果想用中文描述：

```text
基于 Qwen3.5 微调分类模型和 YOLO-seg 分割模型的 Android 本地食物识别与面积占比估计 App。
```

首次创建 GitHub 仓库时，不要勾选 Add README、Add .gitignore 或 License，因为本地项目已经准备好了这些文件。

## 许可证

当前仓库尚未声明开源许可证。公开上传前请确认上游 MNN、模型权重、数据集和第三方依赖的许可证是否允许公开分发。
