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
- `input-type2-middle.pdf`: same seed, bogus type-2 entry moved to
  content object 7 (middle page), generated for this change.
- `input-xref-predictor-columns99.pdf` (MU02 `xref-predictor-cols99`):
  xref-stream predictor `/Columns 99`; marker text `HelloMU02`.
- `input-bad-contents-offset.pdf` (RD10-E): classic xref entry for
  page 2's Contents object 6 points at the font object's offset
  (both entries read 593 in the file).

`fixed-*.pdf` are the same files after `mutool clean` (MuPDF repair).
PDFBox never threw for these inputs, so the scan-based `Salvage`
rebuild in `PdfFiles` never ran. Fix (lazy, signal-gated): at open,
only cheap signals trigger the scan rebuild — declared `/Count` vs
reachable leaves, first/last page Contents/font probes, and a raw
classic-xref offset-vs-header check for the probed Contents. A
damaged middle page is caught at use time by `GlyphCollector`,
which grafts the rebuilt stream (same object number) or fails that
page loudly. Covered in-code by `XrefCompletenessTest`.
