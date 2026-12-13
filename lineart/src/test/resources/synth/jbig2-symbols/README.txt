Synthetic JBIG2 shared symbol dictionary trio (fd219)

input.pdf   Four 900x700 pages. Every page is drawn from the same 12 glyph
            shapes (Jbig2SharedTest.shapeSet(11, 12)) in different orders
            (glyphPage seeds 1000, 1037, 1074, 1111), like scanned text set
            in one font. Stored lossless; no JBIG2Globals. 251901 bytes.

output.pdf  input.pdf converted with LineArt FIXED + JBIG2 codec. Each page
            keeps its own JBIG2 image stream (page info + text region +
            residual), but the symbol dictionary lives once in a shared
            JBIG2Globals stream: one symbol dictionary segment (segment 1,
            type 0, page association 0, 12 symbols, 201 bytes) referenced
            by all four images through DecodeParms /JBIG2Globals. 13901 bytes.

Sizes (encoded image bytes, globals counted once):
  standalone per-page dictionaries   12421 bytes (4 pages)
  shared dictionary total            11818 bytes (saving 603 bytes, 4.9%)
Per-page dictionary segment data was 190 bytes. Longer probe runs with the
same generator (measured in Jbig2Symbols census/shared encode):
  8 pages, 12 glyphs:  24847 -> 23440 bytes (-5.7%)
  8 pages, 70 glyphs:  71654 -> 65709 bytes (-8.3%), globals 852 bytes

Verification:
  Jbig2SharedTest.synthTrioRoundTrips loads both files, decodes every page,
  and compares pixels exactly against the generator bitmaps; it also
  re-converts input.pdf and checks the shared globals appear.
  Externally, mutool extract on both files gives pixel-identical page
  images (MuPDF decodes the shared JBIG2Globals), and qpdf --check is clean.

Regenerate: build the pages with Jbig2SharedTest.trioPages() into a
multi-page document (multiPage), save input.pdf, then LineArt.convert with
Method.FIXED and Codec.JBIG2 and save output.pdf.
