# KF8 skeleton page breaks

`input.azw3` is the synthetic `adjacency` EPUB (break-after/break-before adjacency, `<br
class="page-break">`, self-closing hard div, empty break-before `<p>`, hard div inside `<p>`)
converted to AZW3 by Calibre `ebook-convert` 9.16. Calibre writes one KF8 skeleton per
page-break segment, so each skeleton boundary is a page break.

Expected: `fixed-output.pdf` (SOC post-fix) has 6 pages with the same marker assignment as
Calibre reading the same AZW3 — ADJONE01 ‖ ADJTWO02+ADJTHREE03+BRONE04 ‖
BRTWO05+BRTHREE06+SELFONE07 ‖ SELFTWO08+EMPTYONE09 ‖ EMPTYTWO10+MIDONE11 ‖
MIDTWO12+ENDONE13. Pre-fix, brief-skeleton merging collapsed the book to 1 page.

Covered by `EbookToPdfTest.azw3BriefSkeletonsEachStartANewPage`.
