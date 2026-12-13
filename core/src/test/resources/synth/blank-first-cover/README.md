# blank-first-cover: a blank opening page does not leave the book coverless

- `input.pdf`: 4-page synth book ("Blank First FD395" / Bob Synth, FD395 corpus):
  page 1 is completely blank, pages 2-4 are text chapters. Metadata title/author set.
- On `origin/main` the ebook cover was rendered from page 1 only, so a blank first
  page meant no cover at all in the EPUB (no cover item) and no EXTH 201 cover in
  the AZW3, even though the title/content starts on page 2.
- `fixed-output.epub`: after the fix the cover is the first content page rendered
  at the usual cover size (`OEBPS/images/cover.png`, 618x799 palette PNG for this
  Letter page), named in the OPF as the cover image. An all-blank book still has
  no cover. Covered by `PdfToEpubTest.aBlankFirstPageFallsBackToTheFirstContentPageForTheCover`
  and `anAllBlankBookHasNoCover`.
