# Wide page tree (3,000 pages)

`input.pdf` (235 KB, generated): one root `/Pages` node whose `/Kids`
array lists 3,000 minimal `/Page` dictionaries inheriting `/MediaBox`
from the root. No content streams. `output.txt`: TXT conversion output
(blank pages, so no text).

Why it matters: `PdfFootprint.estimate` samples pages spread over the
whole document, and admission must refuse or admit from that estimate.
Resolving each sample through PDFBox `getPage(index)` re-resolves every
root kid per sample, so the estimate itself grew with
pages x sampled-pages and took ~65 s (1.1 GB allocated) on a 100,000-page
variant of this shape before any admission decision. The estimate now
walks the COS page tree once and returns the same value.

Expected `PdfFootprint.estimate(doc, 0, 0, 150)` here:
`60*256KiB + 3000*112KiB + 256MiB` (unscanned-picture charge; only
2,000 of the 3,000 pages are scanned) = 628,228,096 bytes.

Covered by `PdfFootprintHugePageCountTest` (this fixture, a 20,000-page
in-code tree under an allocated-bytes bound, a 5,000-deep chain, and
30,000 annotations past the scan budget).
