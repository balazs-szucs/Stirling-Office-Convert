EPUB outline fixture (branch fix/exp-struct-epub-outline).

input.pdf   Three-page PDF with its own outline whose titles exist nowhere in
            the page text: OUTLINE-ALPHA-ONLY (page 2, where the visible text
            is small and plain) > OUTLINE-DETAIL-CHILD (page 3), plus
            OUTLINE-GAMMA-TOP (page 3).
output.epub The same file converted to EPUB by the fixed converter.

Open output.epub in an EPUB reader (or unzip it and read
OEBPS/nav.xhtml): the Contents navigation lists the PDF outline's titles,
nested as authored, each linking to the chapter at its page bookmark
(#_Pg2, #_Pg3). Before the fix the contents were guessed from visible
heading sizes ("Alpha Big Heading", "Gamma Medium Heading") and the
outline titles appeared nowhere.

Survival table (PDF outline -> EPUB):

  outline item          nav.xhtml / toc.ncx        chapter split
  title + nesting       kept (author's own)        unchanged (heading-based)
  page target           file#_Pg<page>             -
  (no outline in PDF)   heading-derived contents   unchanged

The in-code check is EpubOutlineTest (core module).
