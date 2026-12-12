CalRGB calibration in the SVG lane (fd96 probe, 2026-12-12)

input.pdf holds two CalRGB swatches at gamma 2.2 / D65 plus controls.
output.svg is input.pdf after PdfToSvg with CalibratedColours seeded
(the same seeding the extract lanes already did via PageReader).

Swatch          Operands    Before (raw)      After        MuPDF        Ghostscript
CalIdent_mix    0.2 0.4 0.8 #3366cc (raw)     #0088cf      (0,134,214)  (0,134,207)
CalIdent_red    0.214 0 0   #370000 (raw)     #5d0008      (90,0,7)     (93,0,8)
CalSrgbMtx_mix  0.2 0.4 0.8 #3366cc (raw)     #2f66cd      (47,102,205) (45,101,206)
DevRGB_mix      0.2 0.4 0.8 #3366cc             #3366cc      (51,102,204) (51,102,204)

PDFBox 3.0.8 PDCalRGB.toRGB returns the operands unchanged for a
gamma-2.2/D65 CalRGB space, so the SVG lane (which never seeded
CalibratedColours) copied CalRGB operands straight into fills while
the extract lanes rendered them calibrated. Seeding Bradford-adapts
the matrix and resets the white point, after which PDFBox converts.
