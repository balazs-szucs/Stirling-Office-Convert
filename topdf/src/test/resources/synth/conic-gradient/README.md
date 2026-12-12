# conic-gradient fixture

`input.html`: three conic-gradient boxes - hard double-position sectors, a
`from`/`at` turned wheel, and a plain sweep. `fixed-output.pdf`: this
renderer's output after the fix. Open both side by side.

Expected (Chromium print-to-PDF): gradients sweep clockwise from the top
(0deg = up). Top box: red upper right, blue lower right, green lower left,
yellow upper left. Middle box: the red sector sits south-east of the
off-centre (25%, 75%) centre; blue elsewhere. Bottom box: red at the top
through purple at the bottom to blue at the left.

Covered by `GradientTest.conicSectorsAndFromAtCentreArePainted` and
`conicPlainBlendTurnsClockwiseFromTheTop` (pixel samples on the first two
boxes' geometry; the third box is the plain-blend case).

Limits of this fix: `at` centres take keywords/percentages only (lengths
fall back to centre), colour stops take angle/percentage positions,
transparent stops are flattened like linear gradients, and layered
(multiple) backgrounds still paint only one gradient layer.
