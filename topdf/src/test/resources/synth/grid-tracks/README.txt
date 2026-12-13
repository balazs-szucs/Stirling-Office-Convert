Synthetic grid track shapes for HTML to PDF conversion.

input.html holds six grid containers on one page size: an fr grid
(1fr 2fr 1fr), a minmax/auto grid, a fixed/fr/auto grid, a partially
spanning grid (one item spans two tracks), an all-spanning grid (every
item spans every column, so the items stack), and a named-areas grid.
Each item starts with a unique label (FrAlpha, MmBeta, FixGamma,
SpanDelta, AllAlpha, AreaGamma and so on) so its position can be found.

output.pdf is the converter output for input.html. The shipped test
converts input.html again and requires the same page count and the same
extracted character positions as output.pdf, so any change to track
sizes or item positions fails here.
