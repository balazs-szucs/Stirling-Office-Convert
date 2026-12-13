#!/usr/bin/env python3
"""FD682 trio generator: CJK CID fonts without ToUnicode.

All fonts are synthetic (fontTools FontBuilder, square outlines, width 1000):
  tt-full.ttf    glyf TT, unicode cmap, post names (uni6587/A/uni4E2D shuffled)
  tt-dead.ttf    same, cmap removed, post format 3 (no names) -> unrecoverable
  ot-synth.otf   OT CFF name-keyed, unicode cmap retained
  ot-dead.otf    same, cmap removed, post format 3 -> unrecoverable
  cff-bare.cff   bare CFF table extracted from ot-synth.otf

input.pdf has six Type0 fonts on six lines, none with a ToUnicode map.
See README.txt in the trio directory for the expected outcome per line.
Requires: python3 + fontTools. No system fonts are read.
"""
import io, os, zlib
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.pens.t2CharStringPen import T2CharStringPen
from fontTools.ttLib import TTFont

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = HERE
FONTS = os.path.join(OUT, "fonts")
os.makedirs(FONTS, exist_ok=True)

ORDER = [".notdef", "uni6587", "A", "uni4E2D"]  # gid1=U+6587, gid2=A, gid3=U+4E2D
CMAP = {0x6587: "uni6587", 0x41: "A", 0x4E2D: "uni4E2D"}

def tt_square_pen():
    pen = TTGlyphPen(None)
    pen.moveTo((50, 50)); pen.lineTo((750, 50)); pen.lineTo((750, 750)); pen.lineTo((50, 750)); pen.closePath()
    return pen.glyph()

def t2_square_pen():
    pen = T2CharStringPen(1000, None)
    pen.moveTo((50, 50)); pen.lineTo((750, 50)); pen.lineTo((750, 750)); pen.lineTo((50, 750)); pen.closePath()
    return pen.getCharString()

def finish(fb, path):
    fb.setupHorizontalHeader(ascent=880, descent=-120)
    fb.setupMaxp()
    fb.setupNameTable({"familyName": "FD682Synth", "styleName": "Regular",
                       "fullName": "FD682Synth", "psName": "FD682Synth-Regular"})
    fb.setupOS2(sTypoAscender=880, sTypoDescender=-120, usWinAscent=880, usWinDescent=120)
    fb.setupHead(unitsPerEm=1000)
    fb.save(path)
    return open(path, "rb").read()

# glyf TT
fb = FontBuilder(1000, isTTF=True)
fb.setupGlyphOrder(ORDER)
fb.setupCharacterMap(CMAP)
fb.setupGlyf({g: tt_square_pen() for g in ORDER})
fb.setupHorizontalMetrics({g: (1000, 50) for g in ORDER})
fb.setupPost()
tt_full = finish(fb, os.path.join(FONTS, "tt-full.ttf"))

f = TTFont(io.BytesIO(tt_full)); del f["cmap"]
f["post"].formatType = 3.0; f["post"].glyphOrder = []
buf = io.BytesIO(); f.save(buf); tt_dead = buf.getvalue()
open(os.path.join(FONTS, "tt-dead.ttf"), "wb").write(tt_dead)

# OT CFF name-keyed
fb = FontBuilder(1000, isTTF=False)
fb.setupGlyphOrder(ORDER)
fb.setupCharacterMap(CMAP)
fb.setupCFF("FD682SynthCFF-Regular",
            {"FullName": "FD682SynthCFF", "FamilyName": "FD682SynthCFF"},
            {g: t2_square_pen() for g in ORDER},
            {"defaultWidthX": 0, "nominalWidthX": 0})
fb.setupHorizontalMetrics({g: (1000, 50) for g in ORDER})
fb.setupPost()
ot = finish(fb, os.path.join(FONTS, "ot-synth.otf"))

f = TTFont(io.BytesIO(ot)); del f["cmap"]
f["post"].formatType = 3.0; f["post"].glyphOrder = []
buf = io.BytesIO(); f.save(buf); ot_dead = buf.getvalue()
open(os.path.join(FONTS, "ot-dead.otf"), "wb").write(ot_dead)

with TTFont(io.BytesIO(ot)) as ft:
    bare = ft["CFF "].compile(ft)
open(os.path.join(FONTS, "cff-bare.cff"), "wb").write(bare)

# ---------- PDF ----------
def stream(data, extra=b""):
    c = zlib.compress(data)
    return b"<< /Length %d /Filter /FlateDecode %s >>\nstream\n" % (len(c), extra) + c + b"\nendstream"

def pdf_bytes(objs):
    out = bytearray(b"%PDF-1.7\n%\xe2\xe3\xcf\xd3\n")
    offs = []
    for i, body in enumerate(objs, 1):
        offs.append(len(out))
        out += b"%d 0 obj\n" % i + body + b"\nendobj\n"
    xref = len(out); n = len(objs) + 1
    out += b"xref\n0 %d\n" % n + b"0000000000 65535 f \n"
    for o in offs: out += b"%010d 00000 n \n" % o
    out += b"trailer << /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (n, xref)
    return bytes(out)

# (fontfile, ffkey, ffsubtype, descendant subtype, ordering, supplement, codes, cidtogid|None)
LINES = [
    (tt_full, b"2", b"", "CIDFontType2", "Identity", 0, [20100, 26000, 66], {20100: 3, 26000: 1, 66: 2}),
    (ot, b"3", b"/OpenType", "CIDFontType0", "Identity", 0, [3, 1, 2], None),
    (tt_dead, b"2", b"", "CIDFontType2", "GB1", 6, [4559, 3795, 34], {4559: 3, 3795: 1, 34: 2}),
    (bare, b"3", b"/CIDFontType0C", "CIDFontType0", "Identity", 0, [3, 1, 2], None),
    (ot_dead, b"3", b"/OpenType", "CIDFontType0", "Identity", 0, [3, 1, 2], None),
    (tt_dead, b"2", b"", "CIDFontType2", "Identity", 0, [20100, 26000, 66], {20100: 3, 26000: 1, 66: 2}),
]

objs = [b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>"]
font_refs = b" ".join(b"/F%d %d 0 R" % (i + 1, 4 + i * 3) for i in range(len(LINES)))
content = b""
for i, (_, _, _, _, _, _, codes, _) in enumerate(LINES):
    hexcodes = "".join("%04X" % c for c in codes)
    content += ("BT /F%d 20 Tf 72 %d Td <%s> Tj ET\n" % (i + 1, 700 - 40 * i, hexcodes)).encode()
page_obj = 3
content_obj = 4 + len(LINES) * 3
objs.append(b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
            b"/Resources << /Font << " + font_refs + b" >> >> /Contents %d 0 R >>" % content_obj)
togid_ids = {}
next_id = content_obj + 1 + len(LINES)
for i, line in enumerate(LINES):
    if line[7]:
        togid_ids[i] = next_id; next_id += 1
for i, (fontfile, ffkey, ffsub, subtype, ordering, supp, codes, togid) in enumerate(LINES):
    type0_obj = 4 + i * 3
    cid_obj = type0_obj + 1
    fd_obj = type0_obj + 2
    ff_obj = content_obj + 1 + i
    togid_obj = togid_ids.get(i)
    objs.append(b"<< /Type /Font /Subtype /Type0 /BaseFont /FD682Synth%d /Encoding /Identity-H "
                b"/DescendantFonts [%d 0 R] /DW 1000 >>" % (i + 1, cid_obj))
    widths = {c: 1000 for c in codes}
    w = b" ".join(b"%d [%d]" % (c, widths[c]) for c in sorted(widths))
    tog = b""
    if subtype == "CIDFontType2":
        if togid:
            maxcid = max(togid)
            m = bytearray(2 * (maxcid + 1))
            for cid, gid in togid.items():
                m[2 * cid] = gid >> 8; m[2 * cid + 1] = gid & 0xFF
            tog = b" /CIDToGIDMap %d 0 R" % togid_obj
        else:
            tog = b" /CIDToGIDMap /Identity"
    objs.append(b"<< /Type /Font /Subtype /%s /BaseFont /FD682Synth%d "
                b"/CIDSystemInfo << /Registry (Adobe) /Ordering (%s) /Supplement %d >> "
                b"/FontDescriptor %d 0 R /DW 1000 /W [%s]%s >>"
                % (subtype.encode(), i + 1, ordering.encode(), supp, fd_obj, w, tog))
    objs.append(b"<< /Type /FontDescriptor /FontName /FD682Synth%d /Flags 4 "
                b"/FontBBox [0 -200 1000 900] /Ascent 880 /Descent -120 /CapHeight 700 "
                b"/StemV 80 /ItalicAngle 0 /FontFile%s %d 0 R >>" % (i + 1, ffkey, ff_obj))
# objects must be in number order: type0/cid/fd triples are 4..21, content is next.
# Rebuild in order:
ordered = [objs[0], objs[1], objs[2]]
triples = objs[3:]
# triples currently interleaved wrongly (we appended per line type0,cid,fd starting at 4) - they are in order.
ordered += triples
ordered.append(stream(content))
for (fontfile, ffkey, ffsub, *_rest) in LINES:
    extra = b"/Subtype %s " % ffsub if ffsub else b""
    ordered.append(stream(fontfile, extra + b"/Length1 %d" % len(fontfile)))
for (_, _, _, subtype, _, _, _, togid) in LINES:
    if togid:
        maxcid = max(togid)
        m = bytearray(2 * (maxcid + 1))
        for cid, gid in togid.items():
            m[2 * cid] = gid >> 8; m[2 * cid + 1] = gid & 0xFF
        ordered.append(stream(bytes(m)))

open(os.path.join(OUT, "input.pdf"), "wb").write(pdf_bytes(ordered))
print("wrote", os.path.join(OUT, "input.pdf"), "objects:", len(ordered))
print("fonts:", sorted(os.listdir(FONTS)))
