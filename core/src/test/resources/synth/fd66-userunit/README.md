# fd66-userunit fixture: MediaBox x UserUnit x CropBox x Rotate

`input.pdf` (regenerate with `python3 make-input.py`) is a 3-page hand fixture
for checking UserUnit interplay in page geometry. Displayed size is the
CropBox intersected with the MediaBox, converted by UserUnit to points, then
turned by Rotate.

| Page | MediaBox | CropBox | UserUnit | Rotate | Displayed (MuPDF) |
|---|---|---|---|---|---|
| 1 | [0 0 400 500] | [50 50 350 450] | 2.0 | - | 600x800 pt |
| 2 | [0 0 1224 1584] | [100 100 1124 1484] | 0.5 | 270 | 692x512 pt |
| 3 | [0 0 408 528] | - | 1.5 | - | 612x792 pt |

Pages 1 and 2 carry an `OUTSIDE CROP` label outside the CropBox; it must not
extract or render. Page 1's red rect sits at user (60,60) size 50x30, i.e.
display (20,720) size 100x60 pt in top-left origin.

Outputs (reference, produced with MuPDF 1.28.5):

- `outputs/mupdf-render-1.png` / `-2.png` / `-3.png` at 36 dpi (300x400, 346x256, 306x396 px)
- `outputs/mupdf-text.txt`: outside-crop text absent
- `outputs/boxes-qdf.pdf`: `qpdf --qdf` dump showing the stored arrays

Expected from Stirling Office Convert: PDF-to-HTML `@page` sizes
`600pt 800pt`, `692pt 512pt`, `612pt 792pt`; PDF-to-DOCX sections
12000x16000, 10240x13840 (text-first rotation handling) and 12240x15840
twips; PDF-to-text same as `mupdf-text.txt`.
