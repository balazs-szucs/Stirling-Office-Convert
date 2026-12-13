#!/usr/bin/env python3
"""Build two synthetic subset fonts for the CJK EPUB font tests.

Each font is a valid TrueType font drawn from scratch: every glyph is a
plain rectangle, so no outlines are copied from any real font.  The two
fonts share one family name ("Noto Serif CJK JP", the regular style) but
cover disjoint character sets, like two subset instances of one family
embedded on different pages of a converted CJK book.  Together they cover
the text the tests put in their PDFs; neither covers it alone.

Run with:  python3 generate.py     (needs fontTools)
Outputs font-a.ttf and font-b.ttf next to this script.
"""

import os

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen

HERE = os.path.dirname(os.path.abspath(__file__))
FAMILY = "Noto Serif CJK JP"
PS_NAME = "NotoSerifCJKjp-Regular"

# First subset instance: a Latin letter plus common Japanese kanji.
CHARS_A = "A" + "日本語漢字龍"
# Second subset instance: another Latin letter plus rarer hanzi/kanji.
CHARS_B = "B" + "龜麓鬱嬰"


def box_glyph():
    pen = TTGlyphPen(None)
    pen.moveTo((80, 0))
    pen.lineTo((920, 0))
    pen.lineTo((920, 720))
    pen.lineTo((80, 720))
    pen.closePath()
    return pen.glyph()


def build(chars, path):
    order = [".notdef", "space"]
    cmap = {0x20: "space"}
    for ch in chars:
        name = "uni%04X" % ord(ch)
        order.append(name)
        cmap[ord(ch)] = name

    fb = FontBuilder(1000, isTTF=True)
    fb.setupGlyphOrder(order)
    fb.setupCharacterMap(cmap)
    glyphs = {name: box_glyph() for name in order}
    # The space glyph carries no outline.
    pen = TTGlyphPen(None)
    glyphs["space"] = pen.glyph()
    fb.setupGlyf(glyphs)
    fb.setupHorizontalMetrics({name: (1000, 0) for name in order})
    fb.setupHorizontalHeader(ascent=800, descent=-200)
    fb.setupMaxp()
    fb.setupOS2(
        sTypoAscender=800,
        sTypoDescender=-200,
        usWinAscent=800,
        usWinDescent=200,
    )
    fb.font["OS/2"].fsType = 0
    fb.setupPost()
    fb.setupNameTable(
        {
            "familyName": FAMILY,
            "styleName": "Regular",
            "uniqueFontIdentifier": FAMILY + " Regular (synthetic test font)",
            "fullName": FAMILY + " Regular",
            "psName": PS_NAME,
            "version": "Version 1.000",
        }
    )
    with open(path, "wb") as fh:
        fb.save(fh)


def main():
    build(CHARS_A, os.path.join(HERE, "font-a.ttf"))
    build(CHARS_B, os.path.join(HERE, "font-b.ttf"))
    print("font-a.ttf covers", CHARS_A)
    print("font-b.ttf covers", CHARS_B)


if __name__ == "__main__":
    main()
