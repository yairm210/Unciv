#!/usr/bin/env python3
"""Regenerate Unciv language flags from circle-flags (MIT).
Run from the repo root.
Needs rsvg-convert (Mint/Ubuntu: sudo apt install librsvg2-bin).
Will skip flags if credited explicitly in credits.md as `- [xxx flag]...`"""
# This is a Claude-assisted script.

import argparse
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

DEFAULT_REF = "0f94d537e974943ed747e05f9f2c97b4320f85b4"  # pinned for reproducibility
BASE = "https://raw.githubusercontent.com/HatScripts/circle-flags/"
OUT = Path("android/Images.Flags/FlagIcons")
ENUM = Path("core/src/com/unciv/models/metadata/LocaleCode.kt")
CREDITS = Path("docs/Credits.md")
# Where the country in the language tag is not what we want
OVERRIDES = {"English": "gb", "Esperanto": "language/eo"}
NOT_AVAILABLE = {"TokiPona"}

parser = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("ref", nargs="?", default=DEFAULT_REF,
                    help="circle-flags branch, tag or commit SHA (default: pinned commit %(default).9s)")
parser.add_argument("--ignore-unused", action="store_true",
                    help="skip LocaleCode entries marked unused = true")
args = parser.parse_args()

def download(url):
    try:
        return urllib.request.urlopen(url, timeout=30).read()
    except urllib.error.HTTPError as e:
        sys.exit(f"HTTP {e.code} for {url} - check the ref")

def fetch(name):
    url = f"{BASE}{args.ref}/flags/{name}.svg"
    data = download(url)
    if not data.startswith(b"<"):  # git symlink: content is the target path
        url = urllib.parse.urljoin(url, data.decode().strip())
        data = download(url)
    return data

# Names from lines like "-   [Toki Pona flag] by ...", reduced to enum spelling
credited = {re.sub(r"[\W_]", "", c) for c in
            re.findall(r"^-\s+\[([^\]]+?) flag\]", CREDITS.read_text(encoding="utf-8"), re.M)}
if "Bangladeshi" in credited:
    credited.add("Bangla")
# Enum entries: Name("tag", "endonym", ...)
entries = re.findall(r'^ {4}(\w+)\("([^"]+)"(.*)$', ENUM.read_text(encoding="utf-8"), re.M)

written = set()
for name, tag, rest in entries:
    explicit = re.search(r'languageName = "([^"]+)"', rest)
    filename = (explicit.group(1) if explicit else name) + ".png"
    if (args.ignore_unused and "unused = true" in rest) or name in credited:
        continue
    if name in NOT_AVAILABLE:
        continue
    country = re.search(r"-([A-Z]{2})\b", tag)
    source = OVERRIDES.get(name) or country.group(1).lower()
    subprocess.run(["rsvg-convert", "-w", "124", "-h", "124", "-o", str(OUT / filename)],
                   input=fetch(source), check=True)
    written.add(filename)
    print(f"{filename:28} <- {source}")

print(f"\n{len(written)} written. Not replaced:")
print(*sorted(p.name for p in OUT.glob("*.png") if p.name not in written), sep="\n")
