# EPUB footnote picture (synthesized)

- `input.pdf` - synthesized with PDFBox (not a corpus file): a body line with a
  superscript `1`, a horizontal separator rule, and a bottom note line
  ("1 The note shows a green mark.") followed on the same line by a small
  green picture that occurs nowhere else on the page.
- `output.epub` - produced from `input.pdf` by the fixed build
  (`OfficeConvert` CLI, `--format epub`). Unzip and check that `OEBPS/text/`
  chapters render and `OEBPS/images/p1.png` is present and listed in
  `OEBPS/content.opf`.

## Bug this fixture is about

On `origin/main` 386b68f8, converting arXiv PDFs whose footnotes contain
pictures to EPUB failed with `java.util.zip.ZipException: no current ZIP entry`
(5 regression-corpus files, epub format only; all other formats succeeded).
`EpubWriter.writeNotes` opened the notes ZIP entry and then rendered the
footnote paragraphs; a picture first seen in a footnote was written as its
own ZIP entry during that rendering, implicitly closing the notes entry, so
writing the notes markup afterwards threw.

Fix: render the notes markup first, then open the notes entry and write it.

## Deterministic repro

The in-code regression test is
`core/src/test/java/stirling/software/officeconvert/html/EpubWriterTest.java`
(`pictureOnlyInAFootnoteIsWrittenToThePackage`): a DocSink-level repro with a
footnote containing a newly-seen picture. It fails on unmodified main with the
exact corpus stack (`EpubWriter.writeNotes` flush) and passes with the fix.
PDF layout footnote detection is heuristic, so that test - not this PDF - is
the discrimination proof; this fixture is for human eyeballing of the
end-to-end PDF→EPUB output.
