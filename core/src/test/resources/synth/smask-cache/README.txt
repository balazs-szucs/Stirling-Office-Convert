Synthetic soft-mask cache fixture (built in code by SmaskCacheTest.twoMasks()).

input.pdf: 300x300pt page, red background. Two luminosity soft masks in
DeviceGray transparency groups: GA is opaque on the left half, GB opaque on
the right half. Blue fills use GA, then GB, then GA again, then GB again.
output.png: GuardedRenderer render of input.pdf at scale 2 (600x600, RGB)
after the soft-mask raster cache. The cached render is pixel-identical to
the uncached render (asserted full-image in SmaskCacheTest): top row blue
on the left only, middle row blue on the right only.
