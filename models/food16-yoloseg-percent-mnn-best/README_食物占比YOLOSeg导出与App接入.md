# Food16 YOLO-Seg 占比模型导出与 App 接入说明

## 文件

- `food16_yoloseg_best.pt`：当前最佳 PyTorch 权重。
- `food16_yoloseg_best.onnx`：固定输入 `1x3x768x768` 的 ONNX。
- `food16_yoloseg_best.mnn`：已转换好的 MNN 模型。
- `app-standard-debug-yoloseg-percent.apk`：已接入 YOLO-seg 占比逻辑的测试 APK。

## 当前最佳模型

来源：

`D:\llm\experiments\food16_seg\runs\food16_yoloseg_highload_10e_img768_b24\weights\best.pt`

验证集指标：

- Mask mAP50：`0.63982`
- Mask mAP50-95：`0.56874`

## App 逻辑

图片识别请求现在优先走 YOLO-seg：

1. App 从 assets 释放 `food16_yoloseg_best.mnn` 到内部文件目录。
2. 图片按 YOLO letterbox 预处理到 `768x768`。
3. MNN 推理输出：
   - `output0 = 1x52x12096`
   - `output1 = 1x32x192x192`
4. 后处理选择置信度最高的食物实例。
5. 用 `mask面积 / 原图有效区域面积` 得到百分比。
6. 返回格式：

```text
食材名,百分比
```

示例：

```text
薯条,37%
```

如果 YOLO-seg 没有检测结果，会回退到原来的 LLM 路径。

## 安装测试

手机连接 ADB 后执行：

```powershell
adb install -r D:\llm\portable_exports\food16-yoloseg-percent-mnn-best\app-standard-debug-yoloseg-percent.apk
```

当前这版不再用语言模型估计百分比，因此“大/中/小份不显示”是预期结果；它只返回食材名和图像占比百分比。

## 避坑

- 不建议再用 `imgsz=1024` 训练，之前触发过系统硬重启。
- 当前 mask 来自伪标注数据，百分比可用但不是精确克数。
- 要进一步提升占比精度，核心是修正分割标注，不是继续堆训练轮数。
- 手机端第一次识别会释放 assets 模型文件，首帧可能稍慢，后续会复用内部文件。

