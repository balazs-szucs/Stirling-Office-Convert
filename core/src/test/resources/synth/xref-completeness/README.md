# Opened-but-incomplete: xref lies that leave pages blank

Synthesized by the xrefexpert generator (`scripts/gen.py`) on a
3-page seed (objects: 1 Catalog, 2 Pages, 3-5 Page, 6-8 content
streams, 9 Font, 10 Info, 11 XRef stream; page texts `P1ALPHAone`,
`P2BRAVOtwo`, `P3CHARLIEthree`).

- `input-type2-entry.pdf` (op `xstm_row_type2_c1`): the xref-stream
  entry for content object 6 claims type 2 (compressed in object
  stream 12), which does not exist. PDFBox parses the document and
  silently leaves page 1 blank; MuPDF ignores the bogus entry,
  rescans, and recovers all pages.
- `input-predictor-columns.pdf` (op `xpred_columns_lie`): the xref
  stream's PNG predictor `/Columns` lies (3 instead of the row
  width), so every decoded row after the first is misaligned and
  most objects resolve wrongly or not at all; only page 3 survived.

`fixed-*.pdf` are the same files after `mutool clean` (MuPDF repair).
PDFBox never threw for either input, so the scan-based `Salvage`
rebuild in `PdfFiles` never ran. Fix: after a tolerant parse (and
page-tree repair), count pages whose Contents or fonts do not
resolve; when the scan-based rebuild resolves strictly more, use it.
Covered in-code by `XrefCompletenessTest`, including a table-xref
contents entry shifted onto the resources object.
