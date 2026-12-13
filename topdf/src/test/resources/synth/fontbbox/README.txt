FD598 synth trio: degenerate declared ascent/descent (DOCX line height)

input.docx   Four single-spaced 20pt paragraphs (Alpha/Bravo/Charlie/Delta) set in the family FDZero.
output.pdf   The same document converted by the fixed converter; pitches re-measured independently
             (PyMuPDF span origins): 91.60 / 117.26 / 142.93 / 168.59, i.e. 25.66pt between baselines.

The font named by the document is synthetic and is not shipped here. It is the PDFBox-bundled
Liberation Sans renamed to FDZero with every declared vertical metric zeroed - hhea ascender/
descender/lineGap and OS/2 typo and win ascent/descent - which is exactly what
TestFonts.withLineMetrics(TestFonts.renamed("FDZero"), 0, 0) builds in DocxFontLineHeightTest.
Its head-table FontBBox is untouched: yMin -621, yMax 2007 on a 2048-unit em (box height 2628).

Before the fix the converter trusted the zero claims: pitch 0.50pt, four lines piled onto one
another at the top margin. It now falls back per side to the FontBBox (layoutAscent/layoutDescent
in FontMetrics, used by docx Look and html Glyphs), giving the box height
20 * 2628 / 2048 = 25.66pt, as measured above. Sane claims - even low ones - are still honoured
exactly, and the FontBBox alone never changes a line; see DocxFontLineHeightTest.
