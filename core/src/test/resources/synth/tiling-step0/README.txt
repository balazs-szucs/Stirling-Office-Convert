Tiling pattern with /XStep 0 and /YStep 0 over a 20x20 /BBox, filled over a 200x200 area.
output.svg is the PDF to SVG conversion of input.pdf. The zero steps default to the
BBox size (as in MuPDF and PDFBox), so the tile repeats every 20pt instead of being
left as the grey fallback.
