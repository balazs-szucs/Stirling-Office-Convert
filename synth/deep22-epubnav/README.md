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

The page list sets no `/PageLabels`: reflowed pages have no one-to-one counterpart in the printed
`pc` numbering (here printed page 2 falls on PDF page 6, with an unnumbered filler page before
it), so a range-based label needs a policy this fixture does not pretend to settle. The PDF
therefore carries no `/PageLabels` entry at all.

The same behaviour is covered in code by
`EpubToPdfTest.navigationDocumentBecomesThePdfOutline`, which builds an equivalent book in code and
asserts titles, levels, destination pages and the absence of `/PageLabels`. On the base code that
test fails with the heading-derived outline instead.
