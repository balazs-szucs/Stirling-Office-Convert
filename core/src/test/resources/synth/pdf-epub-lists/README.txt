input.pdf: one page with a bullet list, an interlude paragraph, a numbered
list, nested bullets and a wrapped bullet item ("WRAPPEDITEM").

output.epub: the same document converted PDF -> EPUB with the fix for
semantic lists in fix/eb04-epub-lists. Bullet runs are <ul class="list">,
numbered runs are <ol class="list"> with <li value="1..3"> items, nested
bullets form a <ul> inside the parent <li>, and the interlude paragraph
closes the first list. EPUBCheck reports no errors or warnings.

Before the fix every list item was a plain <p class="s-ListParagraph"> with
the bullet or number as literal marker text; there were no ul/ol/li elements
at all, so assistive technology saw paragraphs, not lists.

Residual: the wrapped item's continuation line stays a separate plain
paragraph after the list (upstream paragraph building splits it), as in the
HTML writer. The regression test listsBecomeListMarkup in PdfToEpubTest
builds an equivalent document and asserts the EPUB structure. To reconvert
by hand: OfficeConvert.convert(input.pdf, out.epub).
