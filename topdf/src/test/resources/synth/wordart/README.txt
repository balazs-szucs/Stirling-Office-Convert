WordArt text effects in DOCX to PDF (synth trio)

input.docx  Synthetic WordprocessingML document, one Letter page. Six
            WordArt shapes stacked at x=100pt, width 300pt, height 60pt,
            tops at 100/180/260/340/420/500pt, then a Body paragraph.
output.pdf  input.docx converted with the fixed converter on the
            generating machine (macOS, Temurin 25). Regenerate after
            changing WordArt painting; keep it for visual diffing. The
            test converts input.docx afresh and asserts pixels, so the
            kept PDF is not byte-compared.

Shapes, top to bottom:
  1. GRADIENT  DrawingML textPlain WordArt, w14:textFill gradFill
               red -> blue, a:lin ang=0 (left to right).
  2. SHADOW    DrawingML textPlain, black solid text fill, spPr
               a:effectLst/a:outerShdw red, dist 15pt, dir 90deg down.
  3. SLANT     DrawingML textSlantUp (no avLst guide, so the default
               adjustment 55556 applies), black text.
  4. OUTLINE   VML v:textpath on a v:shape (t136), fillcolor black,
               stroked with red 2pt, plus a gray v:shadow offset
               6pt,8pt.
  5. DEFAULT   VML v:textpath with no fillcolor and no stroke
               attributes: white fill with the default dark outline.
  6. VMLGRAD   VML v:textpath, v:fill type=gradient red -> blue,
               angle=90 (clockwise from the vertical, so left to
               right), stroked=f.

DocxWordArtEffectsTest.synthTrioCarriesEveryEffectThroughToThePdf
reads this trio back: it checks the input XML carries the shapes, the
fresh conversion extracts the five unslanted words (the sheared SLANT
baseline splits across extracted lines, so its rising ink is checked
instead), the gradient runs red at the left edge of band 1 to blue at
the right edge, and the kept output.pdf still extracts the same words.
The in-code tests in the same class
cover the other shapes one at a time (alpha opacity, letter outlines
that are not the box, the slant rising across its box, the VML family
list resolving like its first entry).
