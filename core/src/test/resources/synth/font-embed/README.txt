Synthetic trio for SVG font embedding: three pages share one embedded Liberation Sans font
(loaded as a subset Type0 font) and repeat one line of text.
input.pdf is that three-page PDF. output.svg is page-1.svg from PdfToSvg.writeZip
with a FontSource returning the PDFBox LiberationSans-Regular.ttf programme, the same
source SvgFontEmbedCacheTest uses. Pages 2 and 3 embed byte-identical font data.
Regenerate by converting input.pdf that way and taking the first zip entry.
