input.pdf: synthetic PDF built in code by IccCacheTest helpers. Four pages, each drawing one
200x200 image. The first three are CMYK images, each carrying its own copy of the same
ICCBased profile stream (CGATS001Compat-v2-micro, /N 4, /Alternate /DeviceCMYK); the fourth
is an sRGB ICCBased image (/N 3, /Alternate /DeviceRGB). Pixel rows are a deterministic
pattern of the sample coordinates, so the images differ only in their seed offset.
output.pdf: input.pdf after PdfOptimizer.optimize with images at 150 dpi, quality 0.7.
Regenerate both with the builders in optimize IccCacheTest; the fixture guards the shared
ICC profile cache in core IccSpaces and jpx Profiles.
