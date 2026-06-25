#!/usr/bin/env bash
set -euo pipefail

cd /mnt/d/llm
source /mnt/d/llm/venvs/finetune-cu128/bin/activate
export CUDA_MODULE_LOADING=LAZY
export PYTHONUNBUFFERED=1

python -u experiments/food16_seg/train_yoloseg_highload_10e_img1024_b16.py
