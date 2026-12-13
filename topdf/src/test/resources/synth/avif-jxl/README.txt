AVIF + JPEG XL trio (FD448)
============================

Files
-----
input.html   Self-contained page: one PNG control picture and one AVIF and one
             JPEG XL picture (24x12 px each), embedded as data: URIs with the
             alt texts control-png-token, avif-photo-token, jxl-photo-token.
output.pdf   This library's conversion of input.html at the revision that
             introduced the fixture: 1 page, exactly 1 embedded image (the
             PNG control, 24x12), the heading AVIFJXLTOKEN, and the two
             placeholders "[AVIF not drawn - unsupported format:
             avif-photo-token]" and "[JPEG XL not drawn - unsupported
             format: jxl-photo-token]". The conversion result also carries
             one warning per dropped format, naming AVIF and JPEG XL.
README.txt   This file.

Why the AVIF and JPEG XL pictures are not drawn
------------------------------------------------
No ImageIO reader for either format is on the runtime classpath (JDK 25
built-ins are BMP/GIF/JPEG/PNG/TIFF/WBMP; the only plugins are twelveMonkeys
WebP and PDFBox JBIG2), and a pure-Java AVIF decoder is not feasible (AV1
entropy decoding). So the pictures are left out loudly instead of silently:
a warning naming the format in the conversion result, a bracketed placeholder
where the picture stood, and no image counted as drawn for them. A reader
that does support them (Calibre, a browser) renders all three pictures.

How the embedded pictures were made (real files, not header stubs)
-------------------------------------------------------------------
Master: a 24x12 RGB PNG made with Pillow (python3), also used unchanged as
the PNG control. Then:

  avifenc -s 4 master.png sample.avif    # libavif 1.4.2 / aom encoder, 346 bytes
  cjxl master.png sample.jxl             # libjxl 0.12.0, codestream, 150 bytes

Both were verified with reference tools before embedding:
  python3 -c "from PIL import Image; print(Image.open('sample.avif').size)"  -> (24, 12)
  djxl sample.jxl roundtrip.png          -> decoded, 24x12
  jxlinfo sample.jxl                     -> JPEG XL image, 24x12, lossy, 8-bit RGB

The base64 in input.html is exactly those two files plus the master PNG.
output.pdf was produced by converting input.html with OfficeToPdf (the same
conversion AvifJxlTest.synthFixtureAgreesWithTheConversion re-runs and
compares against this fixture: same tokens, same placeholders, 1 image).

To regenerate: recreate the three pictures as above, base64-embed them in
the same HTML skeleton, convert the page, and replace output.pdf. If a
future revision gains a real AVIF/JPEG XL decoder, this fixture must be
regenerated and the expectations in AvifJxlTest / MediaBytes /
PictureDecoder updated with it: all three pictures would then be drawn.
