# deep22: EPUB navigation document becomes the PDF outline

`nav-probe.epub` is EPUBCheck-clean (EPUB 3.3, no errors or warnings). Its chapters carry headings
whose text and levels deliberately disagree with the navigation document, and the `toc` nav nests
four levels deep (the outermost entry is an unlinked `span` grouping heading). A `landmarks` nav
and a `page-list` nav (`i`, `ii`, `1`, `2`, `3` pointing at `epub:type="pagebreak"` spans) are
included; the nav document itself is not in the spine.

Converting it must produce a PDF outline from the nav `toc` — labels, nesting and targets — not
from the chapter headings. Headings the nav does not name (cover, front matter, index) still print
on their pages but get no outline entry. Targets that are plain paragraphs (no heading) become
outline entries at their nav level. The span entry points at its first linked descendant's page.

Expected outline of `expected.pdf` (page numbers are the reflowed PDF's, 1-based):

| Level | Title | Page |
|---|---|---|
| 1 | Grouping (unlinked span) | 4 |
| 2 | Part One (Nav Title) | 4 |
| 3 | Alpha Section (Nav) | 4 |
| 4 | Deep Section (Nav) | 6 |
| 1 | Part Two (Nav, chapter only) | 7 |
| 2 | Beta Section (Nav) | 7 |

The page list originally set no `/PageLabels` (eb08 left the policy unsettled: reflowed pages
have no one-to-one counterpart in the printed numbering, e.g. printed page 2 falls on PDF page 6
after filler). eb16 settles it — each label becomes a `/PageLabels` range from the PDF page its
target reflowed to, pages before the first label unnumbered — so this fixture's `expected.pdf`
(eb08-era) now differs in that entry only; `EpubToPdfTest.navigationDocumentBecomesThePdfOutline`
asserts the labels. See `synth/eb16-collections/`.

The same behaviour is covered in code by
`EpubToPdfTest.navigationDocumentBecomesThePdfOutline`, which builds an equivalent book in code and
asserts titles, levels, destination pages and the absence of `/PageLabels`. On the base code that
test fails with the heading-derived outline instead.
