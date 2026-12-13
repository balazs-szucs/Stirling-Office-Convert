Synthetic Type3 glyph-cache fixture (FD121). Hand-built by gen_fd121.py; no corpus file.

Page: US Letter, one Type3 font /F1 at 24pt, page text colour blue (0 0 1 rg).
Text: six lines of "abcdabcdabcd" (72 glyph instances, 4 distinct glyphs).

Glyphs (CharProcs are Flate-compressed streams):
  a  d1 "900 0 0 0 500 500 d1 0 1 0 rg 0 0 500 500 re f"
     d1 glyph: the rg inside must be ignored by the stock engine, so the square
     paints in the page colour (blue).
  b  d0 "600 0 d0 1 0 0 rg 0 0 500 500 re f"
     d0 glyph: its own rg applies, so the square paints red.
  c  d1 40-segment path, filled (page colour blue).
  d  d1 "800 0 0 0 500 500 d1 0 0.8 0 scn 0 0 500 500 re f"
     The stock scn processor does not honour the d1 colour flag, so this square
     paints green; that inherited behaviour is pinned by the fixture test.

Widths[900 600 700 800], FirstChar 97, LastChar 100, Differences[97/a/b/c/d],
FontMatrix 0.001, FontBBox[0 0 900 600]. No font /Resources entry.

input.pdf  the document above.
output.txt the extracted glyph text in show order: "abcdabcdabcd" six times
           (72 characters), as the core extract test concatenates glyph texts.

Type3CacheTest.theSynthFixtureDrawsAndExtractsTheSameAsTheStockEngine loads this
trio, draws it through GuardedRenderer and a stock PDFBox PageDrawer, and asserts
identical pixels, 72 glyph instances drawn, exactly 4 CharProc parses (one per
distinct glyph), and extracted text equal to output.txt.
