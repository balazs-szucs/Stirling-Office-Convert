# default-font-size - style-less paragraphs must render at 12pt

`input.odt`: hand-built ODT (no paragraph `default-style`, no `text:style-name`
on the table cell paragraphs), 14cm page, table with a repeating spanned
header row and 39 rows.

- `lo.pdf`: LibreOffice 26.8 `soffice --convert-to pdf` - 3 pages, 19 rows/page.
- `output.pdf`: this converter - 3 pages, 19 rows/page (identical split).

Before the fix the converter emitted no font size for style-less paragraphs,
so they fell back to the DOCX renderer's 10pt default: 2 pages, 23 rows/page,
row pitch 11.5pt vs LO's 13.8pt. After: pitch 13.8pt, cell x-offsets equal,
pagination and text identical. Pixel diff at 72dpi is 2.65%/2.87%/0.17%
(pages 1–3); the residue is Times-vs-Liberation glyph rasterization
(Liberation Serif is substituted here), not geometry.

Fix: `OdtWriter.stylesXml` emits `fo:font-size=12pt` (the ODF initial size)
in `docDefaults` when the document has no paragraph default size.
Test: `OdtTest.theDefaultFontSizeIsTwelvePointsWithoutADefaultStyle`.
