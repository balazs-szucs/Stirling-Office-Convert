Synthetic trio for HTML table captions in HTML to PDF conversion.

input.html: two one-column tables. The first has a default (top) caption,
CAPTIONTOP549, above HEAD549 / CELLTOP549. The second sets
caption-side: bottom on the table (class capbot549) and has the caption
CAPTIONBOT549 below CELLBOT549. Intro549 and Outro549 bracket the tables.

output.pdf: the PDF produced from input.html by this converter after the
caption fix. Its extracted text contains CAPTIONTOP549 before CELLTOP549
and CELLBOT549 before CAPTIONBOT549, matching input.html order.

HtmlTableCaptionTest drives both files: it converts input.html fresh and
also re-reads output.pdf, asserting the same markers and order. Before the
fix both captions were dropped entirely (a table rendered only its rows),
so every caption assertion in that test fails on the unfixed code.
