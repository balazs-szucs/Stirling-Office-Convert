# eb08 — EPUB page-list → PDF page labels

Input: `page-list-probe.epub` (EPUB 3, EPUBCheck clean). Its navigation
document's table of contents disagrees with the chapter headings and its
page list names six printed pages: `i, ii, 1, 2, 3, A-1`. The printed
pages land on PDF pages 2, 3, 4, 6, 7, 8 of 9 (printed page 1 overflows
onto PDF page 5); landmarks name the cover and the start of the content.

Expected output: `expected.pdf` (9 pages).

- Outline: the navigation document's toc, exactly (grouping span at
  level 1 pointing at its first linked descendant; plain-paragraph
  targets included; the landmarks and the un-named headings excluded).
- `/PageLabels /Nums`:
  `0 <</S/D/St 1>>` (the unlisted cover), `1 <</S/r/St 1>>` (i, ii are
  consecutive PDF pages in sequence, so a roman range is exact),
  `3 <</P(1)>>` (printed page 1 overflows onto PDF page 5, which repeats
  the literal label instead of being invented as page 2),
  `5 <</S/D/St 2>>` (printed 2 and 3 are consecutive, a decimal range),
  `7 <</P(A-1)>>` (no plain numbering, carried literally).

A numbered range is written only where consecutive printed pages land on
consecutive PDF pages in sequence; everything else is a literal prefix
label, so no page label is ever invented. Pages before the first named
page are numbered decimally from 1. Several printed names on one PDF
page keep the first.

Before this change the outline already came from the navigation
document (deep22), but `/PageLabels` was absent entirely.
