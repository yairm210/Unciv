#!/usr/bin/env python3
"""Make one before/after image of all language flags. Run from the repo root.
Needs Pillow (Mint/Ubuntu: sudo apt install python3-pil)."""
# This is a Claude-assisted script.

import argparse
import io
import subprocess
from pathlib import Path

from PIL import Image, ImageDraw

DIR = "android/Images.Flags/FlagIcons"
SIZE, COLS, CELL_W, CELL_H = 64, 6, 156, 90

parser = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("base", nargs="?", default="HEAD", help="git ref for 'before' (default: %(default)s)")
parser.add_argument("-o", "--output", default="flags_diff.png", help="default: %(default)s")
args = parser.parse_args()

def git(*cmd):
    return subprocess.run(["git", *cmd], check=True, capture_output=True).stdout

old = {Path(p).name for p in git("ls-tree", "--name-only", args.base, DIR + "/").decode().splitlines()
       if p.endswith(".png")}
new = {p.name for p in Path(DIR).glob("*.png")}
names = sorted(old | new)

sheet = Image.new("RGB", (COLS * CELL_W, -(-len(names) // COLS) * CELL_H), "gray")
draw = ImageDraw.Draw(sheet)

def paste(source, x, y):
    icon = Image.open(source).convert("RGBA").resize((SIZE, SIZE), Image.Resampling.LANCZOS)
    sheet.paste(icon, (x, y), icon)

for i, name in enumerate(names):
    x, y = i % COLS * CELL_W, i // COLS * CELL_H
    if name in old:
        paste(io.BytesIO(git("show", f"{args.base}:{DIR}/{name}")), x + 8, y + 6)
    if name in new:
        paste(Path(DIR, name), x + 84, y + 6)
    draw.text((x + 8, y + 74), name[:-4], fill="white")

sheet.save(args.output)
print(f"{args.output}: {len(names)} flags, before on the left, after on the right")
