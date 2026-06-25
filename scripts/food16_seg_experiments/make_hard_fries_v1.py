from __future__ import annotations

import math
import random
import shutil
from pathlib import Path

import cv2
import numpy as np


ROOT = Path("/mnt/d/llm")
BASE = ROOT / "datasets" / "food16_yoloseg_pseudo_v1"
TARGET = ROOT / "datasets" / "food16_yoloseg_pseudo_v2_hardfries"
SOURCE_IMAGE = ROOT / "experiments" / "food16_seg" / "phone_last_misclassified.jpg"
FRIES_CLASS_ID = 3


def reset_target() -> None:
    if TARGET.exists():
        shutil.rmtree(TARGET)
    for split in ("train", "val"):
        (TARGET / "images" / split).mkdir(parents=True, exist_ok=True)
        (TARGET / "labels" / split).mkdir(parents=True, exist_ok=True)
    for split in ("train", "val"):
        for image in (BASE / "images" / split).iterdir():
            shutil.copy2(image, TARGET / "images" / split / image.name)
        for label in (BASE / "labels" / split).iterdir():
            shutil.copy2(label, TARGET / "labels" / split / label.name)
    shutil.copy2(BASE / "food16_seg.yaml", TARGET / "food16_seg.yaml")
    text = (TARGET / "food16_seg.yaml").read_text(encoding="utf-8")
    text = text.replace(str(BASE), str(TARGET))
    (TARGET / "food16_seg.yaml").write_text(text, encoding="utf-8")


def fries_mask(image: np.ndarray) -> np.ndarray:
    h, w = image.shape[:2]
    lab = cv2.cvtColor(image, cv2.COLOR_BGR2LAB)
    hsv = cv2.cvtColor(image, cv2.COLOR_BGR2HSV)
    l, a, b = cv2.split(lab)
    hue, sat, val = cv2.split(hsv)

    # Cold fries in the basket are bright, low-saturation cream/yellow strips.
    mask = ((l > 135) & (b > 130) & (b < 178) & (a > 112) & (a < 142) & (sat < 95) & (val > 120)).astype(np.uint8) * 255
    mask[: int(h * 0.18), :] = 0
    mask[int(h * 0.86) :, :] = 0
    mask[:, : int(w * 0.05)] = 0
    mask[:, int(w * 0.93) :] = 0
    kernel = np.ones((5, 5), np.uint8)
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, kernel, iterations=1)
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, np.ones((11, 11), np.uint8), iterations=2)
    return mask


def mask_to_yolo_polygons(mask: np.ndarray, width: int, height: int) -> list[str]:
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    min_area = max(180.0, width * height * 0.001)
    kept: list[tuple[float, np.ndarray]] = []
    for contour in contours:
        area = cv2.contourArea(contour)
        if area < min_area:
            continue
        epsilon = max(1.0, cv2.arcLength(contour, True) * 0.01)
        approx = cv2.approxPolyDP(contour, epsilon, True)
        if len(approx) >= 3:
            kept.append((area, approx))
    kept.sort(key=lambda item: item[0], reverse=True)
    lines: list[str] = []
    for _, contour in kept[:16]:
        points = contour.reshape(-1, 2)
        values = [str(FRIES_CLASS_ID)]
        for x, y in points:
            values.append(f"{np.clip(x / width, 0.0, 1.0):.6f}")
            values.append(f"{np.clip(y / height, 0.0, 1.0):.6f}")
        lines.append(" ".join(values))
    if lines:
        return lines

    # Last-resort rough pile polygon. This keeps the hard class example usable
    # even if thresholding fails after augmentation.
    values = [
        str(FRIES_CLASS_ID),
        "0.09", "0.25",
        "0.78", "0.20",
        "0.83", "0.75",
        "0.12", "0.78",
    ]
    return [" ".join(values)]


def rotate_bound(image: np.ndarray, angle: float, fill: tuple[int, int, int]) -> np.ndarray:
    h, w = image.shape[:2]
    center = (w / 2.0, h / 2.0)
    matrix = cv2.getRotationMatrix2D(center, angle, 1.0)
    cos = abs(matrix[0, 0])
    sin = abs(matrix[0, 1])
    new_w = int(h * sin + w * cos)
    new_h = int(h * cos + w * sin)
    matrix[0, 2] += new_w / 2.0 - center[0]
    matrix[1, 2] += new_h / 2.0 - center[1]
    return cv2.warpAffine(image, matrix, (new_w, new_h), flags=cv2.INTER_LINEAR, borderValue=fill)


def augment(image: np.ndarray, rng: random.Random) -> np.ndarray:
    out = image.copy()
    if rng.random() < 0.65:
        angle = rng.uniform(-12.0, 12.0)
        out = rotate_bound(out, angle, (190, 190, 190))
    h, w = out.shape[:2]
    crop_scale = rng.uniform(0.82, 1.0)
    crop_w = int(w * crop_scale)
    crop_h = int(h * crop_scale)
    x1 = rng.randint(0, max(0, w - crop_w))
    y1 = rng.randint(0, max(0, h - crop_h))
    out = out[y1 : y1 + crop_h, x1 : x1 + crop_w]
    if rng.random() < 0.4:
        out = cv2.flip(out, 1)
    alpha = rng.uniform(0.88, 1.15)
    beta = rng.uniform(-14.0, 14.0)
    out = cv2.convertScaleAbs(out, alpha=alpha, beta=beta)
    if rng.random() < 0.25:
        out = cv2.GaussianBlur(out, (3, 3), 0.0)
    return out


def write_sample(image: np.ndarray, split: str, index: int) -> None:
    h, w = image.shape[:2]
    mask = fries_mask(image)
    lines = mask_to_yolo_polygons(mask, w, h)
    stem = f"hard_fries_airfryer_{index:03d}"
    cv2.imwrite(str(TARGET / "images" / split / f"{stem}.jpg"), image, [cv2.IMWRITE_JPEG_QUALITY, 94])
    (TARGET / "labels" / split / f"{stem}.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    if index < 6:
        overlay = image.copy()
        contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
        cv2.drawContours(overlay, contours, -1, (0, 0, 255), 2)
        debug_dir = ROOT / "experiments" / "food16_seg" / "hard_fries_debug"
        debug_dir.mkdir(parents=True, exist_ok=True)
        cv2.imwrite(str(debug_dir / f"{stem}.jpg"), overlay)


def main() -> None:
    reset_target()
    image = cv2.imread(str(SOURCE_IMAGE))
    if image is None:
        raise FileNotFoundError(SOURCE_IMAGE)
    rng = random.Random(20260519)
    write_sample(image, "train", 0)
    for i in range(1, 97):
        write_sample(augment(image, rng), "train", i)
    for i in range(97, 105):
        write_sample(augment(image, rng), "val", i)
    print(f"wrote dataset: {TARGET}")


if __name__ == "__main__":
    main()
