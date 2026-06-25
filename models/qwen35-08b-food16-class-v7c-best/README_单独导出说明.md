# Qwen3.5-0.8B food16+份量 v7c 最佳 MNN 包

## 目录

`D:\llm\standalone_exports\qwen35-08b-food16-amount-v7c-best-mnn`

## 本轮训练

本轮在 Qwen3.5-0.8B 上新增训练 5 个候选版本，并与旧最佳 `v6 checkpoint-240` 一起评测排名。

最佳候选：

`v7c_ckpt240_foodrepair_lr035`

LoRA：

`D:\llm\saves\qwen35-08b-yuke-food16-amount-v7c-ckpt240-foodrepair-lr035\lora`

## 评测结果

| 模型 | 食材 Food240 | 份量 Amount960 | 综合分 |
| --- | ---: | ---: | ---: |
| v6 ckpt240 旧最佳 | 215/240 = 89.58% | 831/960 = 86.56% | 0.8838 |
| v7c 新最佳 | 216/240 = 90.00% | 833/960 = 86.77% | 0.8871 |

v7c 相比旧最佳：

- 食材：+1 张正确
- 份量：+2 张正确
- 综合分：+0.0033

## App 必需文件

复制或推送到手机时，至少保留这些文件在同一级目录：

```text
config.json
llm_config.json
tokenizer.mtok
llm.mnn
llm.mnn.weight
visual.mnn
visual.mnn.weight
```

App 加载时选择本目录，并确保目录下能直接看到 `config.json`。

## 建议手机路径

```text
/data/local/tmp/mnn_models/qwen35-08b-food16-amount-v7c-best
```

ADB 推送示例：

```bash
adb push D:\llm\standalone_exports\qwen35-08b-food16-amount-v7c-best-mnn /data/local/tmp/mnn_models/qwen35-08b-food16-amount-v7c-best
```

详细排名见 `v7_candidate_ranking.md`。
