# poster-stamp-radius

Synthetic repro for poster defect 1: an absolutely positioned circle stamp
(`border-radius: 50%`, border + background, with text) rendered as a square.

- `input.html` - 300x300 dark card, circular stamp top-right with text "N14".
- `output.pdf` - produced by this branch's CLI (`java -jar cli/build/libs/stirling-office-convert-cli.jar input.html -o output.pdf`).

Expected: the stamp is round - the bounding-square corners show the card
background (#182238), the top edge midpoint is the border colour (#88aaff),
and just inside the border is the fill (#22304d). Chromium headless
print-to-pdf measures the same (corner #172137 at 96dpi).

On `origin/main` (386b68f8) the stamp painted as a square: the corner inside
the bounding box was the fill colour. Regression test:
`HtmlLayoutTest.roundStampWithTextPaintsACircleNotASquare` (FAIL on main,
PASS on `fix/poster-stamp-radius`).
