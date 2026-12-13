DOCX embedded charts — synthetic trio for :topdf

input.docx   WordprocessingML with three chart frames, each 360x180pt:
  1. Classic chart (c:chart -> word/charts/chart1.xml, cats Alpha/Beta/Gamma)
     wrapped in mc:AlternateContent, Choice Requires="c", with a w:drawing
     picture fallback (media/fba.png: white, grey axes, blue #4472C4 bars).
  2. Classic chart (word/charts/chart2.xml, cats North/South/East) in a
     Choice Requires="c" with NO mc:Fallback.
  3. ChartEx chart (cx:chart -> word/charts/chart3.xml) in a
     Choice Requires="cx1" with a VML w:pict/v:imagedata fallback
     (media/fbc.png: white, grey axes, green #70AD47 bars).

output.pdf   input.docx converted by :topdf OfficeToPdf at the commit that
             adds this trio. Expected rendering:
  1. The blue fallback picture (the chart part behind the Choice is not
     drawn; "Alpha" does not appear as text).
  2. The chart drawn natively from chart2.xml cached values ("North",
     "South", "East" appear as text).
  3. The green VML fallback picture (no chart text).

Consumed by DocxChartTest.theSynthDocxChartsTrioConvertsAsItsOutputPdfShows,
which reconverts input.docx and compares text with output.pdf plus the
blue/green bar pixel counts above.
