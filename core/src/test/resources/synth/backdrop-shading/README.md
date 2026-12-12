# Backdrop rectangles hid their text (LibreOffice render)

`input.pdf`: torture page with a yellow highlight bar behind
"Highlighted words here" (plus styled runs, super/subscript, colours).

`output.rtf`: PDF-to-RTF conversion after the fix.
`lo.pdf`: LibreOffice render of `output.rtf`.

## Before / after (MuPDF source vs LibreOffice render, 110 dpi)

| Metric | Before | After |
|---|---|---|
| Page pixel-diff | 1.63% | 2.40% |
| Word recall (pdftotext) | 100% | 100% |
| Glyph ink recall in the highlighted region | 0.0% | 88.7% |
| RTF census (`\chcbpat`) | 0 | 1 |

Before: the yellow rectangle was emitted as a behind-text shape
(`\shpfblwtxt1` + `fBehindDocument=1`); LibreOffice draws
paragraph-anchored shapes over the text, so the words were invisible
in the render (still present in the text layer, hence word recall 100%).

After: the rectangle becomes run highlight (`\chcbpat`), the words are
visible. Pixel-diff rises because the source bar extends ~150pt beyond
the glyphs and that tail is no longer drawn; glyph ink recall is the
metric that describes the user-visible loss.

The same fixture set's full-width shaded paragraph (`flow.pdf` in the
harness) goes 0.0% -> 91.0% ink recall, page diff 3.08% -> 2.92%.

In-code test: `RtfWriterTest.backdropRectangleBecomesParagraphShading`.
