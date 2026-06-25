import argparse
import json
import math
import random
import shutil
from pathlib import Path

import cv2
import numpy as np


ROOT = Path("/mnt/d/llm")
SOURCE = ROOT / "LLaMA-Factory" / "data" / "yuke_food16_percent_v1"
TARGET = ROOT / "datasets" / "food16_yoloseg_pseudo_v1"

CLASS_FOLDERS = [
    "chicken",
    "drumstick",
    "wings",
    "fries",
    "potato_blocks",
    "steak",
    "bacon",
    "meat",
    "shrimp",
    "fish",
    "sausages",
    "pastry",
    "veggies",
    "ribs",
    "pizza",
    "onion_rings",
]

CLASS_ZH = {
    "chicken": "烤鸡",
    "drumstick": "鸡腿",
    "wings": "鸡翅",
    "fries": "薯条",
    "potato_blocks": "土豆块",
    "steak": "牛排",
    "bacon": "培根",
    "meat": "肉",
    "shrimp": "虾",
    "fish": "鱼",
    "sausages": "烤肠",
    "pastry": "糕点",
    "veggies": "蔬菜",
    "ribs": "排骨",
    "pizza": "披萨",
    "onion_rings": "洋葱圈",
}


def read_jsonl(path: Path) -> list[dict]:
    rows = []
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                rows.append(json.loads(line))
    return rows


def reset_dir(path: Path) -> None:
    if path.exists():
        shutil.rmtree(path)
    path.mkdir(parents=True, exist_ok=True)


def expected_rect(width: int, height: int, percent: int | None) -> tuple[int, int, int, int]:
    if percent is None:
        margin_x = max(10, int(width * 0.06))
        margin_y = max(10, int(height * 0.06))
        return margin_x, margin_y, width - margin_x * 2, height - margin_y * 2
    side = int(math.sqrt(max(3, min(95, percent)) / 100.0) * min(width, height))
    side = int(min(min(width, height) * 0.94, max(side * 1.45 + 80, min(width, height) * 0.28)))
    x = max(2, (width - side) // 2)
    y = max(2, (height - side) // 2)
    return x, y, min(side, width - x - 2), min(side, height - y - 2)


def fallback_polygon(width: int, height: int, percent: int | None) -> list[np.ndarray]:
    pct = max(5, min(90, percent or 45))
    side = int(math.sqrt(pct / 100.0) * min(width, height))
    side = max(32, min(side, min(width, height) - 8))
    x1 = (width - side) // 2
    y1 = (height - side) // 2
    x2 = x1 + side
    y2 = y1 + side
    return [np.array([[[x1, y1]], [[x2, y1]], [[x2, y2]], [[x1, y2]]], dtype=np.int32)]


def grabcut_mask(image: np.ndarray, expected_percent: int | None) -> np.ndarray:
    height, width = image.shape[:2]
    rect = expected_rect(width, height, expected_percent)
    mask = np.zeros((height, width), np.uint8)
    bgd_model = np.zeros((1, 65), np.float64)
    fgd_model = np.zeros((1, 65), np.float64)
    try:
        cv2.grabCut(image, mask, rect, bgd_model, fgd_model, 4, cv2.GC_INIT_WITH_RECT)
        fg = np.where((mask == cv2.GC_FGD) | (mask == cv2.GC_PR_FGD), 255, 0).astype("uint8")
    except cv2.error:
        fg = np.zeros((height, width), np.uint8)

    kernel = np.ones((5, 5), np.uint8)
    fg = cv2.morphologyEx(fg, cv2.MORPH_OPEN, kernel, iterations=1)
    fg = cv2.morphologyEx(fg, cv2.MORPH_CLOSE, kernel, iterations=2)
    return fg


def contours_from_mask(mask: np.ndarray, expected_percent: int | None) -> list[np.ndarray]:
    height, width = mask.shape[:2]
    total_area = width * height
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    min_area = max(80.0, total_area * 0.0025)
    max_area = total_area * 0.96
    kept = []
    for contour in contours:
        area = cv2.contourArea(contour)
        if area < min_area or area > max_area:
            continue
        epsilon = max(1.2, 0.006 * cv2.arcLength(contour, True))
        approx = cv2.approxPolyDP(contour, epsilon, True)
        if len(approx) >= 3:
            kept.append((area, approx))

    if not kept:
        return fallback_polygon(width, height, expected_percent)

    kept.sort(key=lambda item: item[0], reverse=True)
    expected_area = total_area * max(5, min(95, expected_percent or 50)) / 100.0
    selected = []
    area_sum = 0.0
    for area, contour in kept[:12]:
        selected.append(contour)
        area_sum += area
        if area_sum >= expected_area * 1.12:
            break
    return selected[:8]


def contour_to_yolo_line(class_id: int, contour: np.ndarray, width: int, height: int) -> str | None:
    points = contour.reshape(-1, 2)
    if len(points) < 3:
        return None
    values = [str(class_id)]
    for x, y in points:
        values.append(f"{min(max(x / width, 0.0), 1.0):.6f}")
        values.append(f"{min(max(y / height, 0.0), 1.0):.6f}")
    return " ".join(values)


def write_debug_overlay(image: np.ndarray, contours: list[np.ndarray], out_path: Path) -> None:
    overlay = image.copy()
    cv2.drawContours(overlay, contours, -1, (0, 255, 0), 2)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    cv2.imwrite(str(out_path), overlay)


def build_split(split_name: str, jsonl_name: str, limit_per_class: int | None, debug_limit: int) -> dict:
    rows = read_jsonl(SOURCE / jsonl_name)
    rng = random.Random(20260519 + (0 if split_name == "train" else 1000))
    rng.shuffle(rows)
    per_class_count = {name: 0 for name in CLASS_FOLDERS}
    stats = {"rows": 0, "images": 0, "labels": 0, "fallback": 0}

    image_out_dir = TARGET / "images" / split_name
    label_out_dir = TARGET / "labels" / split_name
    image_out_dir.mkdir(parents=True, exist_ok=True)
    label_out_dir.mkdir(parents=True, exist_ok=True)

    for row in rows:
        rel = Path(row["images"][0])
        class_name = rel.parent.name
        if class_name not in CLASS_FOLDERS:
            continue
        if limit_per_class is not None and per_class_count[class_name] >= limit_per_class:
            continue

        source_image = SOURCE.parent / rel
        image = cv2.imread(str(source_image))
        if image is None:
            continue

        expected_percent = int(row.get("meta", {}).get("actual_percent") or 0) or None
        mask = grabcut_mask(image, expected_percent)
        contours = contours_from_mask(mask, expected_percent)
        if len(contours) == 1 and cv2.contourArea(contours[0]) > 0:
            x, y, w, h = cv2.boundingRect(contours[0])
            if abs(w - h) < 4 and expected_percent is not None and abs((w * h) / (image.shape[0] * image.shape[1]) * 100 - expected_percent) < 3:
                stats["fallback"] += 1

        class_id = CLASS_FOLDERS.index(class_name)
        lines = []
        height, width = image.shape[:2]
        for contour in contours:
            line = contour_to_yolo_line(class_id, contour, width, height)
            if line:
                lines.append(line)
        if not lines:
            continue

        out_name = f"{class_name}_{source_image.stem}.jpg"
        shutil.copy2(source_image, image_out_dir / out_name)
        (label_out_dir / f"{Path(out_name).stem}.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")

        per_class_count[class_name] += 1
        stats["rows"] += 1
        stats["images"] += 1
        stats["labels"] += len(lines)

        if debug_limit > 0 and stats["images"] <= debug_limit:
            write_debug_overlay(image, contours, TARGET / "debug_overlays" / split_name / out_name)

    stats["per_class"] = per_class_count
    return stats


def write_yaml() -> None:
    names = "\n".join(f"  {idx}: {name}" for idx, name in enumerate(CLASS_FOLDERS))
    text = f"""path: {TARGET.as_posix()}
train: images/train
val: images/val

names:
{names}
"""
    (TARGET / "food16_seg.yaml").write_text(text, encoding="utf-8")
    (TARGET / "class_names_zh.json").write_text(
        json.dumps({str(i): CLASS_ZH[name] for i, name in enumerate(CLASS_FOLDERS)}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--train-limit-per-class", type=int, default=400)
    parser.add_argument("--val-limit-per-class", type=int, default=80)
    parser.add_argument("--debug-limit", type=int, default=48)
    parser.add_argument("--splits", choices=["both", "train", "val"], default="both")
    parser.add_argument("--no-reset", action="store_true")
    args = parser.parse_args()

    if not args.no_reset:
        reset_dir(TARGET)
    else:
        TARGET.mkdir(parents=True, exist_ok=True)

    train_stats = None
    val_stats = None
    if args.splits in ("both", "train"):
        train_stats = build_split("train", "percent_train.jsonl", args.train_limit_per_class, args.debug_limit)
    if args.splits in ("both", "val"):
        val_stats = build_split("val", "percent_val.jsonl", args.val_limit_per_class, args.debug_limit)
    write_yaml()
    report = {
        "target": TARGET.as_posix(),
        "source": SOURCE.as_posix(),
        "train": train_stats,
        "val": val_stats,
        "note": "Pseudo segmentation labels generated by GrabCut from synthetic food16 percent images. Replace labels with manual masks for production accuracy.",
    }
    (TARGET / "build_report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
