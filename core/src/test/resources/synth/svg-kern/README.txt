FD556 synth trio: PDF text tracking -> SVG per-glyph positions.

input.pdf   hand-written one-page PDF (400x720 pt, uncompressed streams).
            Helvetica (Type1, WinAnsi) at 12 pt unless a line says otherwise,
            one tracked line per baseline, 30 pt apart from y=690 down.
            /F2 is a Type3 font: FontMatrix [0.001 0 0 0.001 0 0], three
            rectangular glyphs A/B/C 600 units wide (7.2 pt at 12 pt).
            ToUnicode streams map Helvetica X->ffi and Y->fi, and Type3
            C->ffi, so multi-code-point glyphs are exercised on both fonts.
output.svg  golden SVG text layer produced from input.pdf by PdfToSvg
            (PageSvg). Regenerate by converting input.pdf; the test
            compares the <text> elements (transform, font-size, x, y,
            characters) against this file and also checks absolute
            positions semantically, so a formatting-only change shows up
            here while a positioning regression fails both.

Content stream, top line first (Helvetica advances at 12 pt: H 8.664,
e 6.672, l 2.664, o 6.672, A/B/V/X/Y 8.004, C 8.664, space 3.336,
W 11.328, r 3.996, d 6.672, E 8.004, n 6.672; a TJ number of -500 adds
500/1000*12 = 6 pt, +250 removes 3 pt; SVG y = 720 - PDF y):

  (Hello) Tj                                    plain advances
  [(H)-500(e)-500(l)-500(l)-500(o)] TJ          +6 pt between letters
  [(A)250(V)250(A)] TJ                          tight -3 pt kerns
  6 Tc (Hello) Tj                               +6 pt char spacing
  200 Tz (Hello) Tj                             advances doubled
  200 Tz [(H)-500...] TJ                        TJ gap also doubled
  20 Tw (A B C) Tj                              spaces 3.336 -> 23.336
  [(H)-200(e)] TJ 5 Ts (llo) Tj                 +2.4 pt gap, rise lifts llo
  (He) Tj 12 0 Td (llo) Tj                      Td restarts at line x+12
  (XYX) Tj                                      ffi/fi/ffi over 8.004 pt
  [(X)-500(Y)-500(X)] TJ                        TJ gaps between ligatures
  6 Tc (XY) Tj                                  Tc gap after the ligature
  0 1 -1 0 60 330 Tm [(H)-500...] TJ            rotated baseline, x=60
  -1 0 0 1 320 300 Tm [(H)-500...] TJ           mirrored, runs 320 -> 275
  1 0 0.5 1 100 270 Tm [(H)-500...] TJ          shear: baseline unchanged
  2 0 0 1 100 240 Tm [(H)-500...] TJ            Tm stretch like Tz 200
  1 Tf 12 0 0 12 100 210 Tm [(H)-500...] TJ     size carried by Tm
  1 Tf 12 0 0 12 100 180 Tm (XYX) Tj            ligatures, size carried by Tm
  /Fm1 Do   (form: q 2 0 0 2 0 0 cm, 6 pt at (75,85) -> page (150,170),
             TJ -500 lines doubled by the form cm)
  14 TL 100 140 Td (Hello) Tj (World) '         ' = next line
  100 110 Td 20 5 (A B) "                       " sets Tw=20, Tc=5, then
                                                T*: leading 14 carries over,
                                                baseline lands at PDF y=96
  [-500 (H) -500 () -500 (ello)] TJ             leading + doubled TJ gap
  /F2 [(C)-500(A)-500(B)] TJ                    Type3, 7.2 pt glyphs, +6 gaps
  (End) Tj                                      closing line

Bug this fixture caught (fixed in PageSvg): for Type3 glyphs the
invisible text layer came out at font-size 0.012 with x="0 0 0" on the
ffi glyph -- every character collapsed onto the glyph origin. PDFBox
folds the FontMatrix into the text rendering matrix it is handed, in
place, when it runs a Type3 charproc; PageSvg then applied the
FontMatrix a second time, shrinking the computed size by the FontMatrix
scale (1000x for the usual 0.001 matrix) and with it the per-character
spread. The fix hands PDFBox a clone of the matrix, and spreads
multi-code-point glyphs along their advance *vector* in run-local
units (deltaTransform through the glyph transform), which also covers
vertical writing, whose displacement has getX() == 0.

Expected absolute positions are asserted line by line in
SvgKernSynthTest; the numbers above are the derivation.
