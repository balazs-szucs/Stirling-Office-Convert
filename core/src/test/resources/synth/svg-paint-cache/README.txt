Synthetic fixture for shared pattern/shading paints in PDF to SVG conversion.

input.pdf is a hand-built one-page 600 by 800 point PDF with no text. Its
content paints, in order:

- twelve rectangles filled with one coloured tiling pattern,
- eight stacked rectangles filled with one axial shading pattern,
- the same axial shading under a translated shading-pattern matrix,
- two rectangles filled with one radial shading pattern,
- one clipped shading fill (the sh operator) with the axial shading,
- one uncoloured tiling pattern filled in red and then in blue,
- one rectangle naming a missing pattern resource,
- one axial-pattern rectangle under a half-alpha graphics state, at the
  same coordinates as an earlier opaque fill.

output.svg is the byte-for-byte result of converting input.pdf with
PdfToSvg.writePage. SvgPaintCacheTest.theRecordedSynthFixtureConvertsByteForByte
asserts that equality, so any change to paint construction, definition
reuse or definition numbering fails here. Expected reuse in the recording:
one coloured pattern definition, one axial gradient for the stacked and
half-alpha fills and the shading fill, a second axial gradient whose
transform carries the 100 point pattern translation, one radial gradient,
and two uncoloured pattern definitions (red and blue). The missing pattern
paints the grey fallback.
