Inline SVG linear/radial gradient fills in HTML (raster painter path, Svg.java).
Before: both rects flat grey #808080 (url() fills had a grey stand-in).
After: left rect red->blue, right rect white->green (stop colours/offsets, objectBoundingBox).
Pattern url() fills still grey. Discriminating test: SvgTest.gradientFillsArePaintedNotGrey.
output.pdf = fixed converter (:cli:jar) on input.html.
