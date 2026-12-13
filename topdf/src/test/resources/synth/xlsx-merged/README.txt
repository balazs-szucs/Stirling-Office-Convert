Synthetic XLSX -> PDF fixture: merged cells and repeating print titles.

input.xlsx (generated with openpyxl, no stored row heights):
  - A1:F1 is one merged, centre-aligned, wrap-text title cell. At the merged
    width its text needs two lines, so row 1 must grow to two lines.
  - Rows 1:2 are the print titles (defined name _xlnm.Print_Titles =
    'Merged'!$1:$2): the merged title row and the Sales/Region/Amount header
    row repeat at the top of every printed page.
  - A3 "AfterTitle" is the first body row below the titles; rows 4-220 are
    filler items that paginate over several pages.

output.pdf is input.xlsx converted by this project (XlsxRenderer). It shows
the merged title wrapped over its two lines, centred across A1:F1, with
the row grown to fit (the second line does not collide with
"AfterTitle"), and rows 1:2 repeated on every page.

MergedTitlesTest.synthMergedWorkbookConvertsAsItsGoldenPdf converts
input.xlsx again and compares the extracted text of every page with
output.pdf, and checks the wrapped lines clear the rows below them.
