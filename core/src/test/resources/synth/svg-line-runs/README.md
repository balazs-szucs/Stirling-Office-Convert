# svg-line-runs

Synthesized minimal PDF (hand-written, one text object): two lines of Helvetica
in a single `BT...ET` block, moved with `Td` between `Tj` operators — the shape
Word and most producers emit for a paragraph.

Defect: `PageSvg` merged both lines into one `<text>` element with per-glyph
`x`/`y` lists. Renderers that ignore the `y` list (librsvg, MuPDF's SVG
renderer) then draw the whole paragraph on one baseline, clipped at the page
edge. Browsers honour the lists, so the SVG looked correct in Chrome only.

Expected: one `<text>` element per line (`output.svg`, produced by the fixed
build). The same input on the unfixed build yields a single merged
`<text>First line of the paragraphSecond line...`.

Deterministic proof is the JUnit test `PdfToSvgTest.eachLineIsItsOwnTextElement`
(same two-line shape built with PDFBox); this fixture is the human-readable
PDF/SVG pair.
