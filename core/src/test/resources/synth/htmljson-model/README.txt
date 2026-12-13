Synthetic dense PDF for the shared page-model walk tests (HtmlJsonModelWalkTest).

input.pdf: 45 letter pages generated in-code with PDFBox (Standard 14 fonts).
Each page has a bold heading, 15 text lines, a ruled 2-column table
(North/South by 1,200/950) and one 48x32 raster image. 45 pages is past the
40-page sampling bound, so the statistics pass reads a sample of pages and
the emission pass must reuse the kept sample instead of reading those pages
a second time.

output.json: the byte-exact PDF to JSON conversion of input.pdf with default
settings. Reconversion must reproduce it byte for byte; the walk counters in
the test assert that the sampled pages were read once and reused, and that
the total page reads are the sampled pages plus the unkept remainder.
