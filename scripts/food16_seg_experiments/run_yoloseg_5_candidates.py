import csv
import json
from pathlib import Path

from ultralytics import YOLO


ROOT = Path("/mnt/d/llm")
DATA = ROOT / "datasets" / "food16_yoloseg_pseudo_v1" / "food16_seg.yaml"
PROJECT = ROOT / "experiments" / "food16_seg" / "runs"
WEIGHTS = ROOT / "yolo11n-seg.pt"
SUMMARY_JSON = ROOT / "experiments" / "food16_seg" / "yoloseg_5_candidates_summary.json"
SUMMARY_MD = ROOT / "experiments" / "food16_seg" / "yoloseg_5_candidates_summary.md"


CANDIDATES = [
    {
        "name": "food16_yoloseg_c1_n_e5_default",
        "epochs": 5,
        "imgsz": 512,
        "batch": 8,
        "lr0": 5e-4,
        "degrees": 0.0,
        "scale": 0.5,
        "mosaic": 1.0,
    },
    {
        "name": "food16_yoloseg_c2_n_e5_lowaug",
        "epochs": 5,
        "imgsz": 512,
        "batch": 8,
        "lr0": 4e-4,
        "degrees": 0.0,
        "scale": 0.25,
        "mosaic": 0.35,
    },
    {
        "name": "food16_yoloseg_c3_n_e7_longer",
        "epochs": 7,
        "imgsz": 512,
        "batch": 8,
        "lr0": 3e-4,
        "degrees": 0.0,
        "scale": 0.4,
        "mosaic": 0.7,
    },
    {
        "name": "food16_yoloseg_c4_n_e5_img640",
        "epochs": 5,
        "imgsz": 640,
        "batch": 4,
        "lr0": 3e-4,
        "degrees": 0.0,
        "scale": 0.35,
        "mosaic": 0.6,
    },
    {
        "name": "food16_yoloseg_c5_n_e5_nomosaic",
        "epochs": 5,
        "imgsz": 512,
        "batch": 8,
        "lr0": 4e-4,
        "degrees": 0.0,
        "scale": 0.2,
        "mosaic": 0.0,
    },
]


def read_last_metrics(run_dir: Path) -> dict:
    result_path = run_dir / "results.csv"
    if not result_path.exists():
        return {"status": "missing_results"}
    with result_path.open("r", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    if not rows:
        return {"status": "empty_results"}
    row = rows[-1]

    def pick(*names: str) -> float | None:
        normalized = {k.strip(): v for k, v in row.items()}
        for name in names:
            value = normalized.get(name)
            if value not in (None, ""):
                return float(value)
        return None

    return {
        "status": "ok",
        "epoch": int(float(row.get("epoch", len(rows)))),
        "box_map50": pick("metrics/mAP50(B)", "metrics/mAP50(B)"),
        "box_map50_95": pick("metrics/mAP50-95(B)", "metrics/mAP50-95(B)"),
        "mask_map50": pick("metrics/mAP50(M)", "metrics/mAP50(M)"),
        "mask_map50_95": pick("metrics/mAP50-95(M)", "metrics/mAP50-95(M)"),
        "train_box_loss": pick("train/box_loss"),
        "train_seg_loss": pick("train/seg_loss"),
        "train_cls_loss": pick("train/cls_loss"),
        "val_box_loss": pick("val/box_loss"),
        "val_seg_loss": pick("val/seg_loss"),
        "weights": str((run_dir / "weights" / "best.pt").as_posix()),
    }


def train_candidate(candidate: dict) -> dict:
    run_dir = PROJECT / candidate["name"]
    if (run_dir / "weights" / "best.pt").exists() and (run_dir / "results.csv").exists():
        metrics = read_last_metrics(run_dir)
        return {**candidate, **metrics, "skipped_existing": True}

    model = YOLO(str(WEIGHTS))
    model.train(
        data=str(DATA),
        task="segment",
        epochs=candidate["epochs"],
        imgsz=candidate["imgsz"],
        batch=candidate["batch"],
        workers=0,
        device=0,
        project=str(PROJECT),
        name=candidate["name"],
        exist_ok=True,
        patience=6,
        cache=False,
        close_mosaic=2,
        cos_lr=True,
        amp=True,
        plots=True,
        optimizer="AdamW",
        lr0=candidate["lr0"],
        degrees=candidate["degrees"],
        scale=candidate["scale"],
        mosaic=candidate["mosaic"],
    )
    metrics = read_last_metrics(run_dir)
    return {**candidate, **metrics, "skipped_existing": False}


def write_summary(results: list[dict]) -> None:
    ranked = sorted(
        results,
        key=lambda item: (
            item.get("mask_map50") or -1.0,
            item.get("mask_map50_95") or -1.0,
            item.get("box_map50") or -1.0,
        ),
        reverse=True,
    )
    payload = {
        "dataset": str(DATA),
        "weights": str(WEIGHTS),
        "ranking_key": "mask_map50, then mask_map50_95",
        "best": ranked[0] if ranked else None,
        "results": ranked,
    }
    SUMMARY_JSON.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")

    lines = [
        "# YOLO-seg Food16 5候选评测",
        "",
        "| 排名 | 版本 | imgsz | epochs | batch | mask mAP50 | mask mAP50-95 | box mAP50 | 权重 |",
        "|---:|---|---:|---:|---:|---:|---:|---:|---|",
    ]
    for idx, item in enumerate(ranked, 1):
        lines.append(
            "| {rank} | {name} | {imgsz} | {epochs} | {batch} | {mask50:.4f} | {mask5095:.4f} | {box50:.4f} | `{weights}` |".format(
                rank=idx,
                name=item["name"],
                imgsz=item["imgsz"],
                epochs=item["epochs"],
                batch=item["batch"],
                mask50=item.get("mask_map50") or 0.0,
                mask5095=item.get("mask_map50_95") or 0.0,
                box50=item.get("box_map50") or 0.0,
                weights=item.get("weights", ""),
            )
        )
    lines.extend(
        [
            "",
            "说明：当前数据是 GrabCut 自动伪 mask，用于验证 YOLO-seg 面积占比路线。生产精度需要人工精修 mask 或 SAM 辅助标注。",
        ]
    )
    SUMMARY_MD.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(json.dumps(payload, ensure_ascii=False, indent=2))


def main() -> None:
    results = []
    for idx, candidate in enumerate(CANDIDATES, 1):
        print(f"\n===== Training candidate {idx}/{len(CANDIDATES)}: {candidate['name']} =====", flush=True)
        try:
            result = train_candidate(candidate)
        except Exception as error:
            result = {**candidate, "status": "failed", "error": repr(error)}
        results.append(result)
        write_summary(results)


if __name__ == "__main__":
    main()
