# break-boxed - break-before/after on a boxed (bg + border) div

Regression fixture for HTML→PDF fragmentation fidelity.

- `input.html` - two background+border divs with `break-before:page`.
- `output.pdf` - ours after fix (3 pages, matches Chromium).
- `chromium.pdf` - Chrome headless print-to-PDF oracle (3 pages).

Bug: a div with background/border/shadow is laid out as a single-cell
`box()` early-return in `Flow.contained()`, which ran before the
`break-before`/`break-after` handling, so forced page breaks on such
divs (and on multi-column containers) were silently dropped.
Plain divs and `<p>` breaks already worked.

Pixel proof (mutool-render, 72 dpi, threshold >30/channel):
fr2-break-before 68.02% → 0.84%; fr3-break-after 50.55% → 0.69%.

Covered in code by
`HtmlLayoutTest.aBoxedDivHonoursBreakBeforeAndBreakAfter`
(word page numbers + green-border pixel counts per page).
