Tiling pattern without the required /BBox, used to fill a 200x200 area.
output.svg is the PDF to SVG conversion of input.pdf. With no BBox the pattern
cannot be tiled, so the fill is left unpainted (blank page), as MuPDF renders it,
instead of the grey fallback or a failed page.
