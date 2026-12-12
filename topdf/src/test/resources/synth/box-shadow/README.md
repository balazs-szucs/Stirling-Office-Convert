# box-shadow fixture

`input.html`: inline-block badges with a hard offset shadow and a blurred
shadow. `fixed-output.pdf`: this renderer's output after the fix.

Expected (Chromium print-to-PDF): each shadow is painted behind its badge,
offset by the given amounts, the blurred one feathering out; the first
badge's shadow is a solid displaced rectangle of the shadow colour at the
given alpha over the page.

Covered by `PositionedTest.aShadowedInlineBlockCastsItsShadow` and
`aBlurredShadowOnAnInlineBlockSoftensItsEdge`. Shadows are approximated with
concentric rings blended over the canvas colour, as for boxed blocks;
`inset` shadows and shadows on rotated boxes are not painted.
