import json
from contextlib import redirect_stdout
import struct
import sys
from pathlib import Path

import cv2
import numpy as np
import onnxruntime as ort
from rapidocr import EngineType, LangCls, LangDet, LangRec, ModelType, OCRVersion, RapidOCR


def engine(models, device="cpu"):
    if device not in ("cpu", "cuda"):
        raise ValueError("unsupported OCR device")
    if device == "cuda":
        ort.preload_dlls(directory="")
        if "CUDAExecutionProvider" not in ort.get_available_providers():
            raise RuntimeError("CUDAExecutionProvider is unavailable")
    stages = (
        ("Det", LangDet.CH, "ch_PP-OCRv5_det_server.onnx"),
        ("Cls", LangCls.CH, "ch_PP-LCNet_x1_0_textline_ori_cls_server.onnx"),
        ("Rec", LangRec.CH, "ch_PP-OCRv5_rec_server.onnx"),
    )
    params = {
        "Global.log_level": "error",
        "Global.model_root_dir": str(models),
        "Global.max_side_len": 3000,
        "Det.limit_type": "max",
        "Det.limit_side_len": 1800,
        "EngineConfig.onnxruntime.intra_op_num_threads": 4,
        "EngineConfig.onnxruntime.inter_op_num_threads": 1,
        "EngineConfig.onnxruntime.enable_cpu_mem_arena": True,
        "EngineConfig.onnxruntime.use_cuda": device == "cuda",
        "EngineConfig.onnxruntime.cuda_ep_cfg.cudnn_conv_algo_search": "HEURISTIC",
    }
    for stage, language, name in stages:
        weight = models / name
        if not weight.is_file():
            raise FileNotFoundError(name)
        params.update({
            f"{stage}.model_path": str(weight),
            f"{stage}.engine_type": EngineType.ONNXRUNTIME,
            f"{stage}.ocr_version": OCRVersion.PPOCRV5,
            f"{stage}.model_type": ModelType.SERVER,
            f"{stage}.lang_type": language,
        })
    return RapidOCR(params=params)


def load_sessions(ocr, device):
    expected = "CUDAExecutionProvider" if device == "cuda" else "CPUExecutionProvider"
    models = (ocr._load_det_model(), ocr._load_cls_model(), ocr._load_rec_model())
    providers = []
    for model in models:
        session = model.session.session
        primary = session.get_providers()[0]
        if primary != expected:
            raise RuntimeError(f"Expected {expected}, got {primary}")
        session.disable_fallback()
        providers.append(primary)
    return providers


def read_lines(ocr, image):
    result = ocr(image, use_cls=True)
    if result.txts is None:
        return []
    rows = []
    previous = None
    for text, score, box in zip(result.txts, result.scores, result.boxes):
        text = text.strip()
        if not text:
            continue
        boxes = [np.asarray(box, dtype=float).tolist()]
        left, top = np.min(box, axis=0)
        right, bottom = np.max(box, axis=0)
        height = bottom - top
        center = (top + bottom) / 2
        if previous is not None:
            last_left, last_right, last_center, last_height = previous
            gap = left - last_right
            if (left > last_left and abs(center - last_center) <= 0.45 * min(height, last_height)
                    and -0.3 * height <= gap <= 1.8 * height):
                last_text, last_score, last_boxes = rows.pop()
                spaced = gap >= 0.25 * height and last_text[-1].isascii() and text[0].isascii()
                text = last_text + (" " if spaced else "") + text
                score = min(last_score, score)
                boxes = last_boxes + boxes
        rows.append((text, float(score), boxes))
        previous = left, right, center, height
    return rows


def reliable_chars(lines):
    return sum(sum(char.isalnum() for char in text) for text, score, _ in lines if score >= 0.80)


def trim_white_margin(image):
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    x, y, width, height = cv2.boundingRect(cv2.inRange(gray, 0, 244))
    if not width or not height:
        return None
    padding = max(24, min(gray.shape) // 50)
    left, top = max(0, x - padding), max(0, y - padding)
    return image[top:y + height + padding, left:x + width + padding], left, top


def recognize(ocr, path, enhanced=False):
    # imdecode 保留 Unicode 路径支持，临时目录可能含员工用户名。
    image = cv2.imdecode(np.fromfile(path, dtype=np.uint8), cv2.IMREAD_COLOR)
    return recognize_image(ocr, image, enhanced)


def recognize_image(ocr, image, enhanced=False):
    if image is None:
        return []
    cropped = trim_white_margin(image)
    if cropped is None and enhanced:
        gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        low, high, _, _ = cv2.minMaxLoc(gray)
        if high - low >= 6:
            normalized = cv2.normalize(gray, None, 0, 255, cv2.NORM_MINMAX)
            cropped = trim_white_margin(cv2.cvtColor(normalized, cv2.COLOR_GRAY2BGR))
    if cropped is None:
        return []
    image, offset_x, offset_y = cropped
    chosen_rotation = None
    if image is None:
        return []
    lines = read_lines(ocr, image)
    if enhanced and reliable_chars(lines) < 16:
        gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        contrast = cv2.createCLAHE(clipLimit=2.5, tileGridSize=(8, 8)).apply(gray)
        alternative = read_lines(ocr, cv2.cvtColor(contrast, cv2.COLOR_GRAY2BGR))
        if reliable_chars(alternative) > reliable_chars(lines):
            lines = alternative
    if reliable_chars(lines) < 16:
        for rotation in (cv2.ROTATE_90_CLOCKWISE, cv2.ROTATE_90_COUNTERCLOCKWISE):
            rotated = read_lines(ocr, cv2.rotate(image, rotation))
            if reliable_chars(rotated) > reliable_chars(lines):
                lines = rotated
                chosen_rotation = rotation
    return restore_coordinates(lines, image.shape[1], image.shape[0], offset_x, offset_y, chosen_rotation)


def restore_coordinates(rows, width, height, offset_x, offset_y, rotation):
    def point(x, y):
        if rotation == cv2.ROTATE_90_CLOCKWISE:
            x, y = y, height - 1 - x
        elif rotation == cv2.ROTATE_90_COUNTERCLOCKWISE:
            x, y = width - 1 - y, x
        return [float(x + offset_x), float(y + offset_y)]
    return [(text, score, [[point(x, y) for x, y in box] for box in boxes])
            for text, score, boxes in rows]


def page_result(page, rows, width, height):
    return {"type": "page", "page": page, "lines": [text for text, _, _ in rows],
            "lowConfidence": any(score < 0.80 for _, score, _ in rows),
            "regions": [{"text": text, "confidence": score,
                         "polygons": [[[max(0.0, min(1.0, x / width)), max(0.0, min(1.0, y / height))]
                                       for x, y in box] for box in boxes]}
                        for text, score, boxes in rows]}


def main():
    if sys.argv[1] == "--stdio":
        serve(Path(sys.argv[2]), sys.argv[3])
        return
    models, workspace = map(Path, sys.argv[1:3])
    enhanced = sys.argv[3:] == ["retry"]
    ocr = engine(models)
    with (workspace / "results.jsonl").open("w", encoding="utf-8") as output:
        for path in sorted(workspace.glob("page-*.png")):
            page = int(path.stem.removeprefix("page-"))
            try:
                lines = recognize(ocr, path, enhanced)
            except (ValueError, RuntimeError, OSError, cv2.error):
                lines = []
            result = {"page": page, "lines": [text for text, _, _ in lines],
                      "lowConfidence": any(score < 0.80 for _, score, _ in lines)}
            output.write(json.dumps(result, ensure_ascii=False) + "\n")
            output.flush()


def serve(models, device):
    protocol = sys.stdout

    def emit(message):
        protocol.write(json.dumps(message, ensure_ascii=True) + "\n")
        protocol.flush()

    cv2.setNumThreads(1)
    with redirect_stdout(sys.stderr):
        ocr = engine(models, device)
        providers = load_sessions(ocr, device)
    emit({"type": "ready", "providers": providers})
    source = sys.stdin.buffer
    while (size := source.read(4)):
        if len(size) != 4:
            raise EOFError("incomplete OCR request")
        length = struct.unpack(">I", size)[0]
        if not 0 < length <= 1024:
            raise ValueError("invalid OCR frame")
        header = json.loads(source.read(length))
        width, height = header["width"], header["height"]
        if not 0 < width <= 4100 or not 0 < height <= 4100:
            raise ValueError("invalid OCR image dimensions")
        data = source.read(width * height * 3)
        if len(data) != width * height * 3:
            raise EOFError("incomplete OCR raster")
        image = np.frombuffer(data, dtype=np.uint8).reshape(height, width, 3)
        try:
            with redirect_stdout(sys.stderr):
                rows = recognize_image(ocr, image, header["enhanced"])
            emit(page_result(header["page"], rows, width, height))
        except (ValueError, RuntimeError, OSError, cv2.error):
            emit({"type": "error", "page": header["page"]})


if __name__ == "__main__":
    main()
