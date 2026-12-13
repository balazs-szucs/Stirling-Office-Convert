FD390 footnote interop trio

input.pdf  - two chapters, one layout footnote each (superscript reference,
             rule separator, numbered note at the page foot). Same synth
             geometry as the ghfeat-conv epub-footnote-refs fixture.
output.epub - SOC PDF->EPUB output after the fix:
             refs carry epub:type="noteref" + id="fnref-N", href to
             notes.xhtml#fn-N; notes.xhtml asides (epub:type="footnote")
             end with <a epub:type="backlink" href="chN.xhtml#fnref-N">.
             Before the fix the refs had no epub:type and the notes had
             no backlink at all.

The AZW3 half of the fix is covered by FootnoteInteropTypesTest: the KF8
writer turns epub:type="X" into type="X" (the token Calibre writes in
AZW3) instead of dropping it, and both note directions become
kindle:pos links.
