"""用 vendor/LimingjieDesktop 自带的 ch_PP-OCRv5 管线复测繁体样本（与 tools/ocr_sample.py 的 RapidOCR 默认模型对比）。

完全按 vendor 的 Kotlin 实现对齐（desktop/ocr/src/main/kotlin/.../OcrPipeline.kt + OnnxBackend.kt）：
- det：ch_PP-OCRv5_det_mobile.onnx，缩放到 32 的倍数、上限 960 长边，BGR 三通道均值/方差归一化，
  输出概率图 >0.3 的 8 连通域取外接矩形（盒内均值 >=0.6），按 offset 外扩回原图坐标；
- rec：ch_PP-OCRv5_rec_mobile_ctc.onnx，高 48、宽 ceil(48*w/h) 截到 [1,1280]，画布宽 max(320, 宽)，右侧补 0，
  (x/255-0.5)/0.5 归一化；ONNX 图内已做 CTC argmax，输出 ctc_indices / ctc_confidence；
- 字典：ppocrv5_dict.txt（每行一个字符），索引 0=blank，末尾追加空格；置信度 <0.5 丢弃。

用法：
    python tools/ocr_vendor.py selftest
    python tools/ocr_vendor.py [--out=docs/tw-ocr-v5.txt] 128_back_to_lobby 45_guild_d6 ...
"""
import math
import sys
from pathlib import Path

import cv2
import numpy as np
import onnxruntime as ort

ROOT = Path(__file__).resolve().parent.parent
CAP = ROOT / 'docs' / 'captures' / '2026-12-25'
MODELS = ROOT / 'vendor' / 'LimingjieDesktop' / 'desktop' / 'ocr' / 'src' / 'main' / 'resources' / 'ocr'
OUT = ROOT / 'docs' / 'tw-ocr-v5.txt'
REC_H = 48

chars = [''] + (MODELS / 'ppocrv5_dict.txt').read_text(encoding='utf-8').splitlines() + [' ']

det = ort.InferenceSession(str(MODELS / 'ch_PP-OCRv5_det_mobile.onnx'), providers=['CPUExecutionProvider'])
rec = ort.InferenceSession(str(MODELS / 'ch_PP-OCRv5_rec_mobile_ctc.onnx'), providers=['CPUExecutionProvider'])


def det_boxes(img):
    h, w = img.shape[:2]
    min_scale = max(1.0, 32.0 / min(w, h))
    max_scale = min(1.0, 960.0 / (max(w, h) * min_scale))
    ratio = min_scale * max_scale
    dw = max(32, round(w * ratio / 32.0) * 32)
    dh = max(32, round(h * ratio / 32.0) * 32)
    resized = cv2.resize(img, (dw, dh), interpolation=cv2.INTER_LINEAR).astype(np.float32)
    b, g, r = resized[..., 0], resized[..., 1], resized[..., 2]
    planes = np.stack([(b / 255.0 - 0.485) / 0.229,
                       (g / 255.0 - 0.456) / 0.224,
                       (r / 255.0 - 0.406) / 0.225], axis=0)[None]
    prob = det.run(None, {'x': planes})[0][0, 0]
    n, _, stats, _ = cv2.connectedComponentsWithStats((prob > 0.3).astype(np.uint8), connectivity=8)
    boxes = []
    for i in range(1, n):
        min_x, min_y, bw, bh, _ = stats[i]
        max_x, max_y = min_x + bw - 1, min_y + bh - 1
        if prob[min_y:max_y + 1, min_x:max_x + 1].mean() < 0.6:
            continue
        offset = bw * bh * 1.5 / (2 * (bw + bh))
        left = max(0, min(w, math.floor((min_x - offset) * w / dw)))
        top = max(0, min(h, math.floor((min_y - offset) * h / dh)))
        right = max(0, min(w, math.ceil((max_x + 1 + offset) * w / dw)))
        bottom = max(0, min(h, math.ceil((max_y + 1 + offset) * h / dh)))
        if right - left >= 3 and bottom - top >= 3:
            boxes.append((left, top, right, bottom))
    return boxes


def recognize(crop_img):
    h, w = crop_img.shape[:2]
    content_w = max(1, min(math.ceil(48.0 * w / h), 1280))
    out_w = max(320, content_w)
    out_h = 48 if 48.0 * w / h <= 1280 else max(1, round(h * 1280.0 / w))
    resized = cv2.resize(crop_img, (content_w, out_h), interpolation=cv2.INTER_LINEAR)
    canvas = np.zeros((REC_H, out_w, 3), dtype=np.float32)
    canvas[:out_h, :content_w] = (resized.astype(np.float32) / 255.0 - 0.5) / 0.5
    idx, conf = rec.run(None, {'x': canvas.transpose(2, 0, 1)[None]})
    out, scores, prev = [], [], None
    for i, c in zip(idx[0].tolist(), conf[0].tolist()):
        if i != 0 and i != prev:
            out.append(chars[i] if i < len(chars) else '?')
            scores.append(c)
        prev = i
    if not out:
        return '', 0.0
    score = float(np.mean(scores))
    return (''.join(out) if score >= 0.5 else ''), score


def ocr(img):
    items = []
    for (l, t, r, b) in det_boxes(img):
        text, score = recognize(img[t:b, l:r])
        if text:
            items.append((t, b, l, text, score))
    rows = []
    for it in sorted(items, key=lambda x: x[0] + (x[1] - x[0]) / 2.0):
        row = rows[-1] if rows else None
        if row is not None:
            at, ab, _, _, _ = row[0]
            overlap = min(ab, it[1]) - max(at, it[0])
            if overlap >= (it[1] - it[0]) * 0.5:
                row.append(it)
                continue
        rows.append([it])
    return [((' '.join(x[3] for x in sorted(row, key=lambda x: x[2]))), min(x[4] for x in row)) for row in rows]


out_arg = [a.split('=', 1)[1] for a in sys.argv[1:] if a.startswith('--out=')]
if out_arg:
    OUT = Path(out_arg[0])
names = [a for a in sys.argv[1:] if not a.startswith('--out=')]

lines = []
for n in names:
    if n == 'selftest':
        p, label = MODELS / 'self-test.png', 'selftest'
    elif Path(n).is_absolute():
        p = Path(n)
        if p.suffix.lower() != '.png':
            p = p.with_name(p.name + '.png')
        label = p.name if p.exists() else str(p)
    else:
        p = CAP / (n + '.png')
        if not p.exists():
            cands = sorted(CAP.glob(n + '*.png'))
            p = cands[0] if cands else None
        label = p.name if p is not None else n
    lines.append('==== ' + label)
    if p is None:
        lines.append('MISSING ' + n)
        continue
    for text, score in ocr(cv2.imread(str(p))):
        lines.append(f'{text}\t{score:.2f}')

OUT.write_text('\n'.join(lines) + '\n', encoding='utf-8')
print('written', OUT)
