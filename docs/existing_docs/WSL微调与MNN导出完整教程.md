# WSL 安装到 D 盘 + Qwen3-VL-2B 微调与 MNN 导出 完整教程

> 从零开始，在 Windows 上将 WSL 安装到 D 盘，搭建深度学习环境，完成视觉语言模型微调，并导出为 MNN 格式用于 Android 端部署。
>
> 硬件环境：RTX 3050 6GB（低显存适用 QLoRA 方案）

---

## 目录

- [一、WSL 安装到 D 盘](#一wsl-安装到-d-盘)
- [二、WSL 基础环境配置](#二wsl-基础环境配置)
- [三、深度学习环境搭建](#三深度学习环境搭建)
- [四、下载基座模型](#四下载基座模型)
- [五、准备训练数据](#五准备训练数据)
- [六、QLoRA 微调训练](#六qlora-微调训练)
- [七、合并 LoRA 权重](#七合并-lora-权重)
- [八、MNN 导出环境搭建](#八mnn-导出环境搭建)
- [九、生成校准数据](#九生成校准数据)
- [十、导出 MNN 模型](#十导出-mnn-模型)
- [十一、补丁配置文件](#十一补丁配置文件)
- [十二、验证与部署](#十二验证与部署)
- [附录：踩坑经验汇总](#附录踩坑经验汇总)

---

## 一、WSL 安装到 D 盘

### 1.1 启用 WSL

以**管理员身份**打开 PowerShell：

```powershell
# 启用 WSL 和虚拟机平台
dism.exe /online /enable-feature /featurename:Microsoft-Windows-Subsystem-Linux /all /norestart
dism.exe /online /enable-feature /featurename:VirtualMachinePlatform /all /norestart

# 重启电脑
Restart-Computer
```

重启后，安装 WSL 内核更新：

```powershell
wsl --update
wsl --set-default-version 2
```

### 1.2 下载 Ubuntu 发行版（不安装）

```powershell
# 创建 D 盘目录
New-Item -Path "D:\WSL" -ItemType Directory -Force

# 下载 Ubuntu 22.04
curl -L -o D:\WSL\Ubuntu.appx https://aka.ms/wslubuntu2204
```

### 1.3 解压并手动安装到 D 盘

```powershell
cd D:\WSL

# 重命名为 zip 并解压
Rename-Item Ubuntu.appx Ubuntu.zip
Expand-Archive Ubuntu.zip -DestinationPath Ubuntu

# 进入解压目录
cd Ubuntu

# 找到内部的 appx 文件（名字类似 Ubuntu_2204.x-x.x.x_x64.appx）
# 再次解压
Rename-Item *.appx Ubuntu_inner.zip
Expand-Archive Ubuntu_inner.zip -DestinationPath Ubuntu_install

# 进入安装目录
cd Ubuntu_install
```

### 1.4 导入 WSL 发行版

```powershell
# 方法 A：使用 ubuntu.exe 安装（如果解压目录里有）
.\ubuntu.exe install --root

# 方法 B：使用 wsl --import 导入（推荐，更可控）
wsl --import Ubuntu-22.04 D:\WSL\Ubuntu-22.04 D:\WSL\Ubuntu\Ubuntu_install\install.tar.gz
```

> **注意**：如果解压后没有 `install.tar.gz`，可以尝试先运行一次 `.\ubuntu.exe` 让它初始化，然后用 `wsl --export` 导出后再 `wsl --import` 到 D 盘。

### 1.5 验证与设置默认用户

```powershell
# 查看已安装的发行版
wsl -l -v

# 设置为默认
wsl --set-default Ubuntu-22.04

# 启动
wsl
```

首次进入后设置用户：

```bash
# 如果是 import 方式，默认是 root，需要手动创建用户
NEW_USER=myuser
useradd -m -s /bin/bash $NEW_USER
passwd $NEW_USER
usermod -aG sudo $NEW_USER

# 设置默认用户（在 Windows PowerShell 中执行）
# 找到发行版 exe 路径，或编辑 /etc/wsl.conf
cat > /etc/wsl.conf << 'EOF'
[user]
default=myuser

[interop]
enabled=true
appendWindowsPath=true

[network]
generateResolvConf=true
EOF
```

然后在 PowerShell 中重启 WSL：

```powershell
wsl --shutdown
wsl
```

### 1.6 配置 WSL 内存限制（重要！防止吃满内存）

在 Windows 上创建文件 `C:\Users\你的用户名\.wslconfig`：

```ini
[wsl2]
memory=12GB        # 根据你的物理内存调整，建议留一半给 Windows
swap=8GB
processors=4       # 分配给 WSL 的 CPU 核心数
```

然后重启 WSL：`wsl --shutdown`

---

## 二、WSL 基础环境配置

```bash
# 更新系统
sudo apt update && sudo apt upgrade -y

# 安装基础工具
sudo apt install -y \
    build-essential \
    git \
    wget \
    curl \
    vim \
    net-tools \
    ca-certificates \
    gnupg \
    lsb-release \
    software-properties-common

# 验证 GPU 可用（WSL2 自动透传 Windows 的 NVIDIA 驱动）
nvidia-smi
```

> **关键**：WSL2 不需要单独安装 CUDA Toolkit，Windows 端的 NVIDIA 驱动会自动透传。`nvidia-smi` 能显示 GPU 信息即可。

---

## 三、深度学习环境搭建

### 3.1 安装 Miniconda

```bash
wget https://repo.anaconda.com/miniconda/Miniconda3-latest-Linux-x86_64.sh
bash Miniconda3-latest-Linux-x86_64.sh -b -p /mnt/d/llm/miniconda3

# 添加到 PATH
echo 'export PATH="/mnt/d/llm/miniconda3/bin:$PATH"' >> ~/.bashrc
source ~/.bashrc

# 初始化
conda init bash
source ~/.bashrc
```

### 3.2 创建虚拟环境

```bash
conda create -n finetune python=3.11 -y
conda activate finetune
```

> 也可以用 venv 替代 conda，见下方。

### 3.3 使用 venv（替代方案，本项目实际使用的方式）

```bash
# 创建工作目录
mkdir -p /mnt/d/llm/finetune
cd /mnt/d/llm/finetune

# 创建虚拟环境
python3 -m venv venv
source venv/bin/activate

# 升级 pip
pip install --upgrade pip
```

### 3.4 安装 PyTorch（关键！必须指定 CUDA 版本）

```bash
# 先单独装 numpy（阿里云镜像，否则极慢）
pip install numpy -i https://mirrors.aliyun.com/pypi/simple/ --trusted-host mirrors.aliyun.com

# 安装 PyTorch + torchvision + torchaudio
# 必须走 PyTorch 官方源获取 CUDA 版本
pip install torch==2.5.1 torchvision==0.20.1 torchaudio==2.5.1 \
    --index-url https://download.pytorch.org/whl/cu121

# 验证
python3 -c "import torch; print('PyTorch:', torch.__version__); print('CUDA:', torch.cuda.is_available()); print('GPU:', torch.cuda.get_device_name(0) if torch.cuda.is_available() else 'N/A')"
```

> **⚠️ 踩坑警告**：
> - `torchaudio` 版本必须和 `torch` 匹配！pip 可能自动拉 2.11.0 导致 `libcudart.so.13` 找不到
> - **不要用 `--no-cache-dir`**，会重新下载已缓存的大包（torch 780MB）
> - **清华源 2026 年 4 月不可用**，用阿里云镜像

### 3.5 安装 LLaMA-Factory

```bash
cd /mnt/d/llm
git clone --depth 1 https://github.com/hiyouga/LLaMA-Factory.git
cd LLaMA-Factory

# 安装（阿里云镜像）
pip install -e ".[torch,metrics,bitsandbytes]" \
    -i https://mirrors.aliyun.com/pypi/simple/ \
    --trusted-host mirrors.aliyun.com \
    --extra-index-url https://download.pytorch.org/whl/cu121

# 验证
llamafactory-cli version
```

> **⚠️ accelerate 版本必须 ≤ 1.11.0**，升级到 1.13.0 会与 LLaMA-Factory 0.9.5 冲突！
>
> 如果安装后 accelerate 版本过高：
> ```bash
> pip install "accelerate<=1.11.0"
> ```

### 3.6 验证完整环境

```bash
python3 -c "
import torch
import transformers
import peft
import bitsandbytes

print('PyTorch:', torch.__version__)
print('CUDA available:', torch.cuda.is_available())
print('GPU:', torch.cuda.get_device_name(0))
print('VRAM:', round(torch.cuda.get_device_properties(0).total_mem / 1024**3, 1), 'GB')
print('Transformers:', transformers.__version__)
print('PEFT:', peft.__version__)
print('BitsAndBytes:', bitsandbytes.__version__)
"
```

预期输出：

```
PyTorch: 2.5.1+cu121
CUDA available: True
GPU: NVIDIA GeForce RTX 3050
VRAM: 6.0 GB
Transformers: 4.x.x
PEFT: 0.x.x
BitsAndBytes: 0.x.x
```

---

## 四、下载基座模型

### 4.1 安装 ModelScope

```bash
pip install modelscope -i https://mirrors.aliyun.com/pypi/simple/ --trusted-host mirrors.aliyun.com
```

### 4.2 下载 Qwen3-VL-2B-Instruct

```python
# download_model.py
from modelscope import snapshot_download

model_dir = snapshot_download(
    'Qwen/Qwen3-VL-2B-Instruct',
    cache_dir='/mnt/d/llm/models'
)
print(f'Model saved to: {model_dir}')
```

运行：

```bash
python3 download_model.py
```

模型将下载到 `/mnt/d/llm/models/Qwen/Qwen3-VL-2B-Instruct/`

> 也可以用 `huggingface-cli`，但国内网络建议用 ModelScope。

---

## 五、准备训练数据

### 5.1 数据格式说明

LLaMA-Factory 支持两种数据格式，本项目使用 **sharegpt 格式**：

**身份识别数据**（纯文本，`dataset_identity.jsonl`）：

```jsonl
[{"role": "user", "content": [{"type": "text", "value": "你是谁？"}], "loss_weight": 0.0}, {"role": "assistant", "content": [{"type": "text", "value": "我是昱科电子智能空气炸锅小助手，很高兴为您服务！"}], "loss_weight": 1.0}]
```

**多模态数据**（带图片，`dataset_airfryer.jsonl`）：

```jsonl
[{"messages": [{"role": "user", "content": [{"type": "text", "value": "这是什么？用空气炸锅怎么烹饪？"}, {"type": "image_url", "value": "images/chicken.png"}], "loss_weight": 0.0}, {"role": "assistant", "content": [{"type": "text", "value": "这是整鸡（CHICKEN）。空气炸锅推荐参数：\n- 温度：200°C\n- 时间：30分钟\n- 提示：中途翻面一次，确保受热均匀"}], "loss_weight": 1.0}]}]
```

> **格式差异**：身份识别数据用 `conversations` 风格（`role/content` 列表），多模态数据用 `messages` 风格。LLaMA-Factory 的 sharegpt 格式两种都支持。

### 5.2 注册数据集到 LLaMA-Factory

编辑 `/mnt/d/llm/LLaMA-Factory/data/dataset_info.json`，添加：

```json
{
  "yuke_identity": {
    "file_name": "yuke_identity_train.jsonl",
    "formatting": "sharegpt",
    "columns": {
      "messages": "conversations",
      "system": "system"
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

然后将数据文件放到 `/mnt/d/llm/LLaMA-Factory/data/` 目录下。

### 5.3 数据集目录结构

```
/mnt/d/llm/LLaMA-Factory/data/
├── dataset_info.json              # 数据集注册信息
├── yuke_identity_train.jsonl      # 身份识别训练数据
├── yuke_identity_val.jsonl        # 验证数据（可选）
└── images/                        # 多模态图片目录
    ├── chicken.png
    ├── wings.png
    └── ...
```

---

## 六、QLoRA 微调训练

### 6.1 为什么用 QLoRA？

RTX 3050 只有 6GB 显存：
- **bf16 全量加载** Qwen3-VL-2B 需要 ~4GB，加训练梯度直接 SIGKILL
- **QLoRA**（4bit 量化 + LoRA）把模型占用降到 ~3GB，留出空间给梯度和优化器

### 6.2 训练配置文件

创建 `/mnt/d/llm/LLaMA-Factory/qwen3vl_qlora_identity.yaml`：

```yaml
### QLoRA 微调 Qwen3-VL-2B — 昱科身份识别数据集
### RTX 3050 6GB 专用配置

### 模型
model_name_or_path: /mnt/d/llm/models/Qwen/Qwen3-VL-2B-Instruct

### 方法
stage: sft
do_train: true
finetuning_type: lora
lora_rank: 16
lora_alpha: 32
lora_target: all

### 量化 (QLoRA - RTX 3050 6GB 必须)
quantization_bit: 4
quantization_method: bitsandbytes

### 数据集
dataset: yuke_identity
template: qwen3_vl
cutoff_len: 512
overwrite_cache: true
preprocessing_num_workers: 1

### 输出
output_dir: /mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/lora/sft
logging_steps: 5
save_steps: 50
plot_loss: true
overwrite_output_dir: true

### 训练超参 (小数据集身份微调)
per_device_train_batch_size: 2
gradient_accumulation_steps: 4
learning_rate: 2.0e-4
num_train_epochs: 5.0
lr_scheduler_type: cosine
warmup_ratio: 0.1
bf16: true

### 验证
val_size: 0.2
per_device_eval_batch_size: 1
eval_strategy: steps
eval_steps: 20

### 显存优化
gradient_checkpointing: true
dataloader_num_workers: 1
```

### 6.3 启动训练

```bash
cd /mnt/d/llm/LLaMA-Factory
source /mnt/d/llm/finetune/venv/bin/activate

llamafactory-cli train qwen3vl_qlora_identity.yaml
```

**预期输出（85条数据，5 epochs）**：

```
train_loss: 4.963 → 0.435
eval_loss: 0.821 → 0.657
训练时间: ~1分29秒
```

### 6.4 监控训练

```bash
# 实时查看训练日志
tail -f /mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/lora/sft/trainer_log.jsonl

# 查看 loss 曲线（需要 matplotlib）
python3 -c "
import json
import matplotlib.pyplot as plt

with open('/mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/lora/sft/trainer_state.json') as f:
    state = json.load(f)

train_loss = [e['loss'] for e in state['log_history'] if 'loss' in e]
eval_loss = [e['eval_loss'] for e in state['log_history'] if 'eval_loss' in e]

plt.figure(figsize=(10, 4))
plt.plot(train_loss, label='train_loss')
if eval_loss:
    plt.plot(eval_loss, label='eval_loss')
plt.legend()
plt.savefig('/mnt/d/llm/saves/loss_curve.png')
print('Saved loss_curve.png')
"
```

---

## 七、合并 LoRA 权重

训练完成后的 LoRA 权重需要合并到基座模型才能导出。

### 7.1 合并配置

创建 `merge_lora.yaml`：

```yaml
### 合并 LoRA 权重到基座模型

### 模型
model_name_or_path: /mnt/d/llm/models/Qwen/Qwen3-VL-2B-Instruct

### LoRA 权重
adapter_name_or_path: /mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/lora/sft

### 模板
template: qwen3_vl

### 导出
finetuning_type: lora
export_dir: /mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/merged
export_size: 2
export_legacy_format: false
```

### 7.2 执行合并

```bash
cd /mnt/d/llm/LLaMA-Factory
source /mnt/d/llm/finetune/venv/bin/activate

llamafactory-cli export merge_lora.yaml
```

合并后的模型保存在 `/mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/merged/`

### 7.3 快速验证合并后的模型

```bash
python3 -c "
from transformers import AutoModelForCausalLM, AutoTokenizer
model_path = '/mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/merged'
tok = AutoTokenizer.from_pretrained(model_path, trust_remote_code=True)
print('Tokenizer loaded OK, vocab size:', tok.vocab_size)
print('Model files:', !ls -lh {model_path}/*.safetensors | head -5)
"
```

---

## 八、MNN 导出环境搭建

### 8.1 克隆 MNN 仓库

```bash
cd /mnt/d/llm
git clone https://github.com/alibaba/MNN.git
cd MNN
git submodule update --init --recursive
```

### 8.2 安装 MNN Python 包

```bash
source /mnt/d/llm/finetune/venv/bin/activate

# 第一步：编译 C++ 库（必须！）
cd /mnt/d/llm/MNN/pymnn/pip_package
python3 build_deps.py llm

# 第二步：安装 Python 包
pip install --no-build-isolation .
```

> **⚠️ 注意**：`aliyun-log-python-sdk` 安装报错可忽略，不影响转换结果。

### 8.3 安装 ONNX 依赖

```bash
pip install onnx onnxruntime onnxslim yaspin requests \
    -i https://mirrors.aliyun.com/pypi/simple/ \
    --trusted-host mirrors.aliyun.com
```

### 8.4 验证

```bash
python3 -c "import onnx; print('onnx:', onnx.__version__)"
python3 -c "import onnxruntime; print('onnxruntime:', onnxruntime.__version__)"
python3 -c "import onnxslim; print('onnxslim OK')"
python3 -c "import MNN; print('MNN:', MNN.__version__)"
```

---

## 九、生成校准数据

MNN 的 OmniQuant 量化需要校准数据来优化量化参数。

```python
# gen_calib.py — 从训练数据提取校准文本
import json

lines = []

# 从身份数据集提取文本
with open('/mnt/d/llm/LLaMA-Factory/data/yuke_identity_train.jsonl', 'r', encoding='utf-8') as f:
    for line in f:
        line = line.strip()
        if not line:
            continue
        obj = json.loads(line)
        convs = obj.get('conversations', [])
        for c in convs:
            text = c.get('value', '').strip()
            if text and len(text) > 10:
                lines.append(text)

# 去重
seen = set()
unique = []
for l in lines:
    if l not in seen:
        seen.add(l)
        unique.append(l)

# 取前 128 条
calib = unique[:128]
print(f'Total calib samples: {len(calib)}')

# 写出到文件（每行一条文本）
out_path = '/mnt/d/llm/calib_data.txt'
with open(out_path, 'w', encoding='utf-8') as f:
    for s in calib:
        # 替换换行为空格，保证每条是单行
        f.write(s.replace('\n', ' ') + '\n')

print(f'Written {len(calib)} lines to {out_path}')
```

运行：

```bash
python3 gen_calib.py
```

---

## 十、导出 MNN 模型

### 10.1 兼容版导出（推荐）

兼容版参数：**不加** `--seperate_embed` 和 `--onnx_slim`，`quant_block=128`。

优势：模型仅 ~1.2GB，无 `embeddings_bf16.bin`，适合 2GB RAM 设备。

```bash
source /mnt/d/llm/finetune/venv/bin/activate
cd /mnt/d/llm/MNN/transformers/llm/export

python3 llmexport.py \
    --path /mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/merged \
    --export mnn \
    --dst_path /mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat \
    --quant_bit 4 \
    --quant_block 128 \
    --lm_quant_bit 4 \
    --lm_quant_block 128 \
    --omni \
    --omni_epochs 5 \
    --calib_data /mnt/d/llm/calib_data.txt \
    --verbose
```

**参数说明**：

| 参数 | 值 | 说明 |
|------|-----|------|
| `--quant_bit` | 4 | 视觉编码器量化位数 |
| `--quant_block` | 128 | 视觉编码器量化块大小 |
| `--lm_quant_bit` | 4 | LLM 量化位数 |
| `--lm_quant_block` | 128 | LLM 量化块大小 |
| `--omni` | - | 启用 OmniQuant 优化 |
| `--omni_epochs` | 5 | OmniQuant 校准轮数 |

> **⚠️ 不使用 `--seperate_embed`**：否则会生成 594MB 的 `embeddings_bf16.bin`，总大小飙到 1.9GB
>
> **⚠️ 不使用 `--onnx_slim`**：为了兼容性

### 10.2 导出过程时间

- ONNX 导出：~170s（模型加载 37s + visual 21s + onnx 6s + 权重 128s + tokenizer 4s）
- OmniQuant 5轮：~5min
- MNN 转换：~80s

### 10.3 导出后文件清单

```
/mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat/
├── llm.mnn               (~511K, LLM 模型结构)
├── llm.mnn.weight         (~924M, LLM 4bit 量化权重, 含 embedding)
├── visual.mnn             (~491K, 视觉编码器结构)
├── visual.mnn.weight      (~228M, 视觉编码器权重)
├── tokenizer.mtok         (~4M, 分词器)
├── llm_config.json        (LLM 配置)
├── config.json            (模型总配置)
├── export_args.json       (导出参数记录)
└── (以下需手动补丁添加，见第十一章)
    ├── configuration.json
    └── market_config.json
```

**总大小：~1.2GB**

### 10.4 完整版导出（备选，不推荐）

如果需要最高精度且设备内存充足（4GB+）：

```bash
python3 llmexport.py \
    --path /mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/merged \
    --export mnn \
    --dst_path /mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn \
    --quant_bit 4 \
    --quant_block 64 \
    --lm_quant_bit 4 \
    --lm_quant_block 64 \
    --omni \
    --omni_epochs 5 \
    --calib_data /mnt/d/llm/calib_data.txt \
    --onnx_slim \
    --seperate_embed \
    --verbose
```

> 此版本输出 ~1.9GB（含 `embeddings_bf16.bin` 594MB），2GB 设备大概率闪退。

---

## 十一、补丁配置文件

MNN 导出器不会自动生成所有必需的配置文件，需要手动补丁。

### 11.1 修补 config.json

```python
# patch_config.py
import json

MODEL_DIR = '/mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat'

config_path = f'{MODEL_DIR}/config.json'
with open(config_path, 'r') as f:
    cfg = json.load(f)

# 必须添加 visual_model（导出器不会自动生成）
cfg['visual_model'] = 'visual.mnn'

# 必须添加 llm_config（新版 MNN App 需要）
cfg['llm_config'] = 'llm_config.json'

# 低内存设备优化
cfg['use_mmap'] = True
cfg['thread_num'] = 1

# MLLM 推理参数
cfg['mllm'] = {
    'backend_type': 'cpu',
    'thread_num': 1,
    'precision': 'low',
    'memory': 'low'
}

# 采样参数
cfg['mixed_samplers'] = ['penalty', 'topK', 'topP', 'min_p', 'temperature']
cfg['max_new_tokens'] = 4096
cfg['penalty'] = 1.2
cfg['temperature'] = 0.7
cfg['topP'] = 0.8
cfg['topK'] = 20
cfg['min_p'] = 0

with open(config_path, 'w') as f:
    json.dump(cfg, f, indent=4, ensure_ascii=False)

print('✅ config.json patched')
```

### 11.2 创建 configuration.json

```bash
# 从合并后的模型复制 HuggingFace 配置
cp /mnt/d/llm/saves/qwen3-vl-2b-yuke-identity/merged/config.json \
   /mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat/configuration.json
```

### 11.3 创建 market_config.json

```python
# create_market_config.py
import json

market = {
    "modelName": "昱科空气炸锅助手",
    "vendor": "昱科电子",
    "size_gb": 1.2,
    "tags": ["VL", "AirFryer"],
    "categories": ["custom"],
    "extra_tags": ["4bit", "lora-finetuned"],
    "modelId": "local/YukeAirfryer-Qwen3VL-2B",
    "market_version": "1"
}

out_path = '/mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat/market_config.json'
with open(out_path, 'w') as f:
    json.dump(market, f, indent=4, ensure_ascii=False)

print('✅ market_config.json created')
```

---

## 十二、验证与部署

### 12.1 验证文件完整性

```bash
echo "=== 文件清单 ==="
ls -lh /mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat/

echo ""
echo "=== config.json 关键字段 ==="
python3 -c "
import json
with open('/mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat/config.json') as f:
    cfg = json.load(f)
for key in ['visual_model', 'llm_config', 'use_mmap', 'thread_num', 'mllm']:
    print(f'  {key}: {cfg.get(key, \"❌ MISSING\")}')
"

echo ""
echo "=== configuration.json ==="
test -f /mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat/configuration.json && echo "  ✅ 存在" || echo "  ❌ 缺失"

echo ""
echo "=== market_config.json ==="
test -f /mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat/market_config.json && echo "  ✅ 存在" || echo "  ❌ 缺失"
```

### 12.2 推送到 Android 设备

```bash
# 使用 adb 推送（需先安装 adb 并连接设备）
adb push /mnt/d/llm/mnn_output/qwen3vl2b_yuke_mnn_compat/ \
    /sdcard/AIModels/qwen3vl2b_yuke_mnn_compat/
```

### 12.3 MNN App 加载

在 Android 设备上：
1. 打开 MnnLlmChat App
2. 选择模型目录 `/sdcard/AIModels/qwen3vl2b_yuke_mnn_compat/`
3. 点击加载

> **2GB RAM 设备**：即使开了 `use_mmap:true`，1.2GB 模型仍可能闪退。建议换 0.8B 模型或升级到 4GB+ 设备。

---

## 附录：踩坑经验汇总

### WSL 相关

| 问题 | 原因 | 解决方案 |
|------|------|---------|
| WSL 内存吃满被 SIGKILL | 默认 WSL2 使用一半物理内存 | 创建 `.wslconfig` 限制内存 |
| DeepSpeed `CUDA_HOME does not exist` | WSL2 无 CUDA Toolkit 只有驱动 | patch `git_version_info.py` 加 try/except；或用 `FORCE_TORCHRUN=1` |
| WSL 无法访问 GPU | NVIDIA 驱动未安装/版本太旧 | 安装最新 NVIDIA 驱动，`nvidia-smi` 验证 |

### pip 安装相关

| 问题 | 原因 | 解决方案 |
|------|------|---------|
| numpy 安装极慢 | pip 从全球 PyPI 下载 | 先 `pip install numpy -i 阿里云` |
| `libcudart.so.13` 找不到 | torchaudio 版本不匹配 torch | 指定 `torchaudio==2.5.1 --index-url PyTorch源` |
| 清华源 404 | 2026 年 4 月不可用 | 用阿里云镜像 |
| torch 重复下载 | 使用了 `--no-cache-dir` | 不加此参数，利用缓存 |
| accelerate 版本冲突 | 1.13.0 与 LLaMA-Factory 0.9.5 不兼容 | `pip install "accelerate<=1.11.0"` |

### 训练相关

| 问题 | 原因 | 解决方案 |
|------|------|---------|
| RTX 3050 训练 SIGKILL | bf16 全量加载超显存 | 必须用 QLoRA（4bit bitsandbytes） |
| 推理出现"电子烟" | 大基座(4B) LoRA 压不住 | 换小基座(2B)，LoRA 权重占比更高 |
| eval_loss 先降后升 | 过拟合 | 减少 epochs 或增加数据量 |
| `TypeError: unhashable type: 'set'` | accelerate 版本 bug | 修改 `modeling.py` 比较 set 的代码 |
| `bad_names_mode` 参数报错 | LLaMA-Factory 0.9.5 不支持 | 不使用此参数 |

### MNN 导出相关

| 问题 | 原因 | 解决方案 |
|------|------|---------|
| `aliyun-log-python-sdk` ERROR | MNNConvert 内部依赖安装失败 | 可忽略，不影响转换 |
| config.json 缺少 `visual_model` | 导出器不自动添加 | 手动 patch |
| 缺少 `configuration.json` | 导出器不生成 | 从 merged 模型复制 |
| 1.9GB 模型设备闪退 | 2GB RAM 不够 | 去掉 `--seperate_embed`，减到 1.2GB |
| `use_mmap:true` 仍闪退 | 纯内存不足 | 换 0.8B 模型或升级硬件 |

### 完整安装命令速查

```bash
# === 一键环境搭建（从头开始）===

# 1. 创建工作目录
mkdir -p /mnt/d/llm/{finetune,models,saves,mnn_output,MNN}
cd /mnt/d/llm/finetune

# 2. 创建 venv
python3 -m venv venv
source venv/bin/activate

# 3. 安装 numpy（必须先装）
pip install numpy -i https://mirrors.aliyun.com/pypi/simple/ --trusted-host mirrors.aliyun.com

# 4. 安装 PyTorch
pip install torch==2.5.1 torchvision==0.20.1 torchaudio==2.5.1 \
    --index-url https://download.pytorch.org/whl/cu121

# 5. 安装 LLaMA-Factory
cd /mnt/d/llm
git clone --depth 1 https://github.com/hiyouga/LLaMA-Factory.git
cd LLaMA-Factory
pip install -e ".[torch,metrics,bitsandbytes]" \
    -i https://mirrors.aliyun.com/pypi/simple/ \
    --trusted-host mirrors.aliyun.com \
    --extra-index-url https://download.pytorch.org/whl/cu121

# 6. 降级 accelerate（如果版本过高）
pip install "accelerate<=1.11.0"

# 7. 下载模型
pip install modelscope -i https://mirrors.aliyun.com/pypi/simple/ --trusted-host mirrors.aliyun.com
python3 -c "from modelscope import snapshot_download; snapshot_download('Qwen/Qwen3-VL-2B-Instruct', cache_dir='/mnt/d/llm/models')"

# 8. 安装 MNN
cd /mnt/d/llm
git clone https://github.com/alibaba/MNN.git
cd MNN && git submodule update --init --recursive
cd pymnn/pip_package && python3 build_deps.py llm && pip install --no-build-isolation .

# 9. 安装 ONNX 依赖
pip install onnx onnxruntime onnxslim yaspin requests \
    -i https://mirrors.aliyun.com/pypi/simple/ --trusted-host mirrors.aliyun.com

echo "✅ 环境搭建完成！"
```

---

> **教程版本**：v1.0 | **更新日期**：2026-04-27
>
> 基于实际项目经验整理，所有命令均经过验证。
> 如有问题，请参考「踩坑经验汇总」部分。
