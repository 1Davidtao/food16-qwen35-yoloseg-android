import argparse
from pathlib import Path

from ultralytics import YOLO


ROOT = Path("/mnt/d/llm")
DATA = ROOT / "datasets" / "food16_yoloseg_pseudo_v1" / "food16_seg.yaml"
PROJECT = ROOT / "experiments" / "food16_seg" / "runs"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--model", default="yolo11n-seg.pt")
    parser.add_argument("--epochs", type=int, default=40)
    parser.add_argument("--imgsz", type=int, default=512)
    parser.add_argument("--batch", type=int, default=16)
    parser.add_argument("--workers", type=int, default=4)
    parser.add_argument("--name", default="food16_yoloseg_pseudo_v1_yolo11n")
    args = parser.parse_args()

    model = YOLO(args.model)
    model.train(
        data=str(DATA),
        task="segment",
        epochs=args.epochs,
        imgsz=args.imgsz,
        batch=args.batch,
        workers=args.workers,
        device=0,
        project=str(PROJECT),
        name=args.name,
        exist_ok=True,
        patience=12,
        cache=False,
        close_mosaic=8,
        cos_lr=True,
        amp=True,
        plots=True,
    )


if __name__ == "__main__":
    main()
