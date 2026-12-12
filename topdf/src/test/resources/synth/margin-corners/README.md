# Margin corners and side-edge boxes

Synthetic fixture for `@page` corner boxes (`@top-left-corner` and friends)
and side-edge boxes (`@left-top`, `@right-middle`, and friends), which the
converter previously dropped: only the six top/bottom edge boxes were read.

`input.html` declares all sixteen margin boxes on a 500x600pt page with
90pt margins, each at 8pt: the four corners, the three boxes on the top and
bottom edges, and the top/middle/bottom boxes on the left and right edges.
`fixed-output.pdf` is the same file converted with the fix.

Expected on every page (three pages here):

- `CornerTL` in the top-left corner of the page, `CornerTR` top-right,
  `CornerBL` bottom-left, `CornerBR` bottom-right;
- `TopLeft` / `TopCentre` / `TopRight` along the top edge and
  `BotLeft` / `BotCentre` / `BotRight` along the bottom edge, between the
  corners;
- `SideLT` / `SideLM` / `SideLB` down the left margin (top of the page
  area, its middle, its bottom) and `SideRT` / `SideRM` / `SideRB` down
  the right margin.

The behavioural tests are `MarginBoxesTest.cornerAndSideBoxesAppearOnEveryPageAtTheirEdges`
and `MarginBoxesTest.cornerCounterAndFirstPageSideBoxesFollowThePage`.
