FD296 PDF->PPTX text auto-fit fixture trio
===========================================

input.pdf   4 pages, 960x540pt, Helvetica built-in (PyMuPDF "helv"/"hebo"):
  1. tight single lines (24pt + 18pt)
  2. six-line wrapping paragraph (18pt, 21.6pt pitch)
  3. 40pt bold title line + two 20pt body lines
  4. ruled 2x3 table, 30pt rows, one 28pt cell ("Tall")

output.pptx PDF->PPTX conversion of input.pdf with the FD296 fix.

Expected XML (asserted by PdfToPptxAutofitTest and PptxAutofitXmlTest):
  * Every ppt/slides/slideN.xml text body and table cell carries
    <a:normAutofit/> (shrink text on overflow, frame stays fixed).
  * No slide contains <a:spAutoFit/> (shape would grow on overflow,
    breaking the PDF box geometry) or <a:noAutofit/> (title text would
    spill instead of shrinking).
  * When the estimated text height (lines x lineHeight + spaceBefore)
    exceeds the frame inner height, or a no-wrap line exceeds the inner
    width, normAutofit carries fontScale/lnSpcReduction whose product is
    the fitting ratio (width overflow shrinks the font alone; height
    overflow shares the deficit between font and line spacing).

Regenerate output.pptx by converting input.pdf with the current
converter (the test compares only the autofit elements per slide, so
zip timestamps in docProps/core.xml do not matter).
