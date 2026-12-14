#!/usr/bin/env python3
"""Combined FD77 synth PDF: TeX fraction, TeX scripts, TeX sqrt, Helvetica control."""
import importlib.util, os, sys

spec = importlib.util.spec_from_file_location("gen_fd77", os.path.join(os.path.dirname(os.path.abspath(__file__)), "gen_components.py"))
# gen_fd77 builds its cases on import; that is fine (idempotent, same dir).
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)

MI, R, R7, H = mod.MI, mod.R, mod.R7, mod.H
seg, run = mod.seg, mod.run

ops = []
# line 1 (y=700): standalone fraction 1/N (TeX fonts, rule; the geometry the
# detector's glyph-level tests use — surrounding main-line glyphs and
# multi-token numerator/denominator rows degrade to per-row formulas)
ops += seg((R, 7.8, 100.5, 704, "1"), (MI, 7.8, 100, 693, "N"))
ops.append(b"0.5 w 98 700 m 106 700 l S")
# line 2 (y=650): scripts x^2_i + y (TeX fonts)
Y = 650
ops += seg((MI, 10, 72, Y, "x"), (R7, 7, 78, Y+4.5, "2"), (MI, 7, 78, Y-3, "i"),
           (R, 10, 86, Y, "+ y"))
# line 3 (y=600): sqrt = sqrt(x+1) (Symbol radical + overline, TeX body)
Y = 600
ops += seg((R, 10, 72, Y, "="), ("FSYM", 14, 84, Y-2, bytes([0xD6])),
           (MI, 10, 98, Y+2, "x"), (R, 10, 103, Y+2, "+"), (R, 10, 111, Y+2, "1"))
ops.append(b"0.5 w 94 %d m 122 %d l S" % (Y+12, Y+12))
# line 4 (y=550): Helvetica control, stacked fraction geometry
Y = 550
ops += seg((H, 10, 72, Y, "y ="),
           (H, 7, 104, Y+9, "a+b"), (H, 7, 104, Y-11, "c+d"), (H, 10, 132, Y, "+ z"))
ops.append(b"0.5 w 100 %d m 130 %d l S" % (Y+4, Y+4))

name = sys.argv[1] if len(sys.argv) > 1 else "combined.pdf"
mod.build(name if os.path.isabs(name) else name, ops)
print("built", name, len(ops))
