Synthetic HTML-to-PDF fixture for table span/grid placement.

input.html: one ruled table exercising a full-width header cell (colspan=3),
a 2x2 block cell (colspan=2, rowspan=2), cells displaced by taken columns,
a rowspan=99 cell clamped at the table end, and a nested table inside a cell.
These are the HTML shapes corresponding to the span geometries locked in by
the ruling-line inference tests (missing vertical/horizontal rulings merge
elementary cells into colspan/rowspan cells).

output.pdf: the PDF produced from input.html by the topdf converter
(OfficeToPdf). HtmlTablePlacementTest converts input.html again and requires
the same page count and the same extracted text positions (page, character,
x, y) as this file, so any placement drift fails the test.

Regenerate output.pdf only when a layout change is intended, by converting
input.html with OfficeToPdf and replacing this file; record the reason in
the commit message.
