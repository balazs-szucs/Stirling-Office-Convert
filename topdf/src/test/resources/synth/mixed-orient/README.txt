Synthetic mixed-orientation DOCX -> PDF fixture (FD243)
=========================================================

input.docx
  Three sections, each with its own page size and margins (twips, 1440 = 1 inch):

  1. A4 portrait   pgSz 11906 x 16838   (595.3 x 841.9 pt)
     pgMar top/right/bottom/left = 1440/1080/1440/1800 (72/54/72/90 pt), header/footer 720
     Marker paragraph starts with: SecOneAlpha

  2. A4 landscape  pgSz 16838 x 11906, w:orient="landscape"   (841.9 x 595.3 pt)
     pgMar top/right/bottom/left = 720/1440/720/720 (36/72/36/36 pt), header/footer 360
     Marker paragraph starts with: SecTwoBeta

  3. Letter portrait  pgSz 12240 x 15840   (612 x 792 pt)
     pgMar top/right/bottom/left = 2160/1440/720/2880 (108/72/36/144 pt), header/footer 720
     Marker paragraph starts with: SecThreeGamma

  Sections are separated with next-page section breaks. The landscape section uses the
  canonical Word representation: the long edge is already @w:w, @w:h is the short edge,
  and @w:orient="landscape" agrees with the dimensions.

  Generated with python-docx (Document(), add_section(WD_SECTION.NEW_PAGE) twice, then
  page_width/page_height and the four margins set per section in twips via Emu(twips*635)).

output.pdf
  Produced by converting input.docx with this project's DOCX -> PDF converter
  (OfficeToPdf). Expected result, asserted by DocxMixedOrientTest:

  page 1: MediaBox/CropBox 595.3 x 841.9, no rotation; SecOneAlpha at x=90, top margin 72
  page 2: MediaBox/CropBox 841.9 x 595.3, no rotation; SecTwoBeta  at x=36, top margin 36
  page 3: MediaBox/CropBox 612.0 x 792.0, no rotation; SecThreeGamma at x=144, top margin 108

  Reference check: LibreOffice (headless convert of the same input.docx) produces the
  same three page sizes and the same left/top margins.

Notes on w:orient
  ECMA-376 17.6.11: @w and @h are the displayed page width/height; @orient only tells the
  printer which paper edge is which. Word writes landscape sections with swapped @w/@h, and
  a contradictory file (portrait dims with orient="landscape", or landscape dims with
  orient="portrait") is rendered by Word and LibreOffice according to @w/@h alone. This
  converter does the same; DocxMixedOrientTest pins that behaviour.
