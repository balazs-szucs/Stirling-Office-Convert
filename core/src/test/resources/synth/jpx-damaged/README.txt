Damaged JPEG 2000 codestreams must fail loudly, not decode silently partial.

valid.j2k / valid-ml.j2k / valid-mt.j2k: opj_compress (OpenJPEG 2.5.4) of a
generated 128x96 PPM (gradient/checker/quadrants), -n 4 -r 20 (valid-ml.j2k:
-r 20,10,5, three layers so LRCP and RLCP packet orders differ;
valid-mt.j2k: -t 32,32, twelve tiles).
input.pdf: minimal PDF drawing trunc55 (valid.j2k cut at 55%) as a
JPXDecode image, with a red rectangle after the image.
output.png: GuardedRenderer render of input.pdf after the fix --
image area left blank, red rectangle drawn, conversion leftOut.

The test mutates the valid codestreams in code: truncation, a missing
tile (cut before the tile part), a SIZ subsampling lie (component 1
dx 1->2 under an MCT coding style), a COC levels lie, and a COD
progression-order lie on the multi-layer file. Each must throw;
the valid files and equivalent single-layer order changes decode.
