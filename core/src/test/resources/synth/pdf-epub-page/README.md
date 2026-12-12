# pdf-epub-page

Input: a 4-page PDF printed from HTML with `@page{size:300pt 420pt;margin:36pt}`
(two top-level-heading chapters, "Chapter One" / "Chapter Two").

Expected (`fixed-output.epub`, produced by the fixed converter): the book's
style sheet opens with the source paper carried as a page rule,
`@page{size:300pt 420pt;margin:35.7pt 50.9pt 36.4pt 42pt}` (margins are the
reader's measured content margins, close to the printed 36pt). Before the fix
the generated style sheet had no `@page` at all, so print contexts and an
EPUB-to-PDF round trip fell back to a default page (Letter in Chromium,
A4 in this converter); screen reading systems paginate themselves and are
unaffected either way.

Covered in code by `PdfToEpubTest.theBooksStyleSheetCarriesTheSourcePageAsAPageRule`
(the all-Letter fixture asserts the same rule at 612x792pt).
