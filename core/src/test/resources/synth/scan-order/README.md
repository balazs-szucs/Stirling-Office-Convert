# Salvage follows /Kids order and ignores object headers inside streams

`input.pdf` is a two-page PDF whose catalog object has been overwritten with
NUL bytes (same length, so no offsets move) and whose xref section cannot be
used. The page tree survives and lists the pages as `[6 0 R 2 0 R]`
(`KIDFIRST` on page object 6, `FILEFIRST` on page object 2), although object 2
is stored first in the file.

The byte-scan rebuild used to order salvaged pages by file offset, so the
recovered document read `FILEFIRST KIDFIRST` - the right pages in the wrong
order, silently. It also scanned raw bytes for `N G obj` headers without
skipping stream data, so a content or metadata stream containing the bytes of
a fake page object invented an extra blank page.

`output.pdf` is the same input passed through the fixed `--optimize` (which
repairs damaged PDFs): `qpdf --check` is clean and `pdftotext` reads
`KIDFIRST` on page 1, `FILEFIRST` on page 2. The rebuild now walks the
surviving `/Kids` tree for page order (pages the walk never reaches follow in
file order) and skips object headers that lie inside stream data.

Regression tests: `SalvageScanOrderTest` (unit) covers this fixture's shape
plus a fake page object inside a metadata stream.

Background (GitHub issues describing the same failure shapes in other readers):

- LaurenzV/hayro#1818 - brute-force page recovery must say when page order is file order, because it may differ from the original
- pdfminer/pdfminer.six#493 - damaged xref chains make readers lose earlier pages or reorder the survivors
- CloudRaker/libpdf-core#15 - verify what sits at an xref offset and rebuild deliberately, not by scanning blindly
- Robin-IA/Congressional-Letters-Dev#559 - truncated-file salvage recovers surviving pages; their order and completeness must be honest
