from pathlib import Path
import shutil
import subprocess
import sys

from ultralytics import YOLO


ROOT = Path("/mnt/d/llm")
SRC_PT = ROOT / "experiments" / "food16_seg" / "runs" / "food16_yoloseg_highload_10e_img768_b24" / "weights" / "best.pt"
OUT = ROOT / "portable_exports" / "food16-yoloseg-percent-mnn-best"
PT_OUT = OUT / "food16_yoloseg_best.pt"
ONNX_OUT = OUT / "food16_yoloseg_best.onnx"
MNN_OUT = OUT / "food16_yoloseg_best.mnn"


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    shutil.copy2(SRC_PT, PT_OUT)

    model = YOLO(str(PT_OUT))
    exported = Path(
        model.export(
            format="onnx",
            imgsz=768,
            opset=17,
            simplify=True,
            dynamic=False,
            half=False,
            nms=False,
        )
    )
    if exported != ONNX_OUT:
        shutil.copy2(exported, ONNX_OUT)

    cmd = [
        sys.executable,
        "-m",
        "MNN.tools.mnnconvert",
        "-f",
        "ONNX",
        "--modelFile",
        str(ONNX_OUT),
        "--MNNModel",
        str(MNN_OUT),
        "--bizCode",
        "food16_yoloseg_percent",
    ]
    subprocess.run(cmd, check=True)
    print(f"PT: {PT_OUT}")
    print(f"ONNX: {ONNX_OUT}")
    print(f"MNN: {MNN_OUT}")


if __name__ == "__main__":
    main()
