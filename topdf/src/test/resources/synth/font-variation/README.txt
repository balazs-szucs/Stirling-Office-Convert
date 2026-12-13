Font variation settings -> PDF synth trio (FD604)

input.html     Synthetic page in the variable font SynthVar, one row per
               axis setting. The @font-face src is a data: URI holding
               SynthVar.ttf, so the page is self-contained.
output.pdf     input.html converted by this project (OfficeToPdf) after the
               FD604 fixes. Regenerate by converting input.html; the
               FontVariationTest case synthFontVariationTrio... asserts the
               same widths against a fresh conversion, so the snapshot
               cannot drift silently without that test noticing.
SynthVar.ttf   The variable font the page embeds (arm's-length block
               glyphs for printable ASCII, upm 1000).
               Axes: wght 100..900 (default 400), wdth 50..150 (default
               100), opsz 12..48 (default 24). Advance deltas (hmtx at
               each setting, from fontTools' instancer):
                 default      M=900 i=280 space=300
                 wdth 50      M=450 i=140 space=150
                 wdth 150     M=1350 i=420 space=450
                 wght 900     M=954 i=297 space=318
                 wght 100     M=868 i=270 space=289
                 opsz 12      M=936 i=291 space=312
                 wght900+wdth50 M=504 i=157
               Built with fontTools varLib from seven masters (default
               plus one per axis extreme; sparse designspace, deltas
               combine additively). make_synth_varfont.py is the exact
               generator (fontTools 4.x, writes under /tmp/fd604).
make_synth_varfont.py  See above.

Oracle: a browser / fontTools instancer agrees on the advances above
(FontVariationTest checks them against FontFace.advance directly).

Rows (font-size 20px = 15pt; sample is MMMMiiii, END follows it with no
space, so END.left - sample.left is the sample width in points):
  Default     70.80   ((4*900 + 4*280) * 15/1000)
  Narrow      35.40   font-variation-settings:"wdth" 50
  Wide       106.20   font-variation-settings:"wdth" 150
  Heavy       75.06   font-variation-settings:"wght" 900
  Light       68.28   font-variation-settings:"wght" 100
  SmallOpsz   73.62   font-variation-settings:"opsz" 12
  Numeric900  75.06   font-weight:900 (sets the wght axis)
  Stretch50   35.40   font-stretch:50% (sets the wdth axis)
  Reset       81.00   "wdth" 50 outer, font-variation-settings:normal
                      inner (4 narrow M + 4 default M)

Known non-goals left as-is (documented in subagents/fd604-fontvariation/REPORT.md):
gvar outlines are not instantiated (glyphs draw as the default instance,
spaced at the varied advances; a heavy wght from font-weight gets the
usual synthetic-bold stroke instead), GPOS kerning is not varied, and
SVG <text> does not read font-variation-settings.
