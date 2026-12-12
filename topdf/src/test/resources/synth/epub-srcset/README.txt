EPUB srcset best-candidate fixture
==================================

input.epub   Synthetic EPUB. Every <img> has src="../images/placeholder.png"
             (magenta, 30x30) and a srcset. The converter must promote the
             best srcset candidate to src instead of drawing the placeholder.

output.pdf   input.epub converted with the fixed code (EpubBook srcset
             promotion). Regenerate by converting input.epub to PDF with
             OfficeToPdf (see EpubSrcsetTest.synthFixture... in
             topdf/src/test/java/stirling/software/officeconvert/topdf/EpubSrcsetTest.java).

Expected pictures in output.pdf, in order:
  1. Widest w descriptor (1200w)      BLUE   large.png
  2. Densest x descriptor (3x)        GREEN  dense.png
  3. No descriptors (first candidate) ORANGE first.png
  4. Data URI widest (1200w)          CYAN   inline data:image/png;base64,...

No magenta placeholder may appear. On origin/main (before the fix) all four
pictures render magenta because srcset was discarded and src kept.
