Synthetic probe for pj01 (pdf.js CanvasGraphics vs SOC GlyphCollector).

input.pdf: one page, Helvetica 18, two fill+stroke (Tr 2) lines:
  "Thin"  at y=600 after 0.01 w  (hairline stroke)
  "Thick" at y=500 after 5 w     (thick stroke)

pdf.js: CanvasGraphics.showText strokes Tr 2 text with the line width set by w
(src/display/canvas.js, setLineWidth + showText), so Thin renders as plain
filled text with an invisible outline and Thick as heavy outlined/bold text.
SOC GlyphCollector derives the glyph bold flag the same way
(strokeIsVisible from the graphics-state line width) but did not register
the w operator, so the width stayed at the PDFBox default of 1 and Thin
was misread as bold. CanvasOpsLineWidthTest asserts Thin is not bold and
Thick is bold.
