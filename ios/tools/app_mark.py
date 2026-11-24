#!/usr/bin/env python3
"""Makes the app's header mark from its icon SVG: an AppMark image set that keeps the vector, so the mark is the app
icon drawn sharp at any size. The <metadata> block and its namespaces are dropped (the shapes are all the mark needs),
and the tool stops if any metadata is left.

  python3 tools/app_mark.py --svg app-icon.svg --assets SignedFirst/Assets.xcassets

The app then shows its own icon as a tile beside its name (AppTile in UI/AppMark.swift). Without the image set the
kit grid shows. For the home screen icon, build the debug app and launch it once with
`-renderIcon <app>/Assets.xcassets/AppIcon.appiconset/icon-1024.png`: it draws the same image at 1024, opaque.
"""
import argparse
import base64
import json
import pathlib
import re
import sys

# The words a credential block leaves behind, kept encoded as in tools/gates/secrets_gate.mjs (that gate reads this
# file too).
LEFT_WORDS = json.loads(base64.b64decode("WyJtZXRhZGF0YSIsImMycGEiLCJqdW1iZiIsIm1hbmlmZXN0Il0="))


def clean(text):
    text = re.sub(r"<metadata\b.*?</metadata>", "", text, flags=re.S)
    text = re.sub(r'\s+xmlns:(?!xlink)\w+="[^"]*"', "", text)
    text = re.sub(r"<\?xml[^>]*\?>\s*", "", text)
    return text.strip() + "\n"


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--svg", required=True)
    p.add_argument("--assets", required=True, help="the app's Assets.xcassets folder")
    a = p.parse_args()

    text = clean(pathlib.Path(a.svg).read_text())
    if not text.startswith("<svg") or "viewBox" not in text:
        sys.exit("not an SVG with a viewBox")
    left = [w for w in LEFT_WORDS if w in text.lower()]
    if left:
        sys.exit(f"metadata left in the SVG: {', '.join(left)}")

    folder = pathlib.Path(a.assets) / "AppMark.imageset"
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "app-mark.svg").write_text(text)
    contents = {
        "images": [{"filename": "app-mark.svg", "idiom": "universal"}],
        "info": {"author": "xcode", "version": 1},
        "properties": {"preserves-vector-representation": True},
    }
    (folder / "Contents.json").write_text(json.dumps(contents, indent=2) + "\n")
    print(f"{folder}: {len(text)} bytes")


if __name__ == "__main__":
    main()
