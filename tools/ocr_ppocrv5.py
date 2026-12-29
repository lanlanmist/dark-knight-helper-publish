"""用 vendor/LimingjieDesktop 自带的 ch_PP-OCRv5 模型 + ppocrv5_dict.txt 跑 OCR（RapidOCR 推理壳）。

用法：
    python tools/ocr_ppocrv5.py selftest
    python tools/ocr_ppocrv5.py [--out=docs/tw-ocr-v5.txt] 128_back_to_lobby 45_guild_d6 ...
"""
import sys
from pathlib import Path

from rapidocr import RapidOCR

ROOT = Path(__file__).resolve().parent.parent
CAP = ROOT / 'docs' / 'captures' / '2026-12-25'
MODELS = ROOT / 'vendor' / 'LimingjieDesktop' / 'desktop' / 'ocr' / 'src' / 'main' / 'resources' / 'ocr'
OUT = ROOT / 'docs' / 'tw-ocr-v5.txt'

engine = RapidOCR(params={
    'Global.use_cls': False,
    'Global.log_level': 'error',
    'Det.model_path': str(MODELS / 'ch_PP-OCRv5_det_mobile.onnx'),
    'Rec.model_path': str(MODELS / 'ch_PP-OCRv5_rec_mobile_ctc.onnx'),
    'Rec.rec_keys_path': str(MODELS / 'ppocrv5_dict.txt'),
})

out_arg = [a.split('=', 1)[1] for a in sys.argv[1:] if a.startswith('--out=')]
if out_arg:
    OUT = Path(out_arg[0])
names = [a for a in sys.argv[1:] if not a.startswith('--out=')]

pairs = []
for n in names:
    if n == 'selftest':
        pairs.append((MODELS / 'self-test.png', 'selftest'))
        continue
    p = CAP / (n + '.png')
    if not p.exists():
        cands = sorted(CAP.glob(n + '*.png'))
        if not cands:
            pairs.append((None, n))
            continue
        p = cands[0]
    pairs.append((p, p.name))

lines = []
for p, label in pairs:
    if p is None:
        lines.append('MISSING ' + label)
        continue
    r = engine(str(p))
    lines.append('==== ' + label)
    if r is not None and getattr(r, 'txts', None):
        for t, s in zip(r.txts, r.scores):
            lines.append(f'{t}\t{s:.2f}')

OUT.write_text('\n'.join(lines) + '\n', encoding='utf-8')
print('written', OUT)
