# Double borders rendered single

`input.pdf`: LibreOffice render of the DOCX form of a model probe
document (paragraph shading, run highlight, boxed run, double-ruled
heading, single-ruled heading, double-bordered table cells).
This is a sink-level fixture: the PDF extractor does not populate
`doubled` borders yet (only model JSON does), so the double borders
cannot be driven end-to-end from PDF today.

`output.rtf`: the same model document through `RtfWriter` after the fix.
`lo.pdf`: LibreOffice render of `output.rtf`.

## Before / after (MuPDF `input.pdf` vs LibreOffice render, 110 dpi)

| Metric | Before | After |
|---|---|---|
| Page pixel-diff (whole probe page) | 0.96% | 0.64% |
| RTF census `brdrdb` | 0 | 17 (1 paragraph + 16 cell sides) |
| RTF census `brdrs` at full width for doubled borders | yes | no (third width) |

Before: `borderBottomDouble` and `Table.Border.doubled` were written
as `\brdrs` at full width: one line. After: `\brdrdb` at width/3,
matching the DOCX writer; LibreOffice renders the paired lines.

In-code test: `RtfWriterTest.doubleBordersStayDouble`.
