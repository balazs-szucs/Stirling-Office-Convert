XLSX embedded charts (FD463)
============================

input.xlsx
  One worksheet ("Data") holding Category/BarVal/LineVal rows (Alpha..Delta)
  and three charts anchored on the sheet: a column bar chart
  ("ProbeBarTitle", BarVal), a line chart ("ProbeLineTitle", LineVal) and a
  pie chart ("ProbePieTitle", BarVal), each under the one below.

  Generated synthetically with openpyxl (BarChart, LineChart, PieChart;
  chart height 7cm-ish / width 13, anchored at A7, A23 and A39). openpyxl
  writes xl/charts/chart1.xml..chart3.xml with series references only
  (<c:numRef><c:f>'Data'!$B$2:$B$5</c:f></c:numRef> and friends) and no
  cached values, which is exactly the shape some generators leave behind
  and Excel then fills in on open.

output.pdf
  The XLSX->PDF conversion of input.xlsx by :topdf after the FD463 fix.
  Each chart is drawn natively from the cells behind its references: the
  bar axis runs 0 to 35, the line axis 0 to 10, category labels
  Alpha/Beta/Gamma/Delta and the series names BarVal/LineVal appear, and
  the pie slices are labelled by category. Before the fix the same file
  printed only the titles over an empty 0 to 1.2 axis, with no warning.

Regenerating
  Rebuild input.xlsx with openpyxl as above, convert it with the converter,
  and replace output.pdf with the result. XlsxChartsTest converts
  input.xlsx and also checks the committed output.pdf, so keep the two in
  step. Probe variants used during the investigation (the same workbook
  with Excel-style caches injected, and with the bar chart wrapped in
  mc:AlternateContent plus a fallback picture) are not kept here; the
  fallback behaviour is covered by XlsxChartsTest instead.
