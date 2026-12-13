Synthetic PDF-to-Markdown footnote fixture (FD146).

input.pdf: 12 pages, 20 footnotes per page (240 total). Each page has 20 claim
lines in 11pt Helvetica, each ending with a raised 7pt footnote marker
(1..20 on that page), a 60pt horizontal separator rule at the left margin,
and 20 note lines in 9pt below it ("N Note N <pageword> gives the source
detail."). Page words differ per page (amber, birch, cedar, dune, elm, fern,
glen, harbor, iris, juniper, kelp, larch) so the repeated layout is not
mistaken for running headers. Generated in-code with PDFBox
(PDType1Font Helvetica); no external assets.

output.md: exact PdfToMarkdown output for input.pdf (240 body references
[^1]..[^240] in document order, each followed later by its definition
"[^N]: Note N <pageword> gives the source detail."). The golden was captured
from the pre-fix converter and verified byte-identical after the FD146
footnote-index change.

Consumed by MarkdownFootnotesTest.synthPdfWithManyFootnotesMatchesGolden.
