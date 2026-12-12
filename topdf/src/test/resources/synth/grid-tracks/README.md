# grid-tracks fixture

`input.html`: a grid with fixed tracks `80px 120px 80px` and gaps.
`fixed-output.pdf`: this renderer's output after the fix.

Expected (Chromium print-to-PDF): columns keep their track lengths (the
120px column is half as wide again as its neighbours, the row ends well
before the container's right edge). Before the fix all tracks were scaled
to fill the container width, giving equal thirds.

Covered by `HtmlLayoutTest.fixedGridTracksKeepTheirLengths`. Tracks mixing
`fr` with fixed lengths still share the leftover room as before.
