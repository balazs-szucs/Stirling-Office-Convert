 PDF EXIF orientation fixture (pdf -> epub)
===========================================

input.pdf    One-page PDF. Its only picture is a 40x20 JPEG (red left half,
             blue right half) stored sideways with EXIF orientation 6
             (APP1 tag 0x0112), embedded as a DCTDecode image XObject and
             placed axis-aligned at 200x100pt.

output.epub  input.pdf converted with the fixed code. The book's picture
             (OEBPS/images/p1.png) is 20x40: the stored left half (red) is
             on top and the stored right half (blue) at the bottom, i.e.
             the JPEG turned upright with its dimensions swapped.

Regenerate (rewrites input.pdf and output.epub here):

  PD03_REGEN=1 ./gradlew :core:test \
      --tests "stirling.software.officeconvert.PdfExifEpubTest.regenerateSynthFixture"

See PdfExifEpubTest in core/src/test/java/stirling/software/officeconvert/
(builder helpers: ExifJpeg.redBlue(6) splices the EXIF segment into a JPEG;
the PDF embeds it verbatim and draws it axis-aligned).

On origin/main (before the fix) the epub picture stays 40x20 with red on
the left: MediaEncoder's raw-JPEG passthrough strips APP1 (Jpeg.clean) and
the decode path re-encodes stored pixels, so the orientation is lost.
