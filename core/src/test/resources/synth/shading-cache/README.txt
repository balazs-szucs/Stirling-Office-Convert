Synthetic shading-cache fixture (generated in-code, no external files).

input.pdf: 200x200pt page, 80 small rectangle fills sharing two shading
pattern resources.
- 40 rectangles (top rows) filled with one axial shading whose function
  is a sampled (type 0) red-to-blue ramp over coords 0 0 200 0.
- 40 rectangles (bottom rows) filled with one radial shading
  (green to yellow, coords 100 60 0 100 60 50), type 2 function.
The same transform applies to every fill of each pattern, so one
gradient definition per shading must appear in the SVG output.

output.svg: PdfToSvg.writePage output for input.pdf. It must contain
exactly one linearGradient and one radialGradient definition, each
referenced by all 40 fills of its pattern. Byte-identical between
runs; shading sampling is cached by the shading dictionary, so the
sampled function is evaluated once per page, not once per fill.
