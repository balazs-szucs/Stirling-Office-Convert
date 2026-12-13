Synth fixture for CssGradientCacheTest.theRecordedSynthFixtureRendersPixelForPixel.

input.html mixes, on one page:
- three sized boxes sharing one linear gradient (class .lin)
- two sized boxes sharing one radial gradient (class .rad, dark first stop)
- the same linear gradient at two different heights (Short/Tall)
- two grid items with no explicit height sharing a linear gradient (.cell, decorate path)
- one conic-gradient box: Gradient.parse rejects conic on this base, so the box
  falls back to its first-stop colour (see Css background seeding)
- two boxes with distinct inline linear gradients

output.pdf is the PDF produced from input.html by OfficeToPdf.convert.
The test converts input.html again and compares the rendered first page
pixel for pixel (worst channel difference at most 2) against output.pdf.
