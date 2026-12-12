# break-boxed fixture

`input.html`: coloured, bordered cards (drawn as boxes) carrying
`break-before:page` and `break-after:page`.
`fixed-output.pdf`: this renderer's output after the fix.

Expected (Chromium print-to-PDF): the first card starts page 2, the text
after it stays on page 2, and the last paragraph starts page 3. Before the
fix both breaks were lost because boxed elements never reach the flow path
that honours them, so everything stayed on page 1.

Covered by `HtmlLayoutTest.aBoxedElementHonoursBreakBeforeAndAfter`.
