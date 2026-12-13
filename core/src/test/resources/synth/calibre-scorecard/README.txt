FD433 Calibre-scorecard fixture: PDF subject/keywords reach the EPUB package.

input.pdf is a two-page synthetic PDF (built with PyMuPDF for the FD433 probes)
whose document information carries:
  Title    "FD433 Metadata Probe"
  Author   "Pdf Author433"
  Subject  "Scorecard subject433"
  Keywords "alpha433, beta433, testing"

Calibre 9.16 (ebook-convert, isolated config) maps that metadata to EPUB OPF
dc:subject entries: the PDF Subject as one subject, then each keyword as its
own subject. output.txt records those four dc:subject lines verbatim; the fix
in PdfBook/EpubWriter must emit exactly them (in this order) for this input.
A PDF without Subject/Keywords must emit no dc:subject at all.
