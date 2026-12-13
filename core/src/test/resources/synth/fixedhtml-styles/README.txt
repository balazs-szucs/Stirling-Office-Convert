FixedHtml style-cache trio (FD172).

input.pdf: 2 A4 pages, 24 text lines per page, built in-test style with PDFBox.
Three shared Standard 14 font dictionaries cycle per line: Helvetica,
Times-Bold, Courier-Oblique. Page 1 alternates sizes 9/12 and fill colours
black, dark blue, dark red; page 2 is black 12pt. No graphics, so the LIVE
picture layer is blank and omitted, which keeps output.html deterministic.

output.html: PdfToHtml.convertFixed with FixedHtml.Options.defaults() and no
FontSource. Verified byte-identical between origin/main (386b68f87) and the
FD172 change (48 text spans, sha256
bf90fe6485f24523f8c6c730dd5d82504c29422bf005c41bfe88235f95e4239f).

FixedHtmlStyleCacheTest.trioFixtureConvertsByteIdentically reconverts the
input and asserts equality with output.html, plus the resolution counters:
3 family computations (one per font name) and at most 6 style computations
(one per font dictionary) for the 48 spans.
