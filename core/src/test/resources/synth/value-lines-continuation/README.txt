Value-lines continuation: open input.pdf, then output.xlsx (tables-only XLSX, converted with the fix).
Check the grid below in a spreadsheet app.

input.pdf is one unruled block (Helvetica 10, baselines from the top of the page):
  y110  Name            Qty
  y144  Alpha first     3
  y157  alpha second        <- tight leading (13pt under the line above), under column A
  y178  Beta only       2
  y212  Gamma only      5
At this leading the block is read as text, not as a detected table, so tables-only output
(CSV, and XLSX with a sheet per table) keeps it through the value-lines rescue: lines holding
two or more separate values become rows.

Expected output.xlsx (one sheet, defined name Page1_Table1 = $A$1:$B$4):
  A1 Name                 B1 Qty
  A2 Alpha first          B2 3
     alpha second         (same cell A2, on its second line)
  A3 Beta only            B3 2
  A4 Gamma only           B4 5

Before the fix the rescue kept only lines with two or more values, so the single-value
continuation line was dropped: A2 read only "Alpha first" and "alpha second" appeared
nowhere in the output. A single-value line at ordinary leading (30pt under the line above)
is still left out, as are titles and lone values.
