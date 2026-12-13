FD446 flow-size fixture: size splitting in the EPUB writer can be disabled.

input.pdf is a synthetic 60-page PDF (hand-written, Flate-compressed content
streams, Helvetica) with 44 identical body lines per page:
"The quick brown fox jumps over the lazy dog near the river bank at dawn."
That is 60 * 44 * 72 = 190,080 characters of body text and no headings, so
any chapter split is by length alone. (The PDF reader model drops some
repeated running lines, so the EPUB holds less than the full input text;
it still comfortably passes the default 150,000-character flow size.)

Expected file counts (OEBPS/text/ch*.xhtml inside the EPUB):
  default                       -> 2 files (first passes 150,000 chars)
  --no-chapters                 -> 2 files (size split still applies)
  --flow-size 0                 -> 1 file
  --no-chapters --flow-size 0   -> 1 file

output.epub was made with this branch's packaged CLI:
  stirling-office-convert-cli.jar input.pdf -o output.epub --flow-size 0
It holds exactly one chapter file, OEBPS/text/ch1.xhtml. Note the EPUB
carries a dcterms:modified timestamp, so compare structure and text, not
bytes.

--flow-size takes KB (1 KB = 1024 characters of the chapter markup the
writer counts), like Calibre's --flow-size; 0 disables size splitting.
Heading chapters still split when chapters are enabled, even at
--flow-size 0. Covered in code by PdfToEpubTest.flowSizeSplitsTheLongSyntheticBookUnlessDisabled,
PdfToEpubTest.headingChaptersStillSplitWhenSizeSplittingIsDisabled,
PdfToEpubTest.syntheticFlowSizeOutputIsOneFile and the CLI test
MainTest.flowSizeOptionSplitsOrKeepsOneFile. On the base code the
150,000-character split was unconditional, so --flow-size 0 / --no-chapters
could not produce the one-file book.
