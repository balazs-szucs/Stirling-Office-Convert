# conic-gradient fixture

`input.html`: a conic colour wheel and a two-layer background (translucent
blue over a yellow-orange linear gradient, on a red `background-color`).
`fixed-output.pdf`: this renderer's output after the fix.

Expected (Chromium print-to-PDF): the wheel sweeps red at the top, through
yellow at the upper right, cyan at the bottom and blue-magenta at the left,
starting at the top and running clockwise. The layered box blends the
translucent blue layer over the gradient beneath it (purple, not opaque
blue, and not the orange layer alone).

Covered by `HtmlLayoutTest.aConicGradientSweepsAroundItsCentre`,
`layeredBackgroundsCompositeFirstOnTop` and
`aConicGradientOnAnInlineBlockIsPaintedBehindItsText`. Conic `from`/`at`
are honoured for angles and percentage/keyword centres; length centres and
`repeating-conic` with length stops are approximated.
