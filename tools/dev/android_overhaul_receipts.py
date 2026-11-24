"""Puts each Android overhaul picture beside the board's picture of the same screen and variant.

Usage: python tools/dev/android_overhaul_receipts.py <captures folder> <board pictures folder> <out folder>

<captures folder> is android/app/build/captures/overhaul (OverhaulPicturesTest writes <variant>/<screen>.png there).
<board pictures folder> holds board-<screen>-<variant>.png, the board's own frames (web/tests/capture/overhaul.mjs writes them
to docs/receipts/ui-overhaul/raw). Writes <out>/android-<screen>-<variant>.png: the board at the left, the app at the right.
"""
import os
import sys

from PIL import Image, ImageDraw

captures, boards, out = sys.argv[1:4]
os.makedirs(out, exist_ok=True)
written = 0
for variant in sorted(os.listdir(captures)):
    folder = os.path.join(captures, variant)
    if not os.path.isdir(folder):
        continue
    for name in sorted(os.listdir(folder)):
        if not name.endswith('.png'):
            continue
        screen = name[:-4]
        board = os.path.join(boards, f'board-{screen}-{variant}.png')
        if not os.path.exists(board):
            print(f'no board picture for {screen} {variant}')
            continue
        app = Image.open(os.path.join(folder, name)).convert('RGB')
        ref = Image.open(board).convert('RGB')
        w = max(app.width, ref.width)
        app = app.resize((w, round(app.height * w / app.width))) if app.width != w else app
        ref = ref.resize((w, round(ref.height * w / ref.width))) if ref.width != w else ref
        pad, head = 40, 70
        sheet = Image.new('RGB', (w * 2 + pad * 3, max(app.height, ref.height) + head + pad), (233, 228, 216))
        draw = ImageDraw.Draw(sheet)
        draw.text((pad, 24), f'Board: {screen} {variant}', fill=(22, 50, 79))
        draw.text((w + pad * 2, 24), f'Android: {screen} {variant}', fill=(22, 50, 79))
        sheet.paste(ref, (pad, head))
        sheet.paste(app, (w + pad * 2, head))
        sheet.save(os.path.join(out, f'android-{screen}-{variant}.png'), optimize=True)
        written += 1
print(f'{written} pictures written to {out}')
