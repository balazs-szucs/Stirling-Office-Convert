XLSX sparklines + cached pivot cells (FD495)
============================================

input.xlsx  Synthetic workbook (built by subagents/fd495-sparklines/make_trio.py,
            RawXlsx-style parts written by hand):
  - Row 2: values 1,5,2,8,3,4 in A2:F2; a line sparkline
    (x14:sparklineGroup type="line", red series, markers + high marker)
    with xm:f=$A$2:$F$2 and xm:sqref=G2.
  - Row 3: values 2,4,1,5,3,2 in A3:F3; a column sparkline
    (green series) at G3.
  - Row 4: values 3,-2,4,-1,2,-3 in A4:F4; a winLoss sparkline
    (blue series, red negatives) at G4.
  - Rows 6-9: cached pivot-result cells (Region / East 12345 /
    West 6789 / Total 19134) plus a minimal pivotTableDefinition
    part (xl/pivotTables/pivotTable1.xml) related from sheet1.
    The pivot cells are ordinary sheetData values, so they must
    print as text; the pivotTable part itself carries no cells.

output.pdf  Output of this converter (OfficeToPdf) after the FD495 fix:
            the three sparklines are drawn vectorially inside G2/G3/G4
            from the cached source values, and the pivot cells print.

The JUnit test XlsxSparklineTest.synthFixture... converts input.xlsx and
also asserts the same colours/text are present in output.pdf.
