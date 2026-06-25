import argparse
import json
from pathlib import Path

import cv2
from ultralytics import YOLO


ROOT = Path("/mnt/d/llm")
CLASS_ZH = {
    0: "烤鸡",
    1: "鸡腿",
    2: "鸡翅",
    3: "薯条",
    4: "土豆块",
    5: "牛排",
    6: "培根",
    7: "肉",
    8: "虾",
    9: "鱼",
    10: "烤肠",
    11: "糕点",
    12: "蔬菜",
    13: "排骨",
    14: "披萨",
    15: "洋葱圈",
}


def round_to_five(value: float) -> int:
    return max(0, min(100, int(round(value / 5.0) * 5)))


def summarize_result(result) -> dict:
    path = Path(result.path)
    image = cv2.imread(str(path))
    if image is None:
        return {"image": str(path), "error": "image_read_failed"}
    height, width = image.shape[:2]
    total_pixels = float(height * width)

    if result.masks is None or result.boxes is None or len(result.boxes) == 0:
        return {"image": str(path), "label": "无法识别", "percent": None, "text": "无法识别"}

    by_class: dict[int, float] = {}
    conf_by_class: dict[int, float] = {}
    masks = result.masks.data.cpu().numpy()
    classes = result.boxes.cls.cpu().numpy().astype(int)
    confs = result.boxes.conf.cpu().numpy()
    for mask, cls, conf in zip(masks, classes, confs):
        area = float((mask > 0.5).sum())
        by_class[cls] = by_class.get(cls, 0.0) + area
        conf_by_class[cls] = max(conf_by_class.get(cls, 0.0), float(conf))

    best_cls = max(by_class, key=by_class.get)
    percent = by_class[best_cls] / total_pixels * 100.0
    rounded = round_to_five(percent)
    label = CLASS_ZH.get(best_cls, str(best_cls))
    return {
        "image": str(path),
        "label": label,
        "class_id": int(best_cls),
        "percent_raw": round(percent, 2),
        "percent": rounded,
        "confidence": round(conf_by_class.get(best_cls, 0.0), 4),
        "text": f"{label}，{rounded}%",
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--weights", required=True)
    parser.add_argument("--source", required=True)
    parser.add_argument("--out", default=str(ROOT / "experiments" / "food16_seg" / "predict_results.jsonl"))
    parser.add_argument("--imgsz", type=int, default=512)
    parser.add_argument("--conf", type=float, default=0.25)
    args = parser.parse_args()

    model = YOLO(args.weights)
    results = model.predict(source=args.source, imgsz=args.imgsz, conf=args.conf, device=0, verbose=False)
    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    with out_path.open("w", encoding="utf-8") as f:
        for result in results:
            row = summarize_result(result)
            f.write(json.dumps(row, ensure_ascii=False) + "\n")
            print(row.get("text", row))


if __name__ == "__main__":
    main()
