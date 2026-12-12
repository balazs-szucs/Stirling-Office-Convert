Synthetic trio for EPUB metadata -> PDF docinfo/XMP (eb09).
A-rich.epub: EPUB3, ill-first creator + 2x aut + unroled + edt/bkp contributors,
  main+subtitle titles, en-GB/fr languages, 2 subjects, publisher, description,
  rights, dc:date 2020-05-17, dcterms:modified 2024-01-02, series 2.5 + plain
  collection, uuid/isbn/doi identifiers, cover page in spine.
B-fallback.epub: EPUB3, no aut creator (ill + unroled + edt contributor),
  fr only, manifest-only cover-image (not in spine).
C-legacy.epub: EPUB2, opf:role creators (ill, aut x2), calibre:series 3,
  meta cover (EPUB2 style), de.
A-rich-output.pdf: PDF made with this branch from A-rich.epub.
Its Author is the two aut creators joined '; ', Lang en-GB, and its XMP
carries dc:title/dc:creator/dc:subject/dc:language plus the unique dc:identifier.
Probe readbacks (pre/post, pikepdf+qpdf) live outside the repo in
jpdfium-output/office-convert-sweep/subagents/eb09-meta/.
