Input: EPUB3 whose toc nav labels, nesting and targets deliberately disagree with the
chapter headings (an unlinked span grouping, a plain-paragraph target, a
percent-encoded fragment, a chapter-only href), with a landmarks nav and a
page-list nav (i, ii, 1, 2, 3 at epub:type="pagebreak" spans). Headings the nav
does not name (cover, front matter, index) still print.
Output: PDF made with this branch's packaged CLI from input.epub.
The PDF outline follows the nav toc (labels, nesting, targets), not the
headings and not the landmarks; the page-list becomes the PDF page labels.
Run: java -jar cli/build/libs/stirling-office-convert-cli.jar input.epub -o output.pdf --overwrite
Expected outline (level, title, PDF page):
  1 Grouping (unlinked span) 4
  2 Part One (Nav Title) 4
  3 Alpha Section (Nav) 4
  4 Deep Section (Nav) 6
  4 Encoded Section (Nav) 7
  1 Part Two (Nav, chapter only) 8
  2 Beta Section (Nav) 8
Expected page labels by PDF page: 1, i, ii, 1, 1, 2, 2, 3, 3.
Same behaviour is covered in code by EpubToPdfTest.navigationDocumentBecomesThePdfOutline,
EpubToPdfTest.ncxBecomesThePdfOutlineWhenThereIsNoNavigationDocument and
EpubToPdfTest.headingsKeepTheirDepthWhenABookHasNoNavigation (topdf module).
On the base code the outline was heading-derived and there were no page labels.
