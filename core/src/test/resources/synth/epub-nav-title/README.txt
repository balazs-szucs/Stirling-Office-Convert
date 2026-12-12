EPUB nav/chapter title took the whole block's text, including a rotated
side label that HtmlBlocks emits as a box after the heading.
input.pdf: H1 "Merged Table Study" (22pt), body line, rotated
"RotatedAxisLabel" in the left margin, closing body line.
Expected output.epub: nav.xhtml TOC entry and chapter <title> read exactly
"Merged Table Study"; "RotatedAxisLabel" still appears in the chapter body.
Before the fix the TOC entry read "Merged Table Study RotatedAxisLabel".
Fix: EpubWriter titles a TOC entry from the heading element's own text.
Test: EpubWriterTest.chapterTitleExcludesBoxTextAfterHeading.
