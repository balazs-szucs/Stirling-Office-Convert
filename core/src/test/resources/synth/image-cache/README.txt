Image cache fixture (FD106): one set of images reused on every page.

input.pdf was synthesised with pikepdf/Pillow/ImageMagick: a deterministic
2400x1800 JPEG (with an 800x600 DeviceGray SMask), a deterministic
1728x2200 CCITT Group 4 image (BlackIs1 true) and a deterministic 800x600
1-bit Flate image mask, drawn at the same size on all 12 pages. Each page
carries its own resources dictionary with /DefaultRGB (CalRGB) and
/DefaultGray (CalGray) entries, which makes PDFBox create a new
PDImageXObject wrapper per page, so its per-wrapper decode cache cannot be
reused across pages.

output.txt records the DOCX media and SVG hashes captured from the converter
before decoded-image caching was added. ImageCacheFixtureTest converts this
file to DOCX (twice, the second run serving decodes from the cache) and to
SVG pages 1-4 (twice) and asserts those hashes, proving the cache does not
change any output byte.
