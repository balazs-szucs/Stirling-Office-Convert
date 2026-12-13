Synthetic DOCX geometry cases for the post-layout output contract validator.

input.docx contains, on one Letter page:
- Body paragraph text "CoveredBodyTextHere" near the top margin.
- A front (behindDoc=0) wrapNone picture anchored to the page at (0,0) with
  extent 5080000 x 5080000 EMU (400 x 400 pt), covering the body text.
- A wrapNone text box anchored to the page at x=12700000 EMU (1000 pt),
  beyond the 612 pt page width, containing "OutsideText".

Expected validator warnings (GEOMETRY_ codes, warnings only):
- GEOMETRY_FLOAT_COVERING_TEXT page 1: front floating box covers body text.
- GEOMETRY_TEXT_OUTSIDE_PAGE page 1: text run outside the page box.

output.pdf is the conversion of input.docx with a fixed clock
(2026-01-02T03:04:05Z), generated before the validator was wired in.
The validator must not change layout, so converting input.docx under the
same fixed clock must reproduce output.pdf byte for byte while still
emitting the warnings above.
