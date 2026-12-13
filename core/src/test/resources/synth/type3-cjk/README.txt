Type3 fonts carrying CJK glyphs: extraction and rendering probes.

Every PDF here was generated locally by a small raw PDF writer script (no
embedded font program). Each Type3 font uses FontMatrix 0.001 0 0 0.001 0 0,
FontBBox [0 -200 1000 900], fullwidth Widths of 1000 and one CharProc per
glyph (a filled rectangle with a diagonal stroke, d1 with wx 1000). The six
glyphs are, in order: U+6F22, U+5B57, U+3042, U+30A2, U+FF21, U+65E5.

Trio:
  input.pdf   Type3 with uniXXXX glyph names and a TJ adjustment of -250
              (a 0.25 em gap at 20 pt) between every pair of glyphs.
  output.txt  Expected plain text extraction: the six characters glued
              together with no inserted spaces, matching MuPDF text output.
  README.txt  This file.

Variant fixtures, all showing the same six glyphs unless noted:
  v1-uni.pdf          Glyph names uni6F22 etc, no ToUnicode. Text and raster
                      render match MuPDF.
  v2-u.pdf            Glyph names u6F22 etc, no ToUnicode.
  v3-tounicode.pdf    Arbitrary glyph names g1 to g6 with a ToUnicode CMap.
  v10-nowidths.pdf    No Widths, FirstChar or LastChar. Advances come from
                      the CharProc d1 widths. MuPDF leaves this file blank.
  v11-width500.pdf    Widths say 500 while d1 says 1000. The Widths array
                      governs the advance in both SOC and MuPDF.
  v14-supp.pdf        Supplementary plane glyphs U+20000, U+20001, U+2A6DF
                      named u20000 etc, plus three BMP glyphs, with a
                      ToUnicode CMap using surrogate pairs.
  v15-vertical.pdf    The uniXXXX font shown with a rotated text matrix so
                      the glyphs run down a vertical column.
  v16-ideospace.pdf   Glyphs for U+6F22, U+5B57, U+3042, U+3000 (ideographic
                      space) and U+30A2. Extraction keeps a word break at
                      the ideographic space.
  v18-absgap.pdf      Each glyph placed with its own text matrix on a 26 pt
                      grid at 20 pt (a 6 pt gap after each 20 pt advance).

Expected extraction for v1, v2 and v3 is the glued string in output.txt
followed by the same six characters in reverse order (their second line).
For v10, v11 and v15 it is the glued string in output.txt. For v14 it is
the three supplementary characters followed by
U+6F22 U+5B57 U+3042. For v16 it is the first three characters, a space,
then U+30A2. For v18 it is the glued string in output.txt.
