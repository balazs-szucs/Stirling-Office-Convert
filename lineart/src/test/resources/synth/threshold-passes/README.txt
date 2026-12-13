Synthetic scanned-photo page for the line-art threshold pass tests.

input.pdf: 640x480 JPEG picture (seeded drawing with an uneven-light
gradient and noise) on one A4 page.
output.pdf: the same page after `--line-art otsu --codec flate`
(LineArt.Options Method.OTSU, Codec.FLATE), produced by the converter.

ThresholdPassesTest converts input.pdf with those options and compares
the bilevel pixels with output.pdf pixel for pixel; it does not compare
PDF bytes, which carry varying document identifiers and dates.
