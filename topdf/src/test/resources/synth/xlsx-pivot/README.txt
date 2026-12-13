Input: hand-built XLSX (build_fixture.py). Sheet "Data" is a small Region/Product/Sales
table. Sheet "Report" carries a pivot cache definition, cache records and a pivot table
definition (Sum of Sales by Region, grand totals on) beside the result cells Excel cached
in sheetData (East 30, West 12, Grand Total 42). Sheet "Trends" carries three x14
sparkline groups in its extLst: a red line sparkline with markers and a magenta high
marker (B2:F2 -> G2), a blue column sparkline (B3:F3 -> G3) and a green/red win/loss
sparkline (B4:F4 -> G4).
Output: PDF made with this branch's CLI from input.xlsx. The pivot page shows the cached
result cells as plain cells; the Trends page shows all three sparklines in column G.
Run: python3 build_fixture.py input.xlsx && java -jar cli/build/libs/stirling-office-convert-cli.jar input.xlsx -o output.pdf
The same workbook is built in code by XlsxPivotSparklineTest (RawXlsx), which also covers
a sparkline in an otherwise empty column and broken/oversized sparkline groups.
