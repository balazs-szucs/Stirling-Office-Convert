# EPUB TOC fixtures (synthetic)

Both PDFs are hand-generated (PyMuPDF, Helvetica/Times) heading-rich books
with an 11pt body, used by `PdfToEpubTest`.

- `deep-headings.pdf` — a 28pt title, then per chapter heading tiers at
  20/16/14/13/12pt bold (Heading1–Heading5 once classified), with body text
  between headings. Expected EPUB TOC: the title, each chapter, section,
  detail, subdetail and subsub at their depth.
- `chapter-labels.pdf` — a 28pt title, then per chapter a 14pt regular
  "Chapter N" label line immediately followed by the 20pt bold chapter
  title heading, then body. Expected EPUB: one chapter file per chapter
  holding label and title together (the label is not split into a
  chapter file of its own).
