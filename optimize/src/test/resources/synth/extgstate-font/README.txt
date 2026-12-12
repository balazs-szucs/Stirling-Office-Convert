ExtGState /Font fidelity fixture (PDF -> PDF optimize, lossless rewrite)

input.pdf     One page whose only text ("ExtStateFontText") is drawn with the font
              selected by an ExtGState entry (/GS1 gs, no Tf operator). The
              ExtGState /Font array names the Courier font dictionary by
              reference (7 0 R); Resources also lists harmless /F1 and /F2 fonts.
optimized.pdf input.pdf after PdfOptimizer.optimize(alwaysRewrite=true).

What to look at: open both files (or render them). Before the fix, the optimized
file lost the text in Poppler-based viewers ("No font in show"): the optimizer
inlined the ExtGState font dictionary (Poppler does not resolve a direct font
dictionary in an ExtGState /Font array) and dropped the resource fonts.
After the fix the font dictionary stays indirect and the fonts survive.

Measured survival (Poppler pdftoppm/pdftotext, 72 dpi, before -> after):

  metric                              before        after
  ----------------------------------  ------------  ------------
  text extracted (chars)              17 -> 0       17 -> 17
  render pixel diff (of 60000)        684 (1.14%)   0
  /GS1 /Font[0] kind                  direct dict   indirect ref
  Resources /Font keys                /F1,/F2 -> {} /F1,/F2 -> /F1,/F2
  file size (bytes)                   945 -> 626    945 -> 659

PDFBox and MuPDF rendered even the broken file correctly; Poppler did not.
Regression tests: FidelityTest.extGStateFontDictionaryStaysIndirect and
FidelityTest.extGStateFontByNameKeepsTheNamedFont.
