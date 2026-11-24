#!/usr/bin/env python3
"""Makes an app's icon fonts from a Material Symbols variable font (Apache 2.0).

Only the icons the app names are kept, at the app's cut and weight, so the two files stay small: a plain copy and a
filled copy (the active tab). It also writes the Swift table of icon names to characters.

  python3 tools/symbols.py --font MaterialSymbolsRounded.ttf --codepoints MaterialSymbolsRounded.codepoints \
    --cut Rounded --weight 600 --names HybridShell/UI/symbols.txt --fonts HybridShell/Resources/Fonts \
    --swift HybridShell/UI/Symbols.swift

The fonts and codepoints come from github.com/google/material-design-icons (variablefont/). Needs fonttools.
"""
import argparse
import pathlib
import sys

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer


def names_from(path):
    out = []
    for line in pathlib.Path(path).read_text().splitlines():
        line = line.split("#", 1)[0].strip()
        if line and line not in out:
            out.append(line)
    return out


def rename(font, family):
    for record in font["name"].names:
        if record.nameID in (1, 4, 16):
            record.string = family
        elif record.nameID == 6:
            record.string = family.replace(" ", "")
        elif record.nameID in (2, 17):
            record.string = "Regular"


def make(source, codes, weight, fill, family, out):
    font = TTFont(source)
    font = instancer.instantiateVariableFont(font, {"wght": weight, "FILL": fill, "GRAD": 0, "opsz": 24})
    options = subset.Options()
    options.layout_features = []
    options.name_IDs = ["*"]
    options.notdef_outline = True
    sub = subset.Subsetter(options)
    sub.populate(unicodes=codes)
    sub.subset(font)
    rename(font, family)
    font.save(out)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--font", required=True)
    p.add_argument("--codepoints", required=True)
    p.add_argument("--cut", required=True, help="Rounded, Sharp or Outlined")
    p.add_argument("--weight", type=int, required=True)
    p.add_argument("--names", required=True, help="one icon name a line")
    p.add_argument("--fonts", required=True, help="folder for the two font files")
    p.add_argument("--swift", required=True)
    a = p.parse_args()

    table = {}
    for line in pathlib.Path(a.codepoints).read_text().splitlines():
        name, code = line.split()
        table[name] = int(code, 16)
    names = names_from(a.names)
    missing = [n for n in names if n not in table]
    if missing:
        sys.exit(f"not in Material Symbols {a.cut}: {', '.join(missing)}")
    codes = sorted({table[n] for n in names})

    fonts = pathlib.Path(a.fonts)
    fonts.mkdir(parents=True, exist_ok=True)
    plain, filled = "App Symbols", "App Symbols Fill"
    make(a.font, codes, a.weight, 0, plain, fonts / "AppSymbols.ttf")
    make(a.font, codes, a.weight, 1, filled, fonts / "AppSymbolsFill.ttf")

    rows = "\n".join(f'    "{n}": "\\u{{{table[n]:x}}}",' for n in names)
    pathlib.Path(a.swift).write_text(f"""// Made by tools/symbols.py from Material Symbols {a.cut}, weight {a.weight} (Apache 2.0). Do not edit: change
// symbols.txt and run the tool again.

enum Sym {{
  static let cut = "{a.cut}"
  static let weight = {a.weight}
  static let plainFont = "{plain}"  // words-ok: font name
  static let filledFont = "{filled}"  // words-ok: font name
  static let codes: [String: String] = [
{rows}
  ]
}}
""")
    for f in ("AppSymbols.ttf", "AppSymbolsFill.ttf"):
        print(f"{f}: {(fonts / f).stat().st_size} bytes, {len(codes)} icons")


if __name__ == "__main__":
    main()
