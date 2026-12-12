# length-zero-stream

Minimal repro for a stream whose `/Length` is an indirect reference to object 0
(`/Length 0 0 R` in object 4, the page content stream).

- `length-zero-stream.pdf`: one-page PDF drawing "Hello PDF-world!".
  Open it in any viewer: the page shows the text.
- `length-zero-stream.txt`: MuPDF text extraction (`mutool draw -F txt`, page 1):
  "Hello PDF-world!".

Before the fix, PDFBox's length lookup failed on the null object 0 before its
lenient read-to-`endstream` fallback could run, so the content stream was lost
and the converted text came back empty for that page. Dropping the bogus length
reference lets the fallback measure the stream.

Found by PDF mutation fuzzing (seed corpus PDF, single-byte change
`/Length 6 0 R` -> `/Length 0 0 R` on the first-page content stream dropped
converter text recall from 1.00 to 0.47 while MuPDF was unaffected).
Regression test: `DamagedPdfLoadingTest.aStreamLengthReferencingNoObjectKeepsItsContents`.
