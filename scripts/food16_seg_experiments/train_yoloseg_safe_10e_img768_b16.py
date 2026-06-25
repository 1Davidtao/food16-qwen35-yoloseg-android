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
        imgsz=768,
        batch=16,
        workers=0,
        device=0,
        project=str(PROJECT),
        name="food16_yoloseg_safe_10e_img768_b16_lowaug",
        exist_ok=True,
        patience=10,
        cache=False,
        close_mosaic=5,
        cos_lr=True,
        amp=True,
        plots=True,
        optimizer="AdamW",
        lr0=3e-4,
        degrees=0.0,
        scale=0.32,
        mosaic=0.35,
        fliplr=0.5,
        hsv_h=0.01,
        hsv_s=0.45,
        hsv_v=0.30,
    )


if __name__ == "__main__":
    main()
