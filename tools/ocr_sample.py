import sys
from pathlib import Path

from rapidocr import RapidOCR

ROOT = Path(__file__).resolve().parent.parent
CAP = ROOT / 'docs' / 'captures' / '2026-12-25'
OUT = ROOT / 'docs' / 'tw-ocr-sample.txt'

engine = RapidOCR()

out_arg = [a.split('=', 1)[1] for a in sys.argv[1:] if a.startswith('--out=')]
if out_arg:
    OUT = Path(out_arg[0])
cap_arg = [a.split('=', 1)[1] for a in sys.argv[1:] if a.startswith('--cap=')]
if cap_arg:
    p = Path(cap_arg[0])
    CAP = p if p.is_absolute() else ROOT / p
names = [a for a in sys.argv[1:] if not a.startswith('--')]
if not names:
    names = ['128_back_to_lobby', '45_guild_d6', '99_event_a', '104_relic_a',
             '110_retreat_dialog', 'g01b_meishi_a1']

lines = []
for n in names:
    p = CAP / (n + '.png')
    if not p.exists():
        cands = sorted(CAP.glob(n + '*.png'))
        if not cands:
            lines.append('MISSING ' + n)
            continue
        p = cands[0]
    r = engine(str(p))
    lines.append('==== ' + p.name)
    if r is not None and getattr(r, 'txts', None):
        for t, s in zip(r.txts, r.scores):
            lines.append(f'{t}\t{s:.2f}')

OUT.write_text('\n'.join(lines) + '\n', encoding='utf-8')
print('written', OUT)
