# poster-radial-glow

Synthetic repro for poster defect 2: an ambient radial-gradient glow on a
generated `::before` box was missing entirely.

- `input.html` - 300x300 dark card; `.card::before` fills it with
  `radial-gradient(circle at 50% 50%, rgba(90,130,255,0.85), rgba(90,130,255,0) 70%)`.
- `output.pdf` - produced by this branch's CLI (`java -jar cli/build/libs/stirling-office-convert-cli.jar input.html -o output.pdf`).

Expected: bright blue centre fading to the card colour (#182238) at the
corners. Chromium headless print-to-pdf measures centre #4f72de; this
branch measures #4f72df at 72dpi. On `origin/main` (386b68f8) the centre
was the flat card colour (no glow): the empty-`content:""` pseudo box was
never generated, `inset: 0` was not expanded to offsets, positioned boxes
never painted `background-gradient`, and gradient stops lost their alpha
(fade-to-transparent became fade-to-white).

Regression test:
`HtmlLayoutTest.generatedRadialGlowPaintsAndFadesToTheCardColour`
(FAIL on main, PASS on `fix/poster-radial-glow`).
