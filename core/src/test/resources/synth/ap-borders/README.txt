AP-border fixture: annotation border dash patterns and BS widths through PageSvg.

input.pdf is a one-page (612x792) synthetic PDF with body text "AP borders
probe" and twelve border-annotated annotations in a 2x6 grid (200x80 each),
written with PDFBox. output.svg is PdfToSvg.writePage(input.pdf) verbatim:
the SVG each border must carry (stroke colour, stroke-width, stroke-dasharray
in page points). ApBordersTest loads input.pdf, converts it afresh, compares
output.svg byte for byte, asserts the per-border stroke tuples, and
pixel-asserts the rendered borders (dash gaps alternate with ink, the solid
control does not, and the 2x-scaled stored appearance's dashes and width
double).

Grid, top to bottom, left column then right column (PDF rects, y = lower-left):

  (50,680)  Square, no /AP, /BS <</W 3 /S /D /D [6 3]>>, /C red
            -> stroke #ff0000, width 3, dasharray "6 3"
  (300,680) Square, stored /AP "[6 3] 0 d 2 w ... re S", /BBox = Rect size
            -> stroke #ff8000, width 2, dasharray "6 3"
  (50,560)  Square, no /AP, no /BS, /Border [0 0 2 6 3], /C blue
            -> stroke #0000ff, width 2, dasharray "6 3"
  (300,560) Square, stored /AP "[6 3] 0 d 2 w ... re S", /BBox 100x40 mapped
            onto the 200x80 rect (uniform 2x form scale)
            -> stroke #990099, width 4, dasharray "12 6" (scaled)
  (50,440)  Square, no /AP, /BS <</W 3 /S /S>>, /C black (solid control)
            -> stroke #000000, width 3, no dasharray
  (300,440) Line, no /AP, /BS <</W 2 /S /D /D [4 2]>>, /C black
            -> stroke #000000, width 2, dasharray "4 2"
  (50,320)  Circle, no /AP, /BS <</W 2 /S /D /D [4 2]>>, /C green
            -> stroke #009900, width 2, dasharray "4 2"
  (300,320) Polygon, no /AP, /BS <</W 2.5 /S /D /D [5 2]>>, /C teal
            -> stroke #008080, width 2.5, dasharray "5 2"
  (50,200)  Square, no /AP, /BS <</W 2 /S /D>> (no /D entry), /C (0 0.4 0.8)
            -> stroke #0066cc, width 2, dasharray "3" (the /D default)
  (300,200) Square, no /AP, /BS <</W 0 /S /D /D [6 3]>>, /C magenta
            -> stroke #ff00ff, width 0.35 (hairline), dasharray "6 3"
  (50,80)   FreeText "BORDER NOTE", no /AP, /BS <</W 1.5 /S /D /D [3 2]>>, /C red
            -> stroke #ff0000, width 1.5, dasharray "3 2", plus the text
  (300,80)  PolyLine, no /AP, /BS <</W 2 /S /D /D [5 2]>>, /C black
            -> stroke #000000, width 2, dasharray "5 2"

The last two rows are the regressions this fixture pins: a dashed BS style
without /D used to generate a solid appearance, and a zero BS width used to
generate no stroke at all; both must now draw dashed. The AP-less Line,
Polygon, PolyLine and FreeText borders likewise used to be dropped from the
SVG entirely.
