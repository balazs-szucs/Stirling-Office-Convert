# body-bg fixture

`input.html`: `html{background:#bdf}` with `body{background:#fda}` and enough
text for two pages. `fixed-output.pdf`: this renderer's output after the fix.

Expected (Chromium print-to-PDF, CSS Backgrounds canvas propagation): the
root colour is the canvas background of every page, so page 1 shows the body
colour over the content area and page 2 shows the root colour. Before the
fix the body colour replaced the canvas, so the root colour never appeared
and the body colour repeated on every page.

Covered by `PositionedTest.theBodyColourStopsAtTheFirstPageWhenTheRootHasItsOwn`;
single-page cases stay covered by `HtmlLayoutTest`'s body/root colour tests.
