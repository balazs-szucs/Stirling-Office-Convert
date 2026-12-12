# Repeated rows: blank pages, hidden rows, styled and custom-height repeats

`input.ods` is a sheet with one data row, then in order: 1000 plain empty
repeated rows, 1000 hidden repeated rows, 300 rows of custom height (0.5in)
with no contents, and 300 styled (yellow, bordered) empty repeated rows,
each block followed by a marker row (`AFTERPLAIN`, `AFTERHIDDEN`,
`AFTERCUSTOM`, `AFTERSTYLED`).

`LO.pdf` is LibreOffice's headless ODS-to-PDF export (9 pages) and
`output.pdf` is this converter's output for the same input (9 pages).
Calc's PDF export leaves out pages with no content: the plain and
custom-height blank pages are gone, the hidden block takes no space
(`AFTERHIDDEN` sits directly under `AFTERPLAIN`), and the styled block is
printed (pages 4-8 carry the yellow bordered cells) because it draws
something. Before the fix the converter printed 19 pages for the plain
1000-row gap alone (and blank white pages for the styled block).

The same checks live in `OdsTest` (`blankPagesBetweenSpreadsheetRowsAreLeftOut`,
`aHugeHiddenRepeatTakesNoSpaceAndDoesNotPaginate`,
`styledRepeatedRowsKeepTheirPlace`,
`customHeightRepeatedRowsKeepTheirHeight`).
