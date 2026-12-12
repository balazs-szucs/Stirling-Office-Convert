# Navigation entries for size-split chapters

Bug: `EpubWriter` splits a chapter file when it passes ~150k characters.
A chapter created only by that size split has no heading, so no nav/NCX
entry pointed at it: it sat in the spine between two navigable chapters
but was unreachable from the table of contents (verified pre-fix with a
160-block sink document: nav jumped from `ch1.xhtml#h1` to
`ch3.xhtml#h2`, passing over `ch2.xhtml`).

Fix (`EpubWriter.entries`): after the existing "Start" insertion, any
chapter (from the second on) that no TOC entry represents gets a synthetic
entry at its spine position, its recorded chapter title when it has one,
otherwise `Part N`, at the base heading level. The same entry list feeds
both `nav.xhtml` and `toc.ncx`, so both gain the missing link.

`input.pdf` is a 200-page book; `output.epub` (regenerated with the fix,
EPUBCheck-clean) splits into `ch1`–`ch3` and its nav lists every chapter
file. The precise pre/post discrimination is the sink-level regression test
`PdfToEpubTest.sizeSplitChaptersStillAppearInNavigation`, which builds a
document whose middle chapter exists only because of the size limit (between
two real `Heading1` chapters) and asserts nav and NCX both link to
`text/ch2.xhtml`; pre-fix neither does.
