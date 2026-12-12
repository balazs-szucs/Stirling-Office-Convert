4-bit grayscale checkerboard image with FlateDecode TIFF predictor 2 (packed rows).

Before the fix the converter threw "TIFF prediction below 8 bits is not decoded"
and the whole conversion failed. Predictors.tiffPacked now handles 1/2/4-bit
components packed at row byte boundaries; the image decodes and converts.
output.pdf was made from input.pdf by this branch's CLI (--optimize).
