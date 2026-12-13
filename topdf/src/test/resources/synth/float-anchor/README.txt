DOCX floating picture anchoring: square wrap with distances, align right to the page, and a behind-text picture.

input.docx is synthetic. Page Letter (612 x 792 pt), margins 72 pt on every side, 10 pt Liberation Sans.
All three pictures are the same solid blue PNG sized by wp:extent.

Page 1: wp:anchor, positionH relativeFrom column offset 0, positionV relativeFrom paragraph offset 0,
100 x 100 pt, wp:wrapSquare wrapText bothSides, distT 20, distB 30, distL 25, distR 15 (all pt).
The anchor paragraph then carries 700 single-letter words.
Expected: picture bounds x 72 to 172, y 72 to 172. Lines beside it start at x 187
(172 plus distR 15). Text is back at the left margin (x 72) on the first line below
y 202 (picture bottom 172 plus distB 30).

Page 2: wp:anchor, positionH relativeFrom page with align right, positionV relativeFrom page
offset 100, 100 x 80 pt, wp:wrapNone, followed by one short paragraph.
Expected: picture bounds x 512 to 612, y 100 to 180.

Page 3: wp:anchor behindDocText (behindDoc 1), positionH relativeFrom column offset 0,
positionV relativeFrom paragraph offset 0, 100 x 100 pt, wp:wrapNone, followed by 200 words.
Expected: picture bounds x 72 to 172, y 72 to 172, and the text flows over it from x 72.

LibreOffice (soffice, headless) renders the same input with these bounds. Measured there and in
output.pdf: page 1 picture (72, 72)-(172, 172) with beside lines starting at x 187 and full width
from the line at y 210 down; page 2 picture (512, 100)-(612, 180); page 3 picture (72, 72)-(172, 172)
with text from x 72. Line glyph tops differ by about 1 pt between renderers; box edges agree.

output.pdf is this converter's rendering of input.docx.
