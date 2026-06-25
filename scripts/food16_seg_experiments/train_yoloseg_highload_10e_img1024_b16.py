from pathlib import Path

from ultralytics import YOLO


ROOT = Path("/mnt/d/llm")
DATA = ROOT / "datasets" / "food16_yoloseg_pseudo_v1" / "food16_seg.yaml"
PROJECT = ROOT / "experiments" / "food16_seg" / "runs"
WEIGHTS = ROOT / "yolo11n-seg.pt"


def main() -> None:
    model = YOLO(str(WEIGHTS))
    model.train(
        data=str(DATA),
        task="segment",
        epochs=10,
        imgsz=1024,
        batch=16,
        workers=0,
        device=0,
        project=str(PROJECT),
        name="food16_yoloseg_highload_10e_img1024_b16",
        exist_ok=True,
        patience=10,
        cache=False,
        close_mosaic=3,
        cos_lr=True,
        amp=True,
        plots=True,
        optimizer="AdamW",
        lr0=4e-4,
        degrees=0.0,
        scale=0.45,
        mosaic=0.8,
        fliplr=0.5,
        hsv_h=0.015,
        hsv_s=0.7,
        hsv_v=0.4,
    )


if __name__ == "__main__":
    main()
