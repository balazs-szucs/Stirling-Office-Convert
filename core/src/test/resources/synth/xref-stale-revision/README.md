# Stale revision served when the final startxref / %%EOF is damaged

Synthesized by the xrefexpert generator (`scripts/gen.py`): a
3-page seed (1 Catalog, 2 Pages, 3-5 Page, 6-8 content streams,
9 Font, 10 Info) plus an appended revision replacing content
object 7 (`P2BRAVOtwo` -> `P2REVISEDtwo`).

- `input-startxref-to-content.pdf` (op `startxref_to_obj6`): the
  final `startxref` points into object 6 instead of at the last
  xref section. PDFBox stops at the first revision and the
  conversion silently emits the superseded text `P2BRAVOtwo`.
- `input-eof-missing.pdf` (op `eof_missing`): final `%%EOF`
  removed; same stale result from PDFBox.

MuPDF and PDFium recover the latest revision in both cases
(`fixed-*.pdf` via `mutool clean`). Fix: after a tolerant parse,
compare the last physical occurrence of each referenced
(contents/fonts/pages) object in the appended region with the
parsed xref offsets; when the latest occurrence is unrepresented,
rebuild by scan (last occurrence wins) and accept it only at the
same page count. Intact incremental files represent every later
occurrence and are parsed as stored (`XrefStaleRevisionTest`).
