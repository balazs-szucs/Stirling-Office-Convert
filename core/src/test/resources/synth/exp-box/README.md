# exp-box fixture: print-shop page boxes

`input.pdf` (regenerate with `python3 make-input.py`) is a 2-page hand fixture
for checking page-box semantics by eye. Open it in any viewer: what you see is
the CropBox, not the MediaBox.

| Page | MediaBox | CropBox | BleedBox | TrimBox | ArtBox | UserUnit | Displayed (MuPDF @72dpi) |
|---|---|---|---|---|---|---|---|
| 1 print | [-36 -36 648 828] | [0 0 612 792] | = MediaBox | [36 36 576 756] | [72 72 540 720] | – | 612×792 |
| 2 banner | [0 0 1000 250] | [100 25 900 225] | – | – | – | 2.0 | 1600×400 |

Page 1 has a negative MediaBox origin and red/blue bleed strips **outside**
the CropBox: they must not render, and the text "IN BLEED ONLY" at (-20,-20)
must not extract. Page 2's crop is 800×200 user units; UserUnit 2.0 makes it
1600×400 points, and "OUTSIDE CROP" must not extract.

Outputs (reference, produced with MuPDF 1.28.5):

- `outputs/mupdf-render-1.png` / `-2.png` at 36 dpi (306×396, 800×200 px)
- `outputs/mupdf-text.txt`: bleed/outside-crop text absent
- `outputs/boxes-qdf.pdf`: `qpdf --qdf` dump showing the stored arrays

Expected from Stirling Office Convert (post-fix): PDF→HTML `@page` sizes
`612pt 792pt` and `1600pt 400pt`; PDF→DOCX sections 12240×15840 and
32000×8000 twips; PDF→text same as `mupdf-text.txt`. PDF→PDF (optimize)
keeps every box verbatim.
