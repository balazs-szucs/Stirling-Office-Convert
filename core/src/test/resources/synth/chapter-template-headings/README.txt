input.pdf: 4 pages, each opening with a 24pt bold display heading
"Chapter 1" .. "Chapter 4" followed by four body lines.
Open it and look at the chapter headings at the top of every page.

output.epub: the same document converted PDF -> EPUB with the fix for
numbered chapter headings (commit on fix/fid-pdf-epub-chapter-template-headings).
The spine has one chapter file per heading (ch1..ch4) and nav/NCX list
Chapter 1 .. Chapter 4. Before the fix every heading was treated as
page furniture (its number tracked the page numbers, and digit-folding
made all four headings share one running-head signature), so the EPUB
had a single fallback chapter "Part 1" and none of the heading text.

The regression test numberedChapterHeadingsSurviveAsChapters in
PdfToEpubTest builds an equivalent document and asserts the EPUB
structure. To reconvert by hand: OfficeConvert.convert(input.pdf, out.epub).
