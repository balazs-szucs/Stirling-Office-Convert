Synthetic scanned page used by CcittJbig2Test.

input.pdf: one CCITT Group 4 (CCITTFaxDecode, K=-1) bilevel image,
1654x2339 (A4 at 200 dpi), drawn from repeated glyph-like shapes
(CodecsTest.glyphs with seed 11, thresholded with FIXED) and
written with PDFBox CCITTFactory, as a scanner driver would.

output.pdf: input.pdf after LineArt.convert with default options
(SAUVOLA/smaller-codec). The image is transcoded to JBIG2Decode
because the JBIG2 stream is smaller and decodes to identical pixels.

Sizes (bytes): input.pdf 354123, output.pdf 18364; converted image stream 17408 bytes.
