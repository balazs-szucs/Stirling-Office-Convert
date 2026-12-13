Synthetic tiling-pattern fixture for TileCacheTest.

input.pdf: one 612x792 page built in code by the test builders (coloured
tiling P1 with a 120-rectangle cell, uncoloured tiling P2 with an 80-rectangle
cell behind the [/Pattern /DeviceRGB] colour space CSRGB, and step-zero
tiling P0 whose steps fall back to its bounding box). The page paints 60
coloured rectangles (colour set before every fill), 40 uncoloured rectangles
alternating red and blue (colour set before every fill), and 10 step-zero
rectangles.

output.png: GuardedRenderer render of input.pdf at scale 1.0, ImageType.RGB.
The test compares rendered pixels exactly, so any change in tile caching
that alters anchoring, colour selection, or the step-zero default fails here.
Regenerate both files only when the intended rendering changes, by saving
the same in-code document and rendering it locally.
