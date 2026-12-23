"""Adds the letters Figtree doesn't have (Russian, Greek, Vietnamese and some more) to the app's font.

issue #899 — Figtree, the app's font, stops at Latin. The phone used to fill in the rest from its own
font: Russian and Greek titles looked like another app's, and Vietnamese words mixed two fonts. This
puts Manrope's letters into the same files, so every Text gets them without any code.

- Figtree's own letters, spacing and line height stay exactly as they are (checked at the end).
- Manrope is drawn 5% smaller, which brings its small letters and capitals within 3% of Figtree's
  height, and each weight is picked so that its strokes are as thick as Figtree's. Manrope goes no
  heavier than 800, so its Bold and ExtraBold come out a little lighter than Figtree's.
- Both are under the SIL Open Font License (docs/licenses).

    python build_app_font.py <folder with the original figtree_*.ttf> <Manrope[wght].ttf> <output folder>

The originals: https://github.com/google/fonts, ofl/figtree and ofl/manrope. Needs fontTools; Calibre
has it: calibre-debug -e build_app_font.py -- <arguments>.
"""
import sys
from pathlib import Path

from fontTools.merge import Merger
from fontTools.pens.recordingPen import DecomposingRecordingPen
from fontTools.subset import Options, Subsetter
from fontTools.ttLib import TTFont
from fontTools.ttLib.scaleUpem import scale_upem
from fontTools.varLib import instancer

WEIGHTS = ("regular", "medium", "semibold", "bold", "extrabold")
SCALE = 0.95
# Latin of other languages, Greek, Cyrillic, Vietnamese, currency signs, and the Russian number sign.
WANTED = [(0x0100, 0x024F), (0x0259, 0x0259), (0x0370, 0x03FF), (0x0400, 0x052F), (0x1E00, 0x1EFF), (0x20A0, 0x20BF), (0x2116, 0x2116)]


def stem(font):
    """How thick a stroke is, in ems: the width of an l."""
    glyph = font["glyf"][font.getBestCmap()[ord("l")]]
    return (glyph.xMax - glyph.xMin) / font["head"].unitsPerEm


def manrope(path, weight):
    return instancer.instantiateVariableFont(TTFont(path), {"wght": weight})


def main(figtree_folder, manrope_path, out_folder):
    out = Path(out_folder)
    out.mkdir(parents=True, exist_ok=True)
    thin, thick = stem(manrope(manrope_path, 400)), stem(manrope(manrope_path, 800))
    for name in WEIGHTS:
        base_path = Path(figtree_folder) / f"figtree_{name}.ttf"
        base = TTFont(base_path)
        em = base["head"].unitsPerEm
        have = set(base.getBestCmap())
        weight = 400 + 400 * (stem(base) / SCALE - thin) / (thick - thin)
        weight = max(200, min(800, round(weight)))

        extra = manrope(manrope_path, weight)
        letters = {u for u in extra.getBestCmap() if u not in have and any(a <= u <= b for a, b in WANTED)}
        options = Options()
        options.hinting = False
        options.layout_features = ["kern", "mark", "mkmk", "ccmp", "locl"]
        options.drop_tables += ["STAT"]
        subsetter = Subsetter(options)
        subsetter.populate(unicodes=letters)
        subsetter.subset(extra)
        scale_upem(extra, round(em * SCALE))
        extra["head"].unitsPerEm = em

        parts = [out / "_base.ttf", out / "_extra.ttf"]
        if "STAT" in base:
            del base["STAT"]
        base.save(parts[0])
        extra.save(parts[1])
        merged = Merger().merge([str(p) for p in parts])
        original = TTFont(base_path)
        for table, fields in {
            "hhea": ("ascent", "descent", "lineGap"),
            "OS/2": ("sTypoAscender", "sTypoDescender", "sTypoLineGap", "usWinAscent", "usWinDescent", "sxHeight", "sCapHeight", "usWeightClass", "fsSelection"),
        }.items():
            for field in fields:
                setattr(merged[table], field, getattr(original[table], field))
        both = "; ".join(str(f["name"].getDebugName(0)) for f in (original, TTFont(manrope_path)))
        merged["name"].setName(both, 0, 3, 1, 0x409)
        merged["name"].setName("Figtree with Manrope's Cyrillic, Greek and Vietnamese letters, for Dexxicon Reader", 10, 3, 1, 0x409)
        target = out / f"figtree_{name}.ttf"
        merged.save(target)
        for p in parts:
            p.unlink()
        check(original, TTFont(target), letters)
        print(f"{name}: Manrope {weight}, {len(letters)} letters added, {base_path.stat().st_size} -> {target.stat().st_size} bytes")


def check(original, merged, letters):
    """Figtree's letters are the same outlines and widths as before, and every new one is there."""
    old, new = original.getBestCmap(), merged.getBestCmap()
    a, b = original.getGlyphSet(), merged.getGlyphSet()
    for u, glyph in old.items():
        one, two = DecomposingRecordingPen(a), DecomposingRecordingPen(b)
        a[glyph].draw(one)
        b[new[u]].draw(two)
        assert a[glyph].width == b[new[u]].width and one.value == two.value, hex(u)
    assert letters <= set(new)


if __name__ == "__main__":
    if len(sys.argv) != 4:
        raise SystemExit(__doc__)
    main(*sys.argv[1:])
