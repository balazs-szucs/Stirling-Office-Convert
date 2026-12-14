# length-nonint-stream

Minimal repro for a stream whose `/Length` is not a number
(`/Length (junk)` in object 4, the page content stream).

- `length-nonint-stream.pdf` - one-page PDF drawing "Hello PDF-world!".
  Open it in any viewer: the page shows the text.
- `length-nonint-stream.txt` - MuPDF text extraction (`mutool draw -F txt`, page 1):
  "Hello PDF-world!".

Before the fix, PDFBox's length lookup failed on the non-numeric length before
its lenient read-to-`endstream` fallback could run, so the content stream was
lost and the converted text came back empty for that page. Dropping the bogus
length entry in `KeyedPdfParser.parseCOSStream` lets the fallback measure the
stream. The same applies to `/Length null`, a name, or an indirect reference
to a missing or non-numeric object; valid numeric lengths are untouched.

Regression test:
`DamagedPdfLoadingTest.aStreamWithANonNumericLengthKeepsItsContents`.
