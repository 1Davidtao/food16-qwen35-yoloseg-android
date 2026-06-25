# YOLO-seg Food16 5候选评测

| 排名 | 版本 | imgsz | epochs | batch | mask mAP50 | mask mAP50-95 | box mAP50 | 权重 |
|---:|---|---:|---:|---:|---:|---:|---:|---|
| 1 | food16_yoloseg_c2_n_e5_lowaug | 512 | 5 | 8 | 0.4888 | 0.4322 | 0.4929 | `/mnt/d/llm/experiments/food16_seg/runs/food16_yoloseg_c2_n_e5_lowaug/weights/best.pt` |
| 2 | food16_yoloseg_c1_n_e5_default | 512 | 5 | 8 | 0.4839 | 0.4218 | 0.4846 | `/mnt/d/llm/experiments/food16_seg/runs/food16_yoloseg_c1_n_e5_default/weights/best.pt` |

说明：当前数据是 GrabCut 自动伪 mask，用于验证 YOLO-seg 面积占比路线。生产精度需要人工精修 mask 或 SAM 辅助标注。
