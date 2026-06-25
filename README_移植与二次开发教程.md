# Food16 Qwen3.5 + YOLO-seg 移植包

本包用于把当前已经测试基本成功的方案迁移到其它电脑或手机继续操作。

当前方案：

- Qwen3.5-0.8B 微调 MNN：只负责判断 16 类食材类别。
- YOLO-seg MNN：只负责计算食物 mask 面积占整张图的百分比。
- App 最终输出：`食材名,百分比`，例如 `薯条,55%`。
- YOLO 的类别结果已经被忽略，避免“薯条被 YOLO 判成洋葱圈”这类问题影响最终答案。

当前优化版已经加入：

- YOLO 后处理不再只取最高置信度单个 mask，而是对所有有效检测 mask 做并集，再计算百分比。
- Qwen3.5 第一次没有输出 16 类关键词时，会自动用更强约束提示重试一次。
- 日志会输出：Qwen 类别、Qwen 原始输出、YOLO 原类别、YOLO 并集百分比、最终答案。

## 目录说明

```text
food16-qwen35-yoloseg-combo-20260519/
  apk/
    app-standard-debug-qwen35-class-yolo-percent.apk
  models/
    qwen35-08b-food16-class-v7c-best/
      config.json
      llm.mnn
      llm.mnn.weight
      visual.mnn
      visual.mnn.weight
      tokenizer.mtok
      ...
    food16-yoloseg-percent-mnn-best/
      food16_yoloseg_best.mnn
      food16_yoloseg_best.onnx
      food16_yoloseg_best.pt
      ...
  android_source/
    YukeMnnLlmChat/
  scripts/
    food16_seg_experiments/
    llamafactory_configs/
  docs/
    existing_docs/
  install_to_phone.bat
  build_apk.bat
```

## 一、直接安装到手机测试

前提：

- 电脑已安装 ADB。
- 手机打开开发者模式、USB 调试。
- 数据线连接后 `adb devices` 能看到 `device`。

在本目录双击或命令行执行：

```bat
install_to_phone.bat
```

脚本会做三件事：

1. 安装 `apk/app-standard-debug-qwen35-class-yolo-percent.apk`。
2. 把 `models/qwen35-08b-food16-class-v7c-best` 推到手机。
3. 复制到 App 内部模型目录：

```text
/data/data/com.yuke.mnnllm.android/files/.mnnmodels/modelscope/qwen35-08b-food16-class-v7c-best
```

打开 App 后，选择模型：

```text
qwen35-08b-food16-class-v7c-best
```

然后拍照或发图测试。不要选择 YOLO 模型进入聊天框，YOLO 已经内置在 App 后台，只算百分比。

## 二、在新电脑上编译 App

推荐环境：

- Windows 10/11
- JDK 17，建议放在 `D:\Android\jdk-17`
- Android SDK，建议放在 `D:\Android\Sdk`
- Android NDK/CMake 使用 Android Studio SDK Manager 安装

进入：

```text
android_source\YukeMnnLlmChat
```

如果 SDK 位置不同，修改：

```text
android_source\YukeMnnLlmChat\local.properties
```

示例：

```properties
sdk.dir=D\:\\Android\\Sdk
```

然后回到移植包根目录执行：

```bat
build_apk.bat
```

生成 APK 会复制到：

```text
apk\app-standard-debug-qwen35-class-yolo-percent.apk
```

## 三、关键源码位置

当前组合逻辑在：

```text
android_source\YukeMnnLlmChat\app\src\main\java\com\alibaba\mnnllm\android\chat\ChatPresenter.kt
```

核心流程：

1. `FOOD16_CLASS_PROMPT` 调 Qwen3.5 视觉模型，得到食材名。
2. 如果 Qwen3.5 第一次输出无法匹配 16 类关键词，自动使用 `FOOD16_CLASS_RETRY_PROMPT` 重试一次。
3. `FoodSegPercentDetector.detect(...)` 调 YOLO-seg，把所有有效 mask 做并集，得到百分比。
4. 拼接成 `食材名,百分比`。
5. 日志中保留 YOLO 类别，但最终答案不用 YOLO 类别。

调试日志关键词：

```text
FoodSegJNI
FoodSegPercentDetector
ChatPresenter
food16 final
```

可用命令查看：

```bat
adb logcat -s FoodSegJNI FoodSegPercentDetector ChatPresenter
```

YOLO 百分比检测：

```text
android_source\YukeMnnLlmChat\app\src\main\java\com\alibaba\mnnllm\android\chat\FoodSegPercentDetector.kt
android_source\YukeMnnLlmChat\app\src\main\cpp\food_seg_jni.cpp
android_source\YukeMnnLlmChat\app\src\main\java\com\alibaba\mnnllm\android\MNN.kt
android_source\YukeMnnLlmChat\app\src\main\cpp\CMakeLists.txt
```

内置 YOLO MNN asset：

```text
android_source\YukeMnnLlmChat\app\src\main\assets\food16_seg\food16_yoloseg_best.mnn
```

## 四、替换模型

### 替换 Qwen3.5 分类模型

替换整个目录：

```text
models\qwen35-08b-food16-class-v7c-best
```

必须保留这些文件：

```text
config.json
llm_config.json
llm.mnn
llm.mnn.weight
visual.mnn
visual.mnn.weight
tokenizer.mtok
```

缺任何一个都可能加载失败。

### 替换 YOLO-seg 百分比模型

替换：

```text
android_source\YukeMnnLlmChat\app\src\main\assets\food16_seg\food16_yoloseg_best.mnn
```

然后重新编译 APK。

注意：App 首次使用时会把 asset 解压到内部：

```text
/data/data/com.yuke.mnnllm.android/files/food16_seg/food16_yoloseg_best.mnn
```

当前代码按文件大小判断是否更新。如果你替换的新 YOLO MNN 文件大小刚好一样，建议清除 App 数据或修改 `MODEL_FILE_NAME` 后再编译，避免手机继续用旧模型。

## 五、训练与导出资料

YOLO-seg 训练/导出脚本：

```text
scripts\food16_seg_experiments\
```

Qwen/LLaMA-Factory 训练配置：

```text
scripts\llamafactory_configs\
```

历史教程：

```text
docs\existing_docs\
```

当前最重要的两个结果：

- 分类：`models\qwen35-08b-food16-class-v7c-best`
- 占比：`models\food16-yoloseg-percent-mnn-best\food16_yoloseg_best.mnn`

## 六、常见避坑

- 输出食材错，但百分比基本对：优先优化 Qwen3.5 分类模型。
- 输出食材对，但百分比不准：优先优化 YOLO-seg mask 数据和模型。
- App 显示“无法识别,xx%”：Qwen3.5 没输出 16 个关键词之一，需要补该类图片继续微调分类模型。
- App 没有百分比：确认安装的是本包 APK，不是旧 APK。
- 不要只拷贝 `llm.mnn`，还必须拷贝 `.weight`、`visual.mnn`、`tokenizer.mtok`、配置文件。
- 不要把 YOLO 模型当聊天模型点进去。聊天框选择 Qwen3.5 食材分类模型。
- 手机模型列表没刷新时，重启 App；必要时执行 `adb shell am force-stop com.yuke.mnnllm.android` 后再打开。
- 大模型目录建议放 D 盘或手机 App 内部模型目录，不要放 C 盘临时目录。
