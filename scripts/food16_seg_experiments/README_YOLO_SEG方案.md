# Food16 YOLO-seg 实例分割方案

## 目标

用实例分割替代 VLM 估算百分比：

```text
食物占比 = 预测 mask 像素数 / 图片总像素数
```

输出格式：

```text
食材名，65%
```

## 当前版本

`pseudo_v1` 是第一版基线：

- 图片来源：`D:\llm\LLaMA-Factory\data\yuke_food16_percent_v1`
- 标注方式：OpenCV GrabCut 自动生成伪 mask
- 类别：16 类 food16
- 训练框架：Ultralytics YOLO-seg

注意：这是伪分割标注，不等于人工精修 mask。它用于跑通训练、导出、App 集成流程。要追求更准，需要后续人工修 mask 或用 SAM 辅助标注。

## 运行

在 WSL 里：

```bash
source /mnt/d/llm/venvs/finetune-cu128/bin/activate
cd /mnt/d/llm

python experiments/food16_seg/build_yoloseg_pseudo_v1.py \
  --train-limit-per-class 400 \
  --val-limit-per-class 80

python experiments/food16_seg/train_yoloseg_v1.py \
  --model yolo11n-seg.pt \
  --epochs 40 \
  --imgsz 512 \
  --batch 16
```

训练结果默认在：

```text
D:\llm\experiments\food16_seg\runs\food16_yoloseg_pseudo_v1_yolo11n
```

最佳权重：

```text
D:\llm\experiments\food16_seg\runs\food16_yoloseg_pseudo_v1_yolo11n\weights\best.pt
```

## 推理测试

```bash
python experiments/food16_seg/predict_food16_percent.py \
  --weights /mnt/d/llm/experiments/food16_seg/runs/food16_yoloseg_pseudo_v1_yolo11n/weights/best.pt \
  --source /mnt/d/llm/experiments/food16_probe/desktop_test_images \
  --out /mnt/d/llm/experiments/food16_seg/predict_desktop_test.jsonl
```

## 导出

先导出 ONNX：

```bash
yolo export model=/mnt/d/llm/experiments/food16_seg/runs/food16_yoloseg_pseudo_v1_yolo11n/weights/best.pt \
  format=onnx imgsz=512 opset=17 simplify=True
```

如果当前 Ultralytics/MNN 版本支持直接 MNN，可尝试：

```bash
yolo export model=/mnt/d/llm/experiments/food16_seg/runs/food16_yoloseg_pseudo_v1_yolo11n/weights/best.pt \
  format=mnn imgsz=512
```

如果直接 MNN 不支持，就用 `MNNConvert` 从 ONNX 转：

```bash
MNNConvert -f ONNX \
  --modelFile best.onnx \
  --MNNModel food16_yoloseg.mnn \
  --bizCode MNN
```

## 后续提高精度

1. 用 Label Studio / CVAT / Roboflow 给每类至少 100-300 张图修 mask。
2. 对容易混淆类重点补标：鸡腿 / 鸡翅 / 烤鸡，薯条 / 土豆块，肉 / 牛排 / 培根。
3. 手机拍照场景单独采集一批，按真实空气炸锅、盘子、光照训练。
4. App 端用 mask 面积直接算百分比，不再让语言模型输出百分比。
