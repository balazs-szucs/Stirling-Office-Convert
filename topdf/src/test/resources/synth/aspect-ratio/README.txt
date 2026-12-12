aspect-ratio fixture (branch fix/html-aspect-ratio)

input.html   - five boxes exercising aspect-ratio sizing
output.pdf   - this renderer's output for input.html

Expected painted sizes (1pt = 1px at 72dpi, verified against Chromium
headless --print-to-pdf with @page margin 0):

  red    width:200px; aspect-ratio:2                      150 x 75
  blue   width:200px; aspect-ratio:2; padding:20px        180 x 105 (content-box)
  green  same + box-sizing:border-box                     150 x 75
  orange height:100px; aspect-ratio:2                     150 x 75 (width from height)
  purple width:160px; aspect-ratio:16/9                   120 x 67.5

aspect-ratio:auto is ignored; a definite height wins over the ratio;
min-height wins when larger; content taller than the ratio grows the box.

Regenerate output.pdf by converting input.html with OfficeToPdf
(see HtmlLayoutTest.aspectRatio* for the automated assertions).
