# transform-attribute-grammar

`input.svg` is drawn by Chromium in `chromium.png`; `output.pdf` is this
converter's output for the same input (render it with
`mutool draw -r 96 output.pdf` to compare at the same size).

Two transform grammars collide in real-world SVG:

- The `transform` **attribute** uses the SVG grammar: `translate`, `scale`,
  `rotate(a cx cy)`, `skewX`, `skewY`, `matrix`. CSS-only functions such as
  `translateX()` are invalid there, and Chromium drops the whole transform
  list when one appears (red rect stays at the origin).
- The CSS `transform` **property** (`style=` or a stylesheet) uses the CSS
  grammar: `translateX(100px)` works (green rect).

Before the fix, this converter accepted `translateX()`/`translateY()` in
both places, so the red rect was drawn at x=100. The painter now tracks
where a transform value came from and applies the matching grammar.
`rotate(45 20 20)` in the attribute (blue diamond) was and is valid.

Covered by `SvgFidelityTest#transformAttributeRejectsCssOnlyFunctionsButStyleAllowsThem`.
