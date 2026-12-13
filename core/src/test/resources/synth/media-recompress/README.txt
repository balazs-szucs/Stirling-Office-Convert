FD248 media-recompress synth trio
=================================

input.pdf   One LETTER page carrying a single 2400x1800 JPEG (quality 0.92)
            drawn at 72,500 with size 144x108 pt, i.e. displayed 2.0 x 1.5 in.
            The picture is a smooth synthetic "photo": a diagonal gradient,
            sinusoidal bands and 42 Gaussian blobs (seed 248).
output.docx COMPACT conversion of input.pdf with the FD248 fix.
            Media: word/media/image1.jpeg, 480x360 px, 14580 bytes.
            Display extent in word/document.xml: 2.0 x 1.5 in.

Before the fix the raw-JPEG fast path copied the source JPEG unchanged:
2400x1800 px / ~218 KB embedded for a 2-inch-tall display (1200 dpi).
COMPACT now bounds embedded media by the part's display extent: the
embed target is 220 dpi along the larger drawn side (440 px here); the
decoder subsampling step (source/needed) yields 480x360, at most twice
the needed side (880 px). Decoded images below the JPEG size threshold
that entered as JPEG/JPX are recompressed as JPEG at quality 0.9 when
that beats PNG by the existing 0.7 margin, so a downscaled photo does
not balloon into PNG. Pictures.LOSSLESS is unchanged on purpose.

Measured on this trio (fresh COMPACT conversion, MediaRecompressTest):
  source JPEG            2400x1800, 217583 bytes embedded by LOSSLESS
  COMPACT media          480x360, well under 60000 bytes
  RMS error at display size (288x216, i.e. 144 dpi rendering of the
  2 x 1.5 in extent), PDF-decoded source vs DOCX media: ~1.3 / 255.

How to regenerate: build a 2400x1800 smooth gradient+Gaussian-blob
image (seed 248), embed it with PDFBox JPEGFactory (0.92f) at
72,500 144x108 on a LETTER page, then convert with
OfficeConvert.Settings.defaults() (COMPACT). The test re-derives the
reference by decoding the image XObject out of input.pdf, so it does
not depend on the generating program.

Scope note: the same MediaEncoder.image() path feeds DOCX, PPTX, ODT
and EPUB, and MediaRecompressTest checks the bound in all four
(EPUB cover excluded: it is a page rendering, not a placed image).
