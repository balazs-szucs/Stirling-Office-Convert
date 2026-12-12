SVG url(#gradient) fixtures for the raster SVG painter (Svg.java).

Inputs:
  linear.svg  red -> yellow -> blue linearGradient on a rect (objectBoundingBox)
  radial.svg  white -> blue radialGradient on a circle (objectBoundingBox)

Outputs:
  linear-converter-output.pdf / radial-converter-output.pdf
  Produced by OfficeToPdf.convert on the .svg inputs (standalone .svg files go
  through the vector SvgDraw path, which already rendered gradients; the PDFs
  are kept as visual references). Verified by rendering: linear left reddish,
  mid yellow, right bluish; radial centre white, edge blue.

The defect fixed here was in the inline raster path: fill/stroke url(#id)
always painted flat grey 0x808080. SvgTest pixel tests in
topdf/src/test/java/stirling/software/officeconvert/topdf/html/SvgTest.java
cover that path: linearGradientFillInterpolatesBetweenStops,
radialGradientCentreIsTheInnerStop, userSpaceGradientAndFallbackAndHrefInheritanceWork,
strokeGradientAndStyleStopsWork.
