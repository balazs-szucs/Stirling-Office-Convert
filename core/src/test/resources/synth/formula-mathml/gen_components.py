#!/usr/bin/env python3
"""Synth TeX-shaped formula PDFs for FD77 (hand-built, per-glyph Tm).

Fonts are claimed by BaseFont name (CMMI10/CMR10/CMR7/CMSY10) with WinAnsi
encoding so ASCII glyphs stay themselves; Helvetica control uses the same
geometry. No corpus PDFs.
"""
import os

OUT = os.path.dirname(os.path.abspath(__file__))
Y = 700

FONTS = {
    "FMI": (3, "<< /Type /Font /Subtype /Type1 /BaseFont /CMMI10 /Encoding /WinAnsiEncoding >>"),
    "FR": (4, "<< /Type /Font /Subtype /Type1 /BaseFont /CMR10 /Encoding /WinAnsiEncoding >>"),
    "FR7": (5, "<< /Type /Font /Subtype /Type1 /BaseFont /CMR7 /Encoding /WinAnsiEncoding >>"),
    "FSY": (6, "<< /Type /Font /Subtype /Type1 /BaseFont /CMSY10 /Encoding /WinAnsiEncoding >>"),
    "FH": (7, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"),
    "FSYM": (8, "<< /Type /Font /Subtype /Type1 /BaseFont /Symbol >>"),
}

def esc(s):
    if isinstance(s, bytes):
        out = b""
        for b in s:
            if b in (40, 41, 92):
                out += b"\\" + bytes([b])
            elif 32 <= b < 127:
                out += bytes([b])
            else:
                out += ("\\%03o" % b).encode()
        return out
    return s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)").encode("latin1")

def run(ops, font, size, x, y, s):
    ops.append(b"BT /%s %s Tf 1 0 0 1 %s %s Tm (%s) Tj ET" % (
        font.encode(), ("%s" % size).encode(),
        ("%.2f" % x).rstrip("0").rstrip(".").encode(),
        ("%.2f" % y).rstrip("0").rstrip(".").encode(), esc(s)))

def build(name, ops):
    content = b"\n".join(ops) + b"\n"
    objs = [b"<< /Type /Catalog /Pages 2 0 R >>",
            b"<< /Type /Pages /Kids [10 0 R] /Count 1 >>"]
    for _, (num, d) in sorted(FONTS.items(), key=lambda kv: kv[1][0]):
        objs.append(d.encode())
    objs.append(b"<< /Length %d >>\nstream\n" % len(content) + content + b"endstream")
    objs.append(b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 9 0 R /Resources << /Font << "
                + b" ".join(b"/%s %d 0 R" % (k.encode(), v[0]) for k, v in FONTS.items()) + b" >> >> >>")
    # numbering: 1 catalog 2 pages 3..8 fonts 9 content 10 page
    out = b"%PDF-1.4\n"
    offsets = []
    for i, body in enumerate(objs, start=1):
        offsets.append(len(out))
        out += b"%d 0 obj\n" % i + body + b"\nendobj\n"
    xref = len(out)
    n = len(objs) + 1
    out += b"xref\n0 %d\n" % n + b"0000000000 65535 f \n"
    for off in offsets:
        out += b"%010d 00000 n \n" % off
    out += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (n, xref)
    open(os.path.join(OUT, name), "wb").write(out)

def seg(*items):
    ops = []
    for it in items:
        run(ops, *it)
    return ops

MI, R, R7, SY, H = "FMI", "FR", "FR7", "FSY", "FH"

cases = {}

# p01 fraction (TeX fonts): y = (a+b)/(c+d) + z, rule at Y+4
ops = seg((MI, 10, 72, Y, "y"), (R, 10, 79, Y, "="),
          (MI, 7, 104, Y+9, "a"), (R, 7, 109, Y+9, "+"), (MI, 7, 117, Y+9, "b"),
          (MI, 7, 104, Y-11, "c"), (R, 7, 109, Y-11, "+"), (MI, 7, 117, Y-11, "d"),
          (R, 10, 132, Y, "+ z"))
ops.append(b"0.5 w 100 %d m 130 %d l S" % (Y+4, Y+4))
cases["p01-frac-tex.pdf"] = ops

# p02 scripts (TeX fonts): x^2_i + y in one column
cases["p02-scripts-tex.pdf"] = seg(
    (MI, 10, 72, Y, "x"), (R7, 7, 78, Y+4.5, "2"), (MI, 7, 78, Y-3, "i"),
    (R, 10, 86, Y, "+ y"))

# p03 sqrt (TeX fonts): Symbol-field char + overline rule + body x+1
# body drawn, rule over it; radical glyph byte probed separately (see scan)
ops = seg((R, 10, 72, Y, "="), ("FSYM", 14, 84, Y-2, bytes([0xD6])),
          (MI, 10, 98, Y+2, "x"), (R, 10, 103, Y+2, "+"), (R, 10, 111, Y+2, "1"))
ops.append(b"0.5 w 94 %d m 122 %d l S" % (Y+12, Y+12))
cases["p03-sqrt-tex.pdf"] = ops

# p04 fraction (Helvetica control, same geometry as p01)
ops = seg((H, 10, 72, Y, "y ="),
          (H, 7, 104, Y+9, "a+b"), (H, 7, 104, Y-11, "c+d"), (H, 10, 132, Y, "+ z"))
ops.append(b"0.5 w 100 %d m 130 %d l S" % (Y+4, Y+4))
cases["p04-frac-helv.pdf"] = ops

# p05 scripts (Helvetica control)
cases["p05-scripts-helv.pdf"] = seg(
    (H, 10, 72, Y, "x"), (H, 7, 78, Y+4.5, "2"), (H, 7, 78, Y-3, "i"),
    (H, 10, 86, Y, "+ y"))

# p06 inline equation (TeX fonts): f(x) = x^2+1 . (full stop stays prose)
cases["p06-inline-tex.pdf"] = seg(
    (MI, 10, 72, Y, "f"), (R, 10, 77, Y, "("), (MI, 10, 81, Y, "x"), (R, 10, 86, Y, ")"),
    (R, 10, 93, Y, "="), (MI, 10, 104, Y, "x"), (R7, 7, 109, Y+4, "2"),
    (R, 10, 114, Y, "+"), (R, 10, 122, Y, "1"), (R, 10, 127, Y, "."))

for name, ops in cases.items():
    build(name, ops)
    print(name, len(ops))
