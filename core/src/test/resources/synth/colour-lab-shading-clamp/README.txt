Axial shading torture page for fix/colour-lab-shading-clamp.
Open input.pdf and output.svg side by side (render the SVG in a browser;
MuPDF's own SVG renderer mishandles these gradients and shows black).

Gradient       Expected (MuPDF/Ghostscript)        Fixed converter        Pre-fix converter
Lab left       ~(253,246,253) both                 (253,246,254)          near-black #030405 stops
Lab centre     (204,16,223) / (204,17,224)         (205,17,224)           near-black
Lab right      same as centre (extend)             (205,17,224)           near-black
RGB control    red -> blue gradient                same                   same
CMYK control   cyan -> yellow gradient             same                   same

Root cause: PDFBox 3.0.8 PDShading.evalFunction clamps function results
with a 0..1-per-component clamp; PDLab needs L 0..100 and a/b per Range,
so Lab shading colours collapsed to L=1 (near black). The fix evaluates
the shading function directly and clamps per colour space in PdfColours.

output.svg was produced by the fixed converter (pdf -> svg); gradient
stop colours in the file are #ffffff ... #cd11e0 for the Lab shading.
