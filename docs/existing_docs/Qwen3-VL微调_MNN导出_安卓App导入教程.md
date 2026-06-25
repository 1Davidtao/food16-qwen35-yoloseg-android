# Qwen3-VL 微调、导出 MNN、导入安卓 App 标准教程

本文按当前机器的实际目录编写，适用于这次的昱科空气炸锅食材识别 App。

当前约定：

- Windows 工作目录：`D:\llm`
- WSL 对应路径：`/mnt/d/llm`
- LLaMA-Factory：`D:\llm\LLaMA-Factory`
- MNN：`D:\llm\MNN`
- 安卓 App 工程：`D:\llm\YukeMnnLlmChat`
- Android/JDK/Gradle 环境：`D:\Android`
- 手机模型目录：`/data/local/tmp/mnn_models`
- App 包名：`com.yuke.mnnllm.android`
- 当前手机序列号示例：`3B15BS016E600000`

## 1. 总流程

每次从微调到手机测试，固定按这个顺序做：

1. 准备数据集
2. 配置 LLaMA-Factory 数据集索引
3. 写训练 YAML
4. 运行 LoRA 微调
5. 先在电脑上验证 LoRA 推理
6. 用 MNN 导出为手机可跑的 MNN 目录
7. 先在电脑上用 MNN Python 验证导出模型
8. 推送模型目录到手机 `/data/local/tmp/mnn_models`
9. 编译并安装安卓 App
10. 在手机 App 里选择本地模型测试
11. 如有异常，抓 `logcat` 和 App 数据库定位

不要把大模型直接打进 APK。稳定做法是“小 APK + 外置模型目录”。

## 2. 环境准备

### 2.1 Windows 安卓环境全部放 D 盘

在 PowerShell 执行：

```powershell
cd D:\llm\YukeMnnLlmChat
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\setup_d_drive_android_env.ps1
```

脚本会准备：

- `D:\Android\jdk-17`
- `D:\Android\Sdk`
- `D:\Android\.gradle`
- `D:\Android\.android`

检查 ADB：

```powershell
D:\Android\Sdk\platform-tools\adb.exe devices -l
```

### 2.2 WSL 微调环境

进入 WSL 后执行：

```bash
cd /mnt/d/llm/LLaMA-Factory
source /mnt/d/llm/venvs/finetune-cu128/bin/activate
```

安装或更新 LLaMA-Factory：

```bash
pip install -e . \
  -i https://mirrors.aliyun.com/pypi/simple/ \
  --trusted-host mirrors.aliyun.com \
  --extra-index-url https://download.pytorch.org/whl/cu128 \
  -c /tmp/torch-cu128-constraints.txt \
  --prefer-binary
```

检查 CUDA、bitsandbytes、qwen_vl_utils：

```bash
python - <<'PY'
import torch, bitsandbytes, qwen_vl_utils
print(torch.__version__, torch.version.cuda, torch.cuda.is_available())
print(torch.cuda.get_device_name(0))
print("bitsandbytes", bitsandbytes.__version__)
print("qwen_vl_utils OK")
PY
```

正常应看到类似：

```text
2.8.0+cu128 12.8 True
NVIDIA GeForce RTX 5060
bitsandbytes 0.49.2
qwen_vl_utils OK
```

## 3. 数据集准备

### 3.1 当前 16 类食材标签

App 最终只允许返回以下 16 个中文关键词之一：

```text
烤鸡、鸡腿、鸡翅、薯条、土豆块、牛排、培根、肉、虾、鱼、烤肠、糕点、蔬菜、排骨、披萨、洋葱圈
```

对应英文内部标识：

```text
CHICKEN, DRUMSTICK, WINGS, FRIES, POTATO_BLOCKS, STEAK, BACON, MEAT,
SHRIMP, FISH, SAUSAGES, PASTRY, VEGGIES, RIBS, PIZZA, ONION_RINGS
```

### 3.2 当前数据目录

训练数据：

```text
D:\llm\LLaMA-Factory\data\yuke_food16
```

主要文件：

```text
yuke_food16/
  images/
  train.jsonl
  val.jsonl
  test.jsonl
  identity_train.jsonl
  identity_val.jsonl
  text_guard_v2_train.jsonl
  text_guard_v2_val.jsonl
  manifest.json
  split_report.json
```

测试图片：

```text
C:\Users\Administrator\Desktop\food16测试图片
```

根目录 16 张用于快速测试，`每类3张` 子目录用于补测。

### 3.3 图像识别样本格式

`train.jsonl` / `val.jsonl` 使用 ShareGPT 多模态格式：

```json
{
  "messages": [
    {
      "role": "user",
      "content": "<image>请按空气炸锅食材分类识别图片。答案必须是以下关键词之一：烤鸡、鸡腿、鸡翅、薯条、土豆块、牛排、培根、肉、虾、鱼、烤肠、糕点、蔬菜、排骨、披萨、洋葱圈"
    },
    {
      "role": "assistant",
      "content": "鸡翅"
    }
  ],
  "images": [
    "yuke_food16/images/wings/0001_xxx.jpg"
  ]
}
```

注意：

- `assistant.content` 必须是 16 个中文关键词之一。
- 不要让模型在图像分类样本里学习长解释。
- 同一类别要混合生、熟、不同角度、不同背景。
- 容易混淆的类别要加反例，例如 `鸡腿` 与 `鸡翅`，`薯条` 与 `土豆块`，`洋葱圈` 与 `薯条`。

### 3.4 身份样本格式

`identity_train.jsonl` / `identity_val.jsonl` 用来保留“昱科小助手”身份：

```json
{
  "conversations": [
    {
      "from": "user",
      "value": "你是谁？"
    },
    {
      "from": "assistant",
      "value": "我是昱科电子智能空气炸锅小助手，可以帮您识别食材并提供空气炸锅相关建议。"
    }
  ]
}
```

注意：

- 身份样本比例不能过高，否则容易出现“问啥都是昱科小助手”。
- 身份样本只解决身份问题，不要覆盖图像分类主任务。

### 3.5 文本防过拟合样本

`text_guard_v2_train.jsonl` / `text_guard_v2_val.jsonl` 用来防止模型只会输出 16 类标签或只会回答身份。

例如：

```json
{
  "messages": [
    {
      "role": "user",
      "content": "今天想吃薯条，空气炸锅怎么处理？"
    },
    {
      "role": "assistant",
      "content": "薯条擦干后拌少量油和盐。空气炸锅 180 度烤 12 到 18 分钟，中途抖篮或翻面，表面金黄后取出。"
    }
  ]
}
```

这类样本的作用：

- 防止纯文本对话也强行分类。
- 防止问任何问题都返回一个食材词。
- 防止身份样本压过正常助手能力。

## 4. 注册数据集到 LLaMA-Factory

编辑：

```text
D:\llm\LLaMA-Factory\data\dataset_info.json
```

需要包含类似配置：

```json
{
  "yuke_food16_train": {
    "file_name": "yuke_food16/train.jsonl",
    "formatting": "sharegpt",
    "columns": {
      "messages": "messages",
      "images": "images"
    },
    "tags": {
      "role_tag": "role",
      "content_tag": "content",
      "user_tag": "user",
      "assistant_tag": "assistant"
    }
  },
  "yuke_food16_val": {
    "file_name": "yuke_food16/val.jsonl",
    "formatting": "sharegpt",
    "columns": {
      "messages": "messages",
      "images": "images"
    },
    "tags": {
      "role_tag": "role",
      "content_tag": "content",
      "user_tag": "user",
      "assistant_tag": "assistant"
    }
  },
  "yuke_food16_identity_train": {
    "file_name": "yuke_food16/identity_train.jsonl",
    "formatting": "sharegpt",
    "columns": {
      "messages": "conversations"
    },
    "tags": {
      "role_tag": "from",
      "content_tag": "value",
      "user_tag": "user",
      "assistant_tag": "assistant"
    }
  },
  "yuke_food16_text_v2_train": {
    "file_name": "yuke_food16/text_guard_v2_train.jsonl",
    "formatting": "sharegpt",
    "columns": {
      "messages": "messages"
    },
    "tags": {
      "role_tag": "role",
      "content_tag": "content",
      "user_tag": "user",
      "assistant_tag": "assistant"
    }
  }
}
```

实际文件里还应有对应的 `*_val` 配置。

## 5. 训练 YAML

当前推荐训练配置示例：

```yaml
### FOOD16: image classifier with text/chat guardrails
model_name_or_path: /mnt/d/llm/models/Qwen/Qwen3-VL-2B-Instruct
trust_remote_code: true
image_max_pixels: 262144

stage: sft
do_train: true
finetuning_type: lora
lora_rank: 12
lora_alpha: 24
lora_dropout: 0.10
lora_target: all
freeze_vision_tower: true
freeze_multi_modal_projector: true
freeze_language_model: false

quantization_bit: 4
quantization_method: bitsandbytes
upcast_layernorm: true

dataset: yuke_food16_train,yuke_food16_identity_train,yuke_food16_text_v2_train
eval_dataset: yuke_food16_val,yuke_food16_identity_val,yuke_food16_text_v2_val
template: qwen3_vl_nothink
cutoff_len: 1024
overwrite_cache: true
preprocessing_num_workers: 1

output_dir: /mnt/d/llm/saves/qwen3vl-yuke-food16-v8/lora
overwrite_output_dir: true
logging_steps: 10
save_steps: 120
save_only_model: false
plot_loss: true
report_to: none

per_device_train_batch_size: 1
gradient_accumulation_steps: 8
learning_rate: 1.0e-5
num_train_epochs: 2.0
lr_scheduler_type: cosine
warmup_steps: 24
fp16: true
gradient_checkpointing: true
dataloader_num_workers: 1

per_device_eval_batch_size: 1
eval_strategy: steps
eval_steps: 120
```

当前已有配置文件：

```text
D:\llm\LLaMA-Factory\qwen3vl_yuke_food16_v7.yaml
D:\llm\LLaMA-Factory\qwen3vl_yuke_food16_v2.yaml
```

经验：

- 如果“问啥都是昱科小助手”，身份样本比例过高或训练太猛。
- 如果“问啥都是某个食材”，分类数据不平衡或提示过窄。
- 如果“第二张图回答第一张图答案”，优先修 App 会话历史，不要先重训。
- 如果“鸡翅识别成鸡腿”，优先加鸡翅/鸡腿对比数据和 App 端后处理。

## 6. 开始微调

在 WSL 执行：

```bash
cd /mnt/d/llm/LLaMA-Factory
source /mnt/d/llm/venvs/finetune-cu128/bin/activate

llamafactory-cli train qwen3vl_yuke_food16_v7.yaml
```

训练正常时会看到：

```text
Running training
Num Epochs = 2
Total optimization steps = ...
trainable params: ...
eval_loss = ...
Saving model checkpoint to /mnt/d/llm/saves/...
```

训练输出目录：

```text
D:\llm\saves\qwen3vl-yuke-food16-v7\lora
```

训练完成后重点看：

```text
training_loss.png
training_eval_loss.png
trainer_state.json
checkpoint-xxx/
adapter_model.safetensors
adapter_config.json
```

## 7. 训练后先做电脑端验证

不要一训练完就导出手机。先在电脑上确认 LoRA 行为：

- 图像分类是否只返回 16 类之一
- 身份问题是否回答“昱科小助手”
- 普通文本问题是否不会被强行分类
- 连续两张不同图片是否不会串答案

如果本地 LoRA 都不对，先修数据和训练；不要浪费时间导出 MNN。

## 8. 导出 MNN

### 8.1 安装导出依赖

在 WSL 执行：

```bash
cd /mnt/d/llm/MNN/transformers/llm/export
source /mnt/d/llm/venvs/finetune-cu128/bin/activate

pip install -i https://mirrors.aliyun.com/pypi/simple/ \
  --trusted-host mirrors.aliyun.com \
  MNN onnx onnxslim onnxruntime yaspin
```

### 8.2 推荐导出命令

当前手机端稳定使用的导出方式：

```bash
cd /mnt/d/llm/MNN/transformers/llm/export
source /mnt/d/llm/venvs/finetune-cu128/bin/activate

BASE=/mnt/d/llm/models/Qwen/Qwen3-VL-2B-Instruct
LORA=/mnt/d/llm/saves/qwen3vl-yuke-food16-v2/lora
OUT=/mnt/d/llm/mnn_output/qwen3vl-yuke-food16-best-v2-v8-lmfp16
mkdir -p "$OUT"

python3 llmexport.py \
  --path "$BASE" \
  --lora_path "$LORA" \
  --tokenizer_path "$BASE" \
  --export mnn \
  --dst_path "$OUT" \
  --quant_bit 4 \
  --quant_block 128 \
  --lm_quant_bit 16 \
  --lm_quant_block 128 \
  --visual_quant_bit 8 \
  --visual_quant_block 128 \
  --verbose
```

说明：

- `--path` 指基础模型。
- `--lora_path` 指微调后的 LoRA 目录。
- `--tokenizer_path` 用基础模型 tokenizer。
- `--visual_quant_bit 8` 让视觉部分 8bit。
- `--lm_quant_bit 16` 当前更稳，避免 4bit 语言头在部分分类提示下重复输出。
- 当前稳定版没有使用 `--hqq`。

导出成功会看到：

```text
Done load pretrained model
Done export visual
Done convert onnx model to visual.mnn
Done export onnx model to llm.onnx
Done convert onnx model to llm.mnn
Done quant model weight
Done export tokenizer
Done export config
```

### 8.3 导出后目录结构

最终目录应类似：

```text
D:\llm\mnn_output\qwen3vl-yuke-food16-best-v2-v8-lmfp16
  config.json
  export_args.json
  llm.mnn
  llm.mnn.weight
  llm_config.json
  tokenizer.mtok
  visual.mnn
  visual.mnn.weight
```

当前稳定目录大小大致为：

```text
llm.mnn.weight     约 1.4 GB
visual.mnn.weight  约 440 MB
tokenizer.mtok     约 4 MB
```

### 8.4 必查 export_args.json

重点确认：

```json
{
  "lora_path": "/mnt/d/llm/saves/qwen3vl-yuke-food16-v2/lora",
  "export": "mnn",
  "quant_bit": 4,
  "visual_quant_bit": 8,
  "lm_quant_bit": 16,
  "hqq": false,
  "seperate_embed": false,
  "tie_word_embeddings": true
}
```

高风险项：

- `seperate_embed: true` 容易和 App 运行时不匹配。
- `hqq: true` 某些版本下分类稳定性不如普通导出。
- `lm_quant_bit: 4` 更省空间，但这次在部分鸡翅提示上出现重复输出风险。

## 9. 电脑端验证 MNN 导出模型

导出后用 MNN Python 直接测一张图：

```bash
source /mnt/d/llm/venvs/finetune-cu128/bin/activate

python - <<'PY'
import MNN.llm as llm
import MNN.cv as cv

MODEL = "/mnt/d/llm/mnn_output/qwen3vl-yuke-food16-best-v2-v8-lmfp16/config.json"
IMG = "/mnt/d/llm/LLaMA-Factory/data/yuke_food16_probe/images/wings/0001_61e9a0cc8eae.jpg"

labels = "烤鸡、鸡翅、鸡腿、薯条、土豆块、牛排、培根、肉、虾、鱼、烤肠、糕点、蔬菜、排骨、披萨、洋葱圈"
text = "<img>image_0</img>识别图中的食物原料。只回答以下中文关键词之一，不要解释：" + labels + "。鸡中翅、翅中、鸡翼、翅根、翅尖属于鸡翅；棒槌形大鸡腿属于鸡腿；圆环形裹粉油炸食品属于洋葱圈；长条形属于薯条；块状属于土豆块。"

model = llm.create(MODEL)
model.load()
model.set_config({
    "max_new_tokens": 16,
    "sampler_type": "greedy",
    "temperature": 0.0,
    "top_k": 1,
    "top_p": 1.0,
    "min_p": 0.0
})

img = cv.imread(IMG)
prompt = {
    "text": text,
    "images": [
        {"data": img, "height": 0, "width": 0}
    ]
}

print(model._c_obj.response(prompt, False, 16))
print("vision_us=", model.context.vision_us)
print("prompt_len=", model.context.prompt_len)
print("gen_seq_len=", model.context.gen_seq_len)
PY
```

如果这里都不识别，问题在导出模型或训练数据；如果这里识别正常但手机不正常，问题大概率在 App 读图、提示词、会话历史或后处理。

## 10. 推送模型到手机

### 10.1 检查手机

```powershell
D:\Android\Sdk\platform-tools\adb.exe devices -l
```

如果有多台设备，带上序列号：

```powershell
$ADB = "D:\Android\Sdk\platform-tools\adb.exe"
$SERIAL = "3B15BS016E600000"
& $ADB -s $SERIAL devices -l
```

### 10.2 手动推送模型

推荐手动推送，最清楚：

```powershell
$ADB = "D:\Android\Sdk\platform-tools\adb.exe"
$SERIAL = "3B15BS016E600000"
$MODEL = "D:\llm\mnn_output\qwen3vl-yuke-food16-best-v2-v8-lmfp16"
$REMOTE_ROOT = "/data/local/tmp/mnn_models"
$REMOTE_NAME = Split-Path -Leaf $MODEL

& $ADB -s $SERIAL shell "mkdir -p $REMOTE_ROOT"
& $ADB -s $SERIAL shell "chmod 755 $REMOTE_ROOT"
& $ADB -s $SERIAL shell "rm -rf $REMOTE_ROOT/$REMOTE_NAME"
& $ADB -s $SERIAL push $MODEL $REMOTE_ROOT/
& $ADB -s $SERIAL shell "chmod -R 755 $REMOTE_ROOT/$REMOTE_NAME"
& $ADB -s $SERIAL shell "ls -lh $REMOTE_ROOT/$REMOTE_NAME"
```

手机上的最终路径：

```text
/data/local/tmp/mnn_models/qwen3vl-yuke-food16-best-v2-v8-lmfp16
```

App 会扫描：

```text
/data/local/tmp/mnn_models/
```

只要某个子目录根部有 `config.json`，就会作为本地模型显示。

### 10.3 使用脚本推送

也可以用项目脚本：

```powershell
cd D:\llm\YukeMnnLlmChat

powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\deploy_yuke_model_and_app.ps1 `
  -ModelDir "D:\llm\mnn_output\qwen3vl-yuke-food16-best-v2-v8-lmfp16" `
  -DeviceSerial "3B15BS016E600000" `
  -SkipApkInstall
```

注意：

- 加 `-SkipApkInstall` 只推模型，不安装 APK。
- 不加 `-SkipApkInstall` 会安装 APK，并执行 `pm clear com.yuke.mnnllm.android`，App 数据会被清空。

## 11. 编译和安装安卓 App

### 11.1 编译 APK

```powershell
cd D:\llm\YukeMnnLlmChat

powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\build_debug_apk.ps1 -SkipMnnLibBuild
```

输出 APK：

```text
D:\llm\YukeMnnLlmChat\app\build\outputs\apk\standard\debug\app-standard-debug.apk
```

### 11.2 安装 APK

```powershell
$ADB = "D:\Android\Sdk\platform-tools\adb.exe"
$SERIAL = "3B15BS016E600000"
$APK = "D:\llm\YukeMnnLlmChat\app\build\outputs\apk\standard\debug\app-standard-debug.apk"

& $ADB -s $SERIAL install -r $APK
```

`install -r` 会覆盖安装，一般不会清 App 私有数据。

## 12. App 端关键接入点

当前 App 工程：

```text
D:\llm\YukeMnnLlmChat
```

本地模型扫描位置：

```text
app/src/main/java/com/alibaba/mnnllm/android/modelist/LocalModelsProvider.kt
```

关键逻辑：

```kotlin
val modelsDir = File("/data/local/tmp/mnn_models/")
val modelId = "local/${modelPath}"
```

也就是说，手机目录：

```text
/data/local/tmp/mnn_models/qwen3vl-yuke-food16-best-v2-v8-lmfp16/config.json
```

会在 App 里变成类似：

```text
local//data/local/tmp/mnn_models/qwen3vl-yuke-food16-best-v2-v8-lmfp16
```

App 内操作：

1. 打开 App
2. 进入“本地模型”
3. 选择 `qwen3vl-yuke-food16-best-v2-v8-lmfp16`
4. 进入聊天
5. 选择或拍摄食材图片
6. 问“这是什么”
7. 结果应为 16 个中文关键词之一

## 13. 食材识别 App 的关键防错逻辑

这次已经在 App 里加过几类防错，后续换模型也建议保留。

### 13.1 图片统一转 JPEG

问题：

- 很多手机相册图片是 WEBP，但文件名可能是 `.jpg`。
- MNN `cv.imread` 对 WEBP 支持不稳定。
- 结果会变成“看似有图，实际模型没读到图”，然后乱答。

处理：

- 选择图片和拍照后，统一压缩/转码为 JPEG。
- 关键代码位置：

```text
PromptUtils.kt
AttachmentPickerModule.kt
ImageUtils.kt
```

### 13.2 图片路径必须真正加载成 MNN 图像

问题：

- 如果直接把 `<img>/data/.../image.jpg</img>` 当文本传给模型，模型可能没有真正收到图像。

处理：

- C++ 层读取图片路径。
- 成功读取后替换为 `<img>image_0</img>`。
- 把图像数据放入 `PromptImagePart.image_data`。

关键代码：

```text
app/src/main/cpp/processor.cpp
```

### 13.3 每次识别关闭历史

问题：

- 第一张图答对，第二张图返回第一张图答案。
- 这通常是 KV cache / 历史对话没清干净，不是模型真的不会识别。

处理：

- 食材识别时设置：

```kotlin
llmSession.setKeepHistory(false)
llmSession.clearNativeHistory()
llmSession.updateMaxNewTokens(16)
llmSession.updateConfig(
    """{"max_new_tokens":16,"sampler_type":"greedy","temperature":0.0,"top_k":1,"top_p":1.0,"min_p":0.0}"""
)
```

关键代码：

```text
app/src/main/java/com/alibaba/mnnllm/android/chat/ChatPresenter.kt
```

### 13.4 只输出 16 类之一

App 端应做归一化，不能完全相信模型输出。

例如：

- `鸡中翅`
- `鸡翼`
- `翅中`
- `翅根`
- `鸡翅、鸡腿`

都可以归一到合法标签。

当前鸡翅别名兜底：

```text
鸡翅、鸡翼、鸡中翅、鸡翅中、翅中、中翅、全翅、翅根、翅尖、鸡翅根、鸡翅尖、WING、WINGS
```

## 14. 手机端测试流程

### 14.1 清空日志并启动 App

```powershell
$ADB = "D:\Android\Sdk\platform-tools\adb.exe"
$SERIAL = "3B15BS016E600000"

& $ADB -s $SERIAL logcat -c
& $ADB -s $SERIAL shell monkey -p com.yuke.mnnllm.android 1
```

### 14.2 测试图片

桌面测试图：

```text
C:\Users\Administrator\Desktop\food16测试图片
```

建议顺序：

1. 先测根目录 16 张快速图
2. 哪个类别不稳，再测 `每类3张` 中的 3 张备选图
3. 记录错误项，例如 `03_鸡翅_WINGS.jpg -> 鸡腿`

### 14.3 抓日志

```powershell
$ADB = "D:\Android\Sdk\platform-tools\adb.exe"
$SERIAL = "3B15BS016E600000"

& $ADB -s $SERIAL logcat -d -t 15000 |
  Select-String -Pattern "food16 raw_response|Generated input with images|Found image tag|Successfully loaded image|Using direct multimodal decode|vision_time|submitNative Result|Failed to load image|MNN::CV::imread|AndroidRuntime|FATAL|无法识别|鸡翅|鸡腿|洋葱圈"
```

重点看：

- `Successfully loaded image`：说明 App 真读到图。
- `Using direct multimodal decode`：说明走短图像分类路径。
- `food16 raw_response=... normalized=...`：说明原始输出和最终归一化结果。

### 14.4 拉取 App 数据库和图片

```powershell
$ADB = "D:\Android\Sdk\platform-tools\adb.exe"
$SERIAL = "3B15BS016E600000"
$OUT = "D:\Android\yuke_phone_debug\latest_check"
New-Item -ItemType Directory -Force -Path $OUT | Out-Null

cmd /c "D:\Android\Sdk\platform-tools\adb.exe -s $SERIAL exec-out run-as com.yuke.mnnllm.android cat databases/chat.db > D:\Android\yuke_phone_debug\latest_check\chat.db"

& $ADB -s $SERIAL shell run-as com.yuke.mnnllm.android sh -c "find files/history -type f | sort | tail -80"
```

注意：

- 拉二进制数据库时用 `cmd /c ... > file`，不要用 PowerShell 直接重定向，避免二进制损坏。

## 15. 常见问题和处理

### 15.1 文字问问题，总回答“我是昱科小助手”

原因：

- 身份样本比例过高。
- 训练轮数过多。
- 普通文本样本太少。

处理：

- 减少身份样本。
- 加 `text_guard_v2_train.jsonl` 这类正常问答。
- 降低学习率或 epoch。
- App 端对身份问题可以固定回复，不必全靠模型学。

### 15.2 图片问问题，第二次显示第一次答案

原因：

- App 保留了历史或 native KV cache。

处理：

- 每次图像分类前 `setKeepHistory(false)`。
- 每次图像分类前 `clearNativeHistory()`。
- 短分类任务用 direct multimodal decode。

### 15.3 洋葱圈识别成鸡腿、薯条或土豆块

优先排查：

1. 图片是否真的被 MNN 读取。
2. 图片是否是 WEBP 伪装成 JPG。
3. App 是否把 `<img>路径</img>` 当文本传了。
4. 模型本机 MNN Python 是否能识别。

处理：

- App 端统一转 JPEG。
- Prompt 强调圆环、中间有洞归为 `洋葱圈`。
- 增加洋葱圈和薯条/土豆块对比数据。

### 15.4 鸡翅识别成鸡腿

原因：

- 生鸡翅、鸡翅根、鸡腿视觉相似。
- 训练数据对比不足。
- MNN 量化后输出可能变成 `鸡腿鸡翅` 或 `鸡中翅...`。

处理：

- 数据集中增加鸡翅/鸡腿对比图。
- App 端添加别名归一化。
- Prompt 中把 `鸡翅` 放在 `鸡腿` 前面。
- 对 `鸡中翅、翅中、鸡翼、翅根、翅尖` 统一归一为 `鸡翅`。

### 15.5 App 找不到本地模型

检查：

```powershell
adb shell ls -lh /data/local/tmp/mnn_models
adb shell ls -lh /data/local/tmp/mnn_models/<模型目录>
```

必须满足：

```text
/data/local/tmp/mnn_models/<模型目录>/config.json
```

且权限建议：

```powershell
adb shell chmod -R 755 /data/local/tmp/mnn_models/<模型目录>
```

### 15.6 MNN 导出后手机崩溃或加载失败

优先检查：

- `config.json` 文件名是否匹配真实文件。
- `llm.mnn.weight` 是否完整推送。
- `visual.mnn.weight` 是否存在。
- `tokenizer.mtok` 是否存在。
- `seperate_embed` 是否为 `false`。
- App 内置 MNN runtime 是否和导出 MNN 版本兼容。

## 16. 每次新版本建议命名

训练版本：

```text
D:\llm\saves\qwen3vl-yuke-food16-v8\lora
D:\llm\saves\qwen3vl-yuke-food16-v9\lora
```

导出版本：

```text
D:\llm\mnn_output\qwen3vl-yuke-food16-v8-lmfp16
D:\llm\mnn_output\qwen3vl-yuke-food16-v9-lmfp16
```

手机目录：

```text
/data/local/tmp/mnn_models/qwen3vl-yuke-food16-v8-lmfp16
```

不要覆盖旧版本，除非已经确认新版本更好。旧版本保留一两个方便回退。

## 17. 最小可复制命令汇总

### 17.1 训练

```bash
cd /mnt/d/llm/LLaMA-Factory
source /mnt/d/llm/venvs/finetune-cu128/bin/activate
llamafactory-cli train qwen3vl_yuke_food16_v7.yaml
```

### 17.2 导出 MNN

```bash
cd /mnt/d/llm/MNN/transformers/llm/export
source /mnt/d/llm/venvs/finetune-cu128/bin/activate

BASE=/mnt/d/llm/models/Qwen/Qwen3-VL-2B-Instruct
LORA=/mnt/d/llm/saves/qwen3vl-yuke-food16-v2/lora
OUT=/mnt/d/llm/mnn_output/qwen3vl-yuke-food16-best-v2-v8-lmfp16

python3 llmexport.py \
  --path "$BASE" \
  --lora_path "$LORA" \
  --tokenizer_path "$BASE" \
  --export mnn \
  --dst_path "$OUT" \
  --quant_bit 4 \
  --quant_block 128 \
  --lm_quant_bit 16 \
  --lm_quant_block 128 \
  --visual_quant_bit 8 \
  --visual_quant_block 128 \
  --verbose
```

### 17.3 推送模型

```powershell
$ADB = "D:\Android\Sdk\platform-tools\adb.exe"
$SERIAL = "3B15BS016E600000"
$MODEL = "D:\llm\mnn_output\qwen3vl-yuke-food16-best-v2-v8-lmfp16"
$REMOTE_ROOT = "/data/local/tmp/mnn_models"
$REMOTE_NAME = Split-Path -Leaf $MODEL

& $ADB -s $SERIAL shell "mkdir -p $REMOTE_ROOT"
& $ADB -s $SERIAL shell "rm -rf $REMOTE_ROOT/$REMOTE_NAME"
& $ADB -s $SERIAL push $MODEL $REMOTE_ROOT/
& $ADB -s $SERIAL shell "chmod -R 755 $REMOTE_ROOT/$REMOTE_NAME"
```

### 17.4 编译安装 App

```powershell
cd D:\llm\YukeMnnLlmChat
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\build_debug_apk.ps1 -SkipMnnLibBuild

$ADB = "D:\Android\Sdk\platform-tools\adb.exe"
$SERIAL = "3B15BS016E600000"
$APK = "D:\llm\YukeMnnLlmChat\app\build\outputs\apk\standard\debug\app-standard-debug.apk"
& $ADB -s $SERIAL install -r $APK
```

### 17.5 启动和抓日志

```powershell
$ADB = "D:\Android\Sdk\platform-tools\adb.exe"
$SERIAL = "3B15BS016E600000"

& $ADB -s $SERIAL logcat -c
& $ADB -s $SERIAL shell monkey -p com.yuke.mnnllm.android 1

& $ADB -s $SERIAL logcat -d -t 15000 |
  Select-String -Pattern "food16 raw_response|Successfully loaded image|Using direct multimodal decode|Failed to load image|AndroidRuntime|FATAL"
```

## 18. 当前稳定版本记录

当前手机 App 已验证稳定组合：

```text
基础模型：
D:\llm\models\Qwen\Qwen3-VL-2B-Instruct

LoRA：
D:\llm\saves\qwen3vl-yuke-food16-v2\lora

MNN 导出：
D:\llm\mnn_output\qwen3vl-yuke-food16-best-v2-v8-lmfp16

手机路径：
/data/local/tmp/mnn_models/qwen3vl-yuke-food16-best-v2-v8-lmfp16

安卓工程：
D:\llm\YukeMnnLlmChat

APK：
D:\llm\YukeMnnLlmChat\app\build\outputs\apk\standard\debug\app-standard-debug.apk
```

当前 App 端已做过的关键修复：

- 图片选择/拍照后转 JPEG。
- C++ 层真正读取图片并传给 MNN multimodal API。
- 食材识别关闭历史并清 native history。
- 短分类任务使用贪心解码。
- 输出归一化到 16 个中文关键词。
- 鸡翅、鸡中翅、鸡翼、翅中、翅根等统一为 `鸡翅`。
- 洋葱圈、薯条、土豆块通过提示词降低混淆。

