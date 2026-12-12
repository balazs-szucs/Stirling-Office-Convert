input.epub: a one-chapter EPUB 3 book. The chapter style and the linked
sheet styles/main.css hide one marker each inside @supports blocks:
(display:grid), not (display:grid), (made-up-property: 1),
(color: oklch(...)), (display:block), and not (display:grid) in the sheet.

output.pdf: the same book converted EPUB to PDF with @supports evaluated
against what the renderer implements. Grid, flex and block display are
implemented, so SUPGRIDHIDDEN and SUPBLOCKHIDDEN are absent. Unknown
properties are unsupported, so SUPNOGRIDVISIBLE, SUPBADPROPVISIBLE and
SUPLINKVISIBLE stay. The oklch colour function is not parsed by the
renderer, so SUPOKLCHVISIBLE stays as the fallback. Before the fix every
@supports block applied unconditionally and all six markers were absent.

The regression test epubSupportsBlocksApplyOnlyWhenTheFeatureIsSupported
in EpubToPdfTest builds an equivalent book in code and asserts the same
outcome. To reconvert by hand: OfficeToPdf.convert(input.epub, out.pdf).
