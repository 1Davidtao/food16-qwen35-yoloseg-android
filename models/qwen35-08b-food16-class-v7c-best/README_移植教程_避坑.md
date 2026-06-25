# Qwen3.5-0.8B 食材识别+份量三档 当前最佳模型移植教程

## 1. 模型包位置

当前最佳 MNN 模型包：

```text
D:\llm\portable_exports\qwen35-08b-food16-amount-current-best-v7c-20260518
```

源 LoRA：

```text
D:\llm\saves\qwen35-08b-yuke-food16-amount-v7c-ckpt240-foodrepair-lr035\lora
```

源 MNN 导出目录：

```text
D:\llm\mnn_output\qwen35-08b-yuke-food16-amount-v7c-best-lm4-visual8
```

## 2. 当前最佳依据

v8 后续 5 个优化版本已经评测，均没有超过 v7c。因此当前保留 v7c 作为最佳可移植版本。

| 模型 | Food240 食材分类 | Amount960 份量三档 | 综合分 |
| --- | ---: | ---: | ---: |
| v7c 当前最佳 | 216/240 = 90.00% | 833/960 = 86.77% | 0.8871 |
| v6 旧最佳 | 215/240 = 89.58% | 831/960 = 86.56% | 0.8838 |

## 3. App 必需文件

App 加载时至少需要这些文件保持在同一个目录下：

```text
config.json
llm_config.json
tokenizer.mtok
llm.mnn
llm.mnn.weight
visual.mnn
visual.mnn.weight
```

本包还附带了评测报告和校验文件：

```text
v7_candidate_ranking.md
v7_candidate_ranking.json
v7c_ckpt240_foodrepair_lr035_food240.json
v7c_ckpt240_foodrepair_lr035_amount960.json
SHA256SUMS.txt
```

## 4. 推荐导入到安卓手机

调试阶段推荐先推送到：

```text
/data/local/tmp/mnn_models/qwen35-08b-food16-amount-current-best-v7c
```

PowerShell 执行：

```powershell
adb shell "rm -rf /data/local/tmp/mnn_models/qwen35-08b-food16-amount-current-best-v7c"
adb shell "mkdir -p /data/local/tmp/mnn_models"
adb push "D:\llm\portable_exports\qwen35-08b-food16-amount-current-best-v7c-20260518" "/data/local/tmp/mnn_models/qwen35-08b-food16-amount-current-best-v7c"
```

如果 App 只能读取自身外部目录，可以改推到类似路径：

```text
/sdcard/Android/data/你的包名/files/models/qwen35-08b-food16-amount-current-best-v7c
```

Android 11 以后外部存储权限更严格，正式 App 推荐把模型放在 App 专属目录，或者首次启动时从 assets 拷贝到 `context.getFilesDir()` / `getExternalFilesDir()`。

## 5. Android Studio 项目集成方式

如果要打进 APK，可放到：

```text
app/src/main/assets/models/qwen35-08b-food16-amount-current-best-v7c/
```

首次启动时把 assets 复制到 App 可写目录再加载，不建议直接从 assets 流式读取大权重文件。

建议运行时模型目录结构为：

```text
files/
  models/
    qwen35-08b-food16-amount-current-best-v7c/
      config.json
      llm_config.json
      tokenizer.mtok
      llm.mnn
      llm.mnn.weight
      visual.mnn
      visual.mnn.weight
```

App 选择模型目录时，必须选到能直接看到 `config.json` 的这一层，不要多套一层目录。

## 6. 推荐识别调用方式

这个模型更适合分两次调用：一次识别食材，一次识别份量。不要只问一次“这是什么”，否则 App 可能只显示食材、不显示份量。

食材分类 prompt：

```text
<image>看图判断食材类别，只能回答一个中文关键词：烤鸡、鸡腿、鸡翅、薯条、土豆块、牛排、培根、肉、虾、鱼、烤肠、糕点、蔬菜、排骨、披萨、洋葱圈。不要解释。
```

份量三档 prompt：

```text
<image>只判断食物在画面里的占比，输出少、中、多之一。只有食物明显很小才回答少；食物接近半个画面或中等大小回答中；食物接近铺满画面回答多。不要回答食材名，不要解释，不要输出克数。
```

App 展示时可以组合成：

```text
食材：薯条
份量：中
```

## 7. 关键避坑

1. 每次拍新照片必须清空上一轮会话、KV cache、图片 embedding 和历史消息。之前出现“第二次图片回答第一次答案”，通常是 App 复用了上一轮上下文或视觉输入缓存。

2. 推送新模型后要重启 App，必要时清除 App 缓存或换一个新模型目录名，避免仍加载旧目录。

3. 不要混用不同导出的文件。`llm.mnn`、`llm.mnn.weight`、`visual.mnn`、`visual.mnn.weight`、`tokenizer.mtok` 必须来自同一次导出。

4. 当前导出参数是 LM 4bit HQQ、视觉 8bit。手机端速度和体积较好，但极端相似类别仍可能误判。若排查模型本身问题，可再导出 LM 8bit 或 FP16 版本做对照。

5. 推理参数建议固定低随机性：`temperature=0` 或接近 0，`top_p=1`，`max_new_tokens=8` 到 `16`，并设置停止符，避免输出解释文本。

6. 图片输入要处理 EXIF 旋转，转 RGB，避免相机方向错误导致识别异常。

7. 一张图尽量只有一种主要食材，主体居中、光线稳定、不要严重遮挡。混合菜或多食材同框不在当前模型目标内。

8. “少/中/多”是画面占比三档，不是克重。不同盘子、距离、镜头焦段会影响判断，不要把它当精确重量。

9. 如果某类一直误判，先在 PC 端用同一张图片跑 HF+LoRA 原始模型，再和手机 MNN 输出对比。PC 正确但手机错误，优先查 App 图像预处理、缓存、MNN 加载目录和量化版本。

10. Windows PowerShell 显示旧中文 README 可能乱码，这是控制台编码问题，不影响模型文件。新教程使用 UTF-8 保存。

## 8. 校验模型完整性

在 PowerShell 中进入模型目录：

```powershell
cd "D:\llm\portable_exports\qwen35-08b-food16-amount-current-best-v7c-20260518"
Get-FileHash config.json,llm_config.json,tokenizer.mtok,llm.mnn,llm.mnn.weight,visual.mnn,visual.mnn.weight -Algorithm SHA256
```

也可以对照本目录下的：

```text
SHA256SUMS.txt
```

## 9. 最小上线检查清单

- App 选择的目录下能直接看到 `config.json`。
- 7 个必需文件都存在，且不是 0 字节。
- 新照片推理前已重置会话和视觉缓存。
- 食材和份量分别调用各自 prompt。
- 推理输出只保留白名单结果：食材 16 选 1，份量 `少/中/多` 选 1。
- 手机端测试至少覆盖 16 类食材，每类多角度、多光线各测几张。
