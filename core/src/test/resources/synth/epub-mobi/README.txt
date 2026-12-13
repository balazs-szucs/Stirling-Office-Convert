Synthetic EPUB-to-MOBI fixture (generated content, no real book material).

Provenance: the source EPUB was built in code (scripted zip) with styled
chapters (CSS h1 chapter / h2 section classes), a cover and two content
images (120x80 and 200x120 PNG), an external https link, an internal
cross-chapter link, a footnote with back-link, a 2x2 table, a list, and a
nested TOC (EPUB 3 nav plus NCX: Chapter One Alpha containing Section One
Alpha, then Chapter Two Beta and Chapter Three Gamma). SOC converts EPUB
to PDF (topdf) and PDF to MOBI/AZW3 (core); there is no direct
EPUB-to-AZW3 route.

input.pdf   The PDF SOC made from that EPUB (3 pages, "FD346 Synth Book").
output.mobi The MOBI/AZW3 core made from input.pdf (Kf8Writer). Its flow
            text carries every chapter, the table cells, the footnote text
            and the external link; its picture records are the three PNGs
            plus the rendered cover JPEG; its NCX lists the book-title page
            and the three chapters with the section nested under chapter
            one. The EPUB writer's synthetic "Start" TOC entry (for the
            untitled cover chapter) is not repeated in the NCX: the MOBI
            guide already carries the "Start" reading position, as in
            calibre's MOBI tables of contents. Calibre reads the book and
            its round-trip TOC lists FD346 Synth Book, Chapter One Alpha,
            Section One Alpha, Chapter Two Beta, Chapter Three Gamma.

EpubMobiSynthTest converts input.pdf again and requires every PDB record
to be byte-identical to output.mobi. Only the PDB header timestamps
(outside the records) may differ between runs.
