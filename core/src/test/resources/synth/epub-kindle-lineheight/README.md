# Kindle EPUB line-height of smaller text (synthesized)

- `input.pdf` — synthesized (PyMuPDF): a 24pt Helvetica-Bold title, 12pt
  Times body lines at 14.4pt pitch, tight 12pt lines at 10pt pitch, 10pt
  Courier lines at 22pt pitch, 9pt Helvetica lines at 10.8pt pitch, an
  18pt Times-Italic pair at 21.6pt pitch and 8pt Helvetica caption lines
  at 9.6pt pitch, each block headed by a unique `FD370...` marker.
- `output.epub` — produced from `input.pdf` by the fixed build
  (`OfficeConvert` CLI, `--device kindle`). Unzip and check
  `OEBPS/text/ch1.xhtml` / `ch2.xhtml`: every paragraph carries
  `line-height:1.2`, including the 10pt mono, 9pt small and 8pt caption
  paragraphs (their runs keep `font-size:0.83em`, `0.75em` and `0.67em`).

## Bug this fixture is about

On `origin/main` 386b68f8, a Kindle EPUB (`--device kindle`) gave those
smaller-text paragraphs `line-height:1` — tighter than the book's own
`body{...;line-height:1.2}`. Their exact line heights (12pt, 10.8pt, 9.6pt,
each 1.2x their own size) were divided by the Normal style's 12pt size
instead of the paragraph's own text size (10.8/12 = 0.9, clamped to 1).

Fix: `HtmlBlocks` sizes the ratio by the paragraph's own dominant run
size (by characters, falling back to the style size), mirroring how the
exact line height was settled; tablet EPUBs are unchanged.

## Deterministic repro

The in-code regression test is `PdfToEpubTest.kindleSmallerTextKeepsItsOwnLineHeightRatio`:
a PDFBox-synthesized PDF with 12pt body and 9pt small lines. On unmodified
main the small paragraph is `<p style="margin-top:45.3pt;line-height:1;">`;
with the fix it is `line-height:1.2`, and the tablet output still carries
`line-height:10.8pt`. This fixture is for human eyeballing of the
end-to-end PDF-to-EPUB output across six sizes.
