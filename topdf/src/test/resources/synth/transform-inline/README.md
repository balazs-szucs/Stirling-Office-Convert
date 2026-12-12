# transform-inline fixture

`input.html`: `display:inline-block` badges with `rotate()`, `scale()` and
`translate()` transforms sitting in running text.
`fixed-output.pdf`: this renderer's output after the fix.

Expected (Chromium print-to-PDF): each badge is painted turned/shifted/scaled
about its centre (the default `transform-origin: 50% 50%`) where it stands in
the line; following inline content keeps its untransformed flow position.

Covered by `PositionedTest.aRotatedInlineBlockIsTurnedInItsLine`,
`aTranslatedInlineBlockShiftsButTheNextWordStays` and
`aScaledInlineBlockGrowsFromItsOrigin` (`transform-origin:top left`).

Not covered: `skew()`/`skewX()` (the transform decomposition used for text
boxes has no shear term, so skewed text is still painted unskewed), and
non-centre origins combined with rotation.
