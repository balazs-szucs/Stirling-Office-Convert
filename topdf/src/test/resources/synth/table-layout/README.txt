Synthetic DOCX table-layout probe (FD216).

input.docx: Letter pages, 1 inch margins (text column 468 pt, 1440 dxa = 72 pt),
Liberation Sans 10 pt, single bordered tables. output.pdf is this converter's
rendering of input.docx. Word boxes below are cell text starts; consecutive
cell starts differ by the column width.

Case A (fixed, tblGrid 1440/2880/1440 dxa, no tblW, long content in cell 1):
  columns 72 / 144 / 72 pt exactly as gridded, regardless of content.
Case B (fixed, tblGrid 1440 x 3 dxa, tblW 7200 dxa):
  grid stretched proportionally to the declared table width: 120 / 120 / 120 pt.
Case C (fixed, tblGrid 1440 x 3 dxa, tblW 7200 dxa, tcW 1440/2880/2880 dxa):
  cell preferred widths total 360 pt against a 216 pt grid, so the grid is
  stale and the tcW columns are drawn: 72 / 144 / 144 pt.
Case D (fixed, tblGrid 2880 x 3 dxa, tblW 4320 dxa, jc right):
  grid shrunk proportionally to the declared width and pinned to the right
  margin: 72 / 72 / 72 pt, first cell text at x = 329.4 pt.

LibreOffice (soffice headless) renders A, B and D with the same column
widths. It ignores tcW when a grid is present, so it renders C at the
stretched grid (120 / 120 / 120) where this output follows the tcW totals;
that is the one deliberate oracle deviation (see REPORT or the grid/tcW
arbitration in ColumnWidths).

Regenerate input.docx with the probe generator kept with the FD216 report
(four fixed tables as above; no other content).
