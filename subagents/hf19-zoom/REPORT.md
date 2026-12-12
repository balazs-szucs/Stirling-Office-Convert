# hf19: CSS `zoom` ignored

Status: complete
Branch: `fix/hf19-css-zoom` in Stirling-Office-Convert, worktree `wt-hf19-soc2` from `origin/main`.
Title-only push at the end; no PR comments.

## Bug (deep36 #11)

`<div style="zoom:2;width:50pt;height:20pt">`: Chrome print renders 100x40pt; SOC rendered 50x20pt.
The CSS `zoom` property was not read anywhere in `topdf/html` (grep: no `zoom` in the HTML engine).

## Blink semantics (probes in `probes/`)

Headless Chrome (`probe.html`, `probe2.html`, `getBoundingClientRect` + computed style):

- `zoom:2;width:50pt;height:20pt` → rect 133.33x53.33px = 100x40pt; computed width stays 66.66px.
- Descendant lengths scale too: child `font-size:10pt;width:50pt` under `zoom:2` → rect doubled.
- Nested zoom multiplies: `zoom:2` over `zoom:3;width:10pt` → rect 80px = 10pt x6.
- Percentages do not scale: `zoom:2;width:50%` of a 200px box → rect 100px, not 200px (`probe3.html`).
  A percentage still resolves against the containing block as laid out, so `width:50%` inside a
  `zoom:2;width:200pt` parent is 200pt wide (the parent box is 400pt in layout), while the child's
  own absolute height doubles.
- em: `zoom:2;font-size:10pt;width:5em` → computed 66.66px (5 x unzoomed 13.33px), rect x2.
  So em resolves against the unzoomed font size and the result is multiplied by the effective zoom.
- font-size in em under an ancestor zoom likewise: `2em` inside `zoom:2` → visual size x4 the root size.
- Replaced: `<img zoom:2 width=50 height=20>` → rect 100x40px; intrinsic-only img (40x16px PNG)
  under `zoom:2` → rect 160x64px (natural size x zoom).
- `zoom:150%` works as 1.5. `zoom:-1` and `zoom:banana` are invalid → ignored (factor 1).
- rem: `zoom:2;width:2rem` with root font 10pt → rect doubled vs the unzoomed control, i.e. rem
  counts in the root's unzoomed size and the result scales by the element's effective zoom.
- Spec cross-check (read-only): csswg zoom issue/PR notes — Blink "multiplies all non-percentage
  lengths, and all font sizes including percents, by the zoom factor; nested zoom multiplies";
  computed `zoom` is the element's own factor, percentages convert to numbers.

## Seam

`HtmlContext.declared(e, parent)` is the one place every element's fresh declared map passes through
(`Cascade.declared` returns a new map per call, so scaling it in place cannot compound). Root/body go
through `HtmlDocument.resolved(...)`, scaled the same way.

- `Css.zoom(v)`: parse number/percentage/`normal`; invalid or negative → 1; clamp 100.
- `Css.scaleLengths(d, factor, remFactor)`: in length-valued properties only, multiply absolute-unit
  tokens (px/pt/pc/in/cm/mm/q) by the effective zoom, `rem` by `effZoom/rootEffZoom`. Percentages,
  em/ex/ch, vw/vh and unitless numbers are untouched: they already resolve against sizes the zoom
  has reached (containing-block width, the zoomed font size, the root's zoomed size in `Css.length`).
  `font-size` is excluded here; `Look` handles it (below).
- `Look.zoom`: effective zoom (own x ancestors). Font size: resolve against the parent's *unzoomed*
  size (`size / parentZoom`), then multiply by the element's effective zoom — for absolute, keyword,
  em, % and smaller/larger alike, including the keyword-size chain. Inherited sizes are already
  zoomed and are not re-scaled. With no zoom anywhere this is arithmetically identical to before.
- `HtmlImages.box`: natural size multiplied by `look.zoom` (attribute/CSS sizes already scale via
  the declared map; aspect-ratio and object-fit ratios are scale-invariant). `FlowImages.measureImage`
  attribute fallback likewise.
- `Css.rootZoom` thread-local mirrors `rootSize`, set from the root look in `HtmlDocument`.

Out of scope (noted, not regressed): SVG-internal lengths/font sizes (`SvgStyle`), `@page` margin-box
lengths, UA control default padding added after `declared()`, generated-content counter/string maps,
and rem lengths on the root element's own margins in `inset()` (resolved before the root zoom is
published; root font-size with rem was already approximate there).

## Tests (fixture trio + units)

New `topdf/.../html/CssZoomTest.java`, rendered at 72dpi so 1px = 1pt, red-box measured:

1. Replaced: img `width:50pt;height:20pt`, control 50x20pt, with `zoom:2` → 100x40pt.
2. Block: div `width:50pt;height:20pt;background:#f00` ± `zoom:2` → 100x40pt; descendant
   `font-size:10pt` glyph size doubles under ancestor `zoom:2`.
3. Nested/percentage: `zoom:2` in `zoom:2` over `width:25pt;height:10pt` → 100x40pt (x4);
   `width:50%` inside a 200pt `zoom:2` parent → 200pt wide (50% of the laid-out 400pt box),
   height 10pt→20pt; and `zoom:2;width:50%` inside an unzoomed 200pt parent → 100pt wide
   (the percentage itself is not scaled), height 10pt→20pt. Matches Chrome `probe3.html`.
Plus `Css.zoom` parsing and `scaleLengths` token tests (calc, %, em, font-size exclusion, rem factor).

## Verification

All runs `./gradlew --no-daemon` (single-use daemon, ≤1 JVM at a time), logs in this directory:

- `:topdf:test --tests CssZoomTest` (first run): 4/5 passed; the percentage case failed on a wrong
  test expectation (100pt expected, 200pt rendered). Chrome `probe3.html` showed the render is the
  Blink-correct one; the test now asserts both percentage cases above. No code change resulted.
- `:topdf:test --tests CssZoomTest,CssTest,HtmlZoomTest`: BUILD SUCCESSFUL, exit=0 (`test2.log`).
- `:topdf:test --tests "stirling...topdf.html.*"` (whole HTML package): BUILD SUCCESSFUL, exit=0
  (`test3-html-pkg.log`); test-results XML: 368 tests, 0 failures, 0 errors, 0 skipped.
- No spotless/checkstyle in this build.

Changed files: `Css.java` (+96), `Look.java`, `HtmlContext.java`, `HtmlDocument.java`,
`HtmlImages.java`, `FlowImages.java`, new `CssZoomTest.java`, this report + Chrome probes.
The commit (`fix(topdf): honor CSS zoom in HTML layout`) was pushed title-only to
`fix/hf19-css-zoom` on the fork (origin denies the fork account push, 403); no PR created and
no PR comment made.
