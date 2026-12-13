FD274 JBIG2 blowup guard for photo / halftone pages
=====================================================

input.pdf
  One page (800x600 pt) holding one synthetic continuous-tone "photo":
  a 24x18 grid of random colours (seed 42, channels 80..199), upscaled
  bilinearly to 800x600, plus a sinusoidal luminance wave
  (18*sin(0.11x) + 14*cos(0.09y + 0.013x)). Embedded as a single
  DCTDecode (JPEG, ImageIO defaults) DeviceRGB 8-bit image; the encoded
  image stream is 34150 bytes. No text, no other images.

output.pdf
  input.pdf after LineArt.convert(path, path, Options.defaults())
  (SAUVOLA + SMALLEST) with the FD274 guard. The photo census flags the
  image as continuous-tone, so nothing is binarised or re-encoded:
  converted=0, DCTDecode / 8 bits per component / 34150-byte stream are
  kept verbatim and every decoded pixel is identical to input.pdf.
  (The file is 6 bytes larger only because PDFBox rewrote the xref.)

Why the guard exists (probe, pre-fix sizes, 800x600 unless noted)
  Encoded sizes of the binarised bitmap (JBIG2 / CCITT G4 / Flate)
  against the source encoding, and the sampled grey census
  (distinct greys / midtone fraction, grey in 25..231, 128x128 grid):

    content            census        source   JBIG2   G4     Flate
    this photo         142 / 1.00    JPEG 34150 2572  3282    9150
    smooth gradient    255 / 0.96    JPEG 15074   93*   382    1218
    grainy gradient    ~180 / .95    JPEG 49668 13824 24598   21461
    uneven scan        256 / 0.66    JPEG 120304 2563  4281    7739
    line drawing       256 / 0.03    JPEG 43425 1957  3581    6905
    halftone dots RGB    2 / 0.00    JPEG 237529 4046 22708   4528
    grey noise         256 / 0.81    JPEG 269284 66370 124708 60026
    random bilevel bits (512x384) 1 / 0  Flate src 24592 27397 51986

    * FIXED threshold; SAUVOLA 225 bytes vs JPEG 24454 for noise4.

  Findings:
  * On a smooth photo JBIG2 of the binarised bitmap is small (2572 B),
    so a pure size check against the JPEG would happily destroy its
    tones for a 13x saving. The census is what protects photos.
  * JBIG2 only exceeds the source stream when the source is already a
    compact bilevel encoding of incompressible bits (random bits:
    JBIG2 27397 > Flate 24592) or, equivalently, loses to Flate on the
    same bitmap (grey noise: JBIG2 66370 > Flate 60026, which SMALLEST
    already avoids). SMALLEST also already avoids the real G4 blowups
    (halftone dots: G4 22708 vs JBIG2 4046 via symbol coding).
  * Scans under uneven light (midtone 0.66) and line drawings (0.03)
    fall below the census threshold and still convert, as do halftone
    dots (2 greys; JBIG2 symbol coding is ideal for them).

Guard (LineArt.convert, XObject images)
  1. Census: when the requested codec is JBIG2 or SMALLEST and the
     image is not already bilevel, sample the decoded source on a
     128x128 grid. If >= 32 distinct greys and >= 85% midtones, the
     image is continuous-tone: keep the source encoding untouched
     (warning recorded) instead of binarising it into JBIG2.
  2. Size: if the chosen encoding is JBIG2 and is not smaller than
     the source image stream, keep the source encoding (warning
     recorded). This generalises the previous bilevel-only check.

  Both guards are scoped to material sizes, because JBIG2 has fixed
  segment overhead: the census only applies at >= 100000 pixels (a
  67x45 colour swatch is not a photo page, and CMYK/separation
  decodings of the gradient test pattern are midtone-heavy) and the
  size guard only above 4096 encoded bytes (a blank 77x33 image is
  70 bytes of JBIG2 against an 11-byte source). Full :lineart:test
  passes with this scoping; without it, 8 tiny-image tests fail.

  Explicit FLATE / CCITT_G4 requests are unchanged, and inline images
  never use JBIG2 (they already map JBIG2 to G4), so they are not
  affected. Census costs one extra sampled decode pass.

Regeneration
  input.pdf was written with PDFBox: the picture above, ImageIO JPEG
  bytes in a DCTDecode DeviceRGB 8-bit COSStream drawn on an
  800x600 page. output.pdf is LineArt.convert(input, defaults) on
  that file. Jbig2GuardTest loads this trio and asserts the kept
  encoding, the stream length and exact pixel equality.
