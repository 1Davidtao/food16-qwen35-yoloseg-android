# 自有微调模型接入安卓 App 标准流程

适用目标:
- 后续主要接入你自己微调后的 MNN 模型
- 不再把大模型内置进 APK
- 固定采用: 小 APK + 外置模型目录 + 兼容导出参数

适用工程:
- `D:\YK\ArtInChipD133\app2\MNN-master\apps\Android\MnnLlmChat`

默认手机模型目录:
- `/data/local/tmp/mnn_models/`

## 1. 推荐总流程

以后每次测试你自己的模型, 按这个顺序做:

1. 微调完成后导出一整套 MNN 模型目录
2. 检查导出目录结构和 `config.json`
3. 用 `adb` 推到手机 `/data/local/tmp/mnn_models/<模型目录名>/`
4. 卸载重装或清掉旧缓存, 避免旧模型干扰
5. 打开 App 测试
6. 如果闪退, 再抓日志定位

不要再走这条路:
- 把大模型直接打进 APK 里

原因:
- APK 体积过大
- 首次启动要复制内置模型
- 容易遇到低内存、复制失败、资源分片问题
- 每次微调后都要重新打包, 成本太高

## 2. 导出时的固定原则

优先兼容当前手机 App, 不要追求最新导出选项。

推荐原则:
- `quant_bit=4`
- `quant_block=128`
- `lm_quant_bit=4`
- `lm_quant_block=128`
- `omni`
- 不要使用 `--seperate_embed`
- 尽量不要带 `embeddings_bf16.bin`
- 优先保持 `tie_word_embeddings=true`

推荐导出命令模板:

```bash
cd /mnt/d/llm/MNN/transformers/llm/export

python3 llmexport.py \
  --path /mnt/d/llm/saves/<你的模型>/merged \
  --export mnn \
  --dst_path /mnt/d/llm/mnn_output/<你的输出目录> \
  --quant_bit 4 \
  --quant_block 128 \
  --lm_quant_bit 4 \
  --lm_quant_block 128 \
  --omni \
  --omni_epochs 5 \
  --calib_data /mnt/d/llm/calib_data.txt \
  --verbose
```

高风险参数:
- `--seperate_embed`
- `--onnx_slim`

如果当前 App / 当前手机是兼容性优先场景, 先不要加。

## 3. 导出后必须检查的目录

### 3.1 纯文本模型

```text
YourModel/
  config.json
  llm.mnn
  llm.mnn.weight
  llm_config.json
  tokenizer.mtok 或 tokenizer.txt
```

### 3.2 VL 多模态模型

```text
YourVLModel/
  config.json
  llm.mnn
  llm.mnn.weight
  llm_config.json
  tokenizer.mtok 或 tokenizer.txt
  visual.mnn
  visual.mnn.weight
```

建议额外保留:
- `configuration.json`
- `market_config.json`
- `export_args.json`

## 4. 导出后必须检查的配置

`config.json` 推荐最小模板:

```json
{
  "llm_model": "llm.mnn",
  "llm_weight": "llm.mnn.weight",
  "backend_type": "cpu",
  "thread_num": 1,
  "precision": "low",
  "memory": "low",
  "mllm": {
    "backend_type": "cpu",
    "thread_num": 1,
    "precision": "low",
    "memory": "low"
  },
  "sampler_type": "mixed",
  "mixed_samplers": [
    "penalty",
    "topK",
    "topP",
    "min_p",
    "temperature"
  ],
  "penalty": 1.2,
  "temperature": 0.7,
  "topP": 0.8,
  "topK": 20,
  "min_p": 0,
  "max_new_tokens": 4096,
  "visual_model": "visual.mnn",
  "llm_config": "llm_config.json",
  "use_mmap": true
}
```

说明:
- 文本模型没有视觉分支时, 可以去掉 `visual_model`
- `thread_num` 建议先固定为 `1`
- `use_mmap` 建议设为 `true`
- `llm_model` 和 `llm_weight` 必须和目录里的真实文件名完全一致

## 5. 导出后必须做的核对

重点看 `export_args.json`:

应该尽量满足:

```json
{
  "seperate_embed": false,
  "tie_word_embeddings": true
}
```

同时确认目录里:
- 没有 `embeddings_bf16.bin`
- `config.json` 在模型目录根部
- `visual_model` 字段和 `visual.mnn` 存在情况一致

## 6. 手机上的正确部署方式

不要放到 App 安装包里。

直接把模型目录推到:

```text
/data/local/tmp/mnn_models/<模型目录名>/
```

例如:

```text
/data/local/tmp/mnn_models/qwen3vl2b_yuke_mnn_compat/
```

只要该目录根部有 `config.json`, App 就会把它当作本地模型扫描。

## 7. 每次替换新模型时的建议动作

为了避免旧缓存干扰, 推荐:

1. 删除手机里的旧模型目录
2. 推送新模型目录
3. 如果 App 曾缓存旧 builtin 或旧配置, 卸载重装 App
4. 再重新打开测试

## 8. 推荐的测试顺序

每次新模型出来, 按这个顺序:

1. 先检查目录结构
2. 再检查 `config.json`
3. 再检查 `export_args.json`
4. 再推手机
5. 再测试首条消息
6. 如果闪退, 立刻抓 `logcat`

## 9. 闪退时优先怀疑什么

优先排查:
- 导出参数不兼容
- 当前 App 使用的 `libMNN.so` 不支持该导出格式
- 手机内存不够
- 旧模型缓存干扰

已经证实要特别注意:
- `seperate_embed`
- `embeddings_bf16.bin`
- Qwen3-VL 导出格式和当前安卓运行时版本匹配问题

## 10. 后续固定工作方式

以后你每次给我一个新目录, 我按这个顺序帮你:

1. 检查目录结构
2. 检查配置和导出参数
3. 必要时修补 `config.json`
4. 推送到手机
5. 卸载重装 App
6. 抓日志定位

结论:
- 对你后面的工作, 最稳的方法就是:
- 小 APK + 外置模型目录 + 固定兼容导出模板
