WordArt kerning in DOCX to PDF (synth trio)

input.docx  Synthetic WordprocessingML document, one Letter page. Three
            WordArt shapes carrying the same text, AVVVVV at x=100pt,
            width 300pt, height 120pt, tops at 100/260/420pt, then a
            Body paragraph.
output.pdf  input.docx converted with the fixed converter on the
            generating machine (macOS, Temurin 25). Regenerate after
            changing WordArt painting; keep it for visual diffing. The
            test converts input.docx afresh, so the kept PDF is not
            byte-compared.

Shapes, top to bottom:
  1. kerned    DrawingML textPlain WordArt, run with w:kern val=2
               (kern pairs from 1pt up, so at the 120pt the shape sets
               them at). A sits tight against its V; the Vs keep even
               steps; the line still fills the 300pt width.
  2. unkerned  The same DrawingML shape with no w:kern: every step
               even, the A-V gap as wide as a V-V gap.
  3. VML       VML v:textpath (type t136) with the same text. A text
               path carries no kern threshold, so its steps stay even
               and stretched across the shape, as before.

DocxWordArtKernTest.synthTrioCarriesKernedUnkernedAndVmlSpacingThroughToThePdf
reads this trio back: it checks the input XML carries the shapes, the
fresh conversion tightens only the first shape's AV step while each
shape still fills its width, and the kept output.pdf still extracts
the three texts.
