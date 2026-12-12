# hf18 — abspos paint order wrong: 0px visible when escaping to grandparent

Status: complete
Branch: `fix/hf18-abspos-order`, worktree `wt-hf18-soc`, base `origin/main` 386b68f8 (Stirling-Office-Convert fork `balazs-szucs/Stirling-Office-Convert` read-only checks only). Title-only commit message on push.

## Fork / dependency check (ls-remote)

- `fork/fix/html3-zindex` = 16d50e2a "fix(html): paint positioned siblings in z-index order" (Positioned.hang sort only).
- `fork/fix/chr14-stacking` = 99c627a2 on top of html3: "trap positioned descendants in stacking contexts" (walk trappedAt + stackLevel, incl. `container-type` treated as a stacking context).
- Both unmerged. Preferred standalone fix on main per task; the sort/trap mechanics are reimplemented here **minus container-type trapping**, which Chrome probes contradict (below). When chr14/html3 land, expect a textual overlap in `Positioned.walk`/`hang` — keep the container-type exclusion and the front-layer empty-box rule from this branch.

## Chrome ground truth (Chrome 158.0.8127.108, `--headless=new` screenshots 1x + computed-style dumps)

Geometry: relative grandparent (GP), blue in-flow parent (`margin-left:40px`), red abspos `left:0;top:0;width:80px;height:60px`.

| Case | Chrome result |
|---|---|
| `container-type:inline-size` parent (p1/r3) | red at **GP origin (0,0)**, red **over** blue in overlap. `offsetParent=GP`, computed `contain=none`. Identical to plain static parent. |
| `container-type:size` parent (q3) | same: not a CB, not trapped (red z999 beats sibling blue z1). |
| plain static parent escape (p2/r1, p07b control) | red at GP origin, **over** parent background in overlap. |
| direct abspos, DOM before or after in-flow cover (p3/q6) | red **over** cover either way (positioned layer > in-flow layer). |
| red z-index:-1 (p4/q7) | red **under** cover; also under GP white background (0 red px). |
| red z2 DOM-first vs blue z1 (p5) | **red over** overlap. |
| `contain:layout` wrapper, red z999 vs sibling blue z1 (q1) | red at **wrapper origin (40,0)** (CB), **blue over** red in overlap (SC trap at level 0). |
| `opacity:.5` wrapper (q2) | trap: blue over red in overlap; red at GP origin (not a CB). |

So `container-type` is neither containing block nor stacking context in Chrome — escaping through it is correct positioning, and its descendants participate in the grandparent stacking context with their own z-index.

## Converter baseline on main (probe pixel tests, PDF rendered 1x)

- Auto-height GP / root escape (r1 plain, r1b container-type, r2 root): overlap (CSS 50,10) = **BLUE**; red visible only outside the blue parent (1350px strip). Chrome: RED. This is the reported 0px-in-overlap symptom, and it is general (plain control fails identically).
- Boxed explicit-height GP: blue in-flow cover div is lost as a spacer in the cell (separate pre-existing confound; red-vs-blue abspos probes in the same geometry did discriminate: p5 overlap BLUE on main vs RED in Chrome).
- p5 z-sort: overlap BLUE on main (DOM order), RED in Chrome.
- q1 contain-layout: red at GP origin and over blue on main; Chrome: red at wrapper origin, blue over.

### Mechanism

1. `Positioned.walk` collects escaped abspos at the nearest `contains()` ancestor; `hang()` laid them out in DOM walk order (no z-index sort, no stacking-context trap) anchored before the containing block's flow content.
2. Empty abspos boxes become `Inline.Shape` (`Positioned.box` empty branch). In the HTML→DOCX→PDF chain, shapes are `behindDoc` drawings: `Painter.page` paints behind floats, then placed paragraph shading/text, then decor, then front floats (TextBoxes). A behind Shape therefore paints **under all in-flow shading/text** of the containing block regardless of anchor position or z — 0px visible wherever in-flow content covers it. Text-bearing abspos (TextBox, front) did not have this symptom.

## Fix (standalone, `Positioned.java` only)

1. **Stacking-aware walk + sort**: `walk` records, per item, the stack levels of stacking contexts crossed between containing block and item (`trappedAt`): positioned+z, fixed/sticky, flex/grid item+z, opacity<1, isolation:isolate, mix-blend-mode, will-change of SC properties, contain layout/paint/strict/content, transform/translate/rotate/scale/filter/backdrop-filter/clip-path/mask/perspective. **`container-type` deliberately excluded** (Chrome probes above). `hang()` stable-sorts by stack key (trapped levels, then own z-index with auto=0).
2. **Front-layer empty boxes**: an empty positioned box whose effective level at the containing block is >= 0 (first trapped level, else own z) is emitted as a front `Inline.TextBox` instead of a behind `Inline.Shape`, so it paints over in-flow content like Chrome's positioned layer. Negative levels, fixed items, and ellipse boxes keep the Shape (behind = under in-flow, matching negative z-index; fixed layer behaviour unchanged).
3. No change to `contains()` (reverted during development: making `contain:layout` a CB fixed red's position in q1 but broke the trap paint order across hang sites, since the item would then hang inside the wrapper instead of the grandparent walk; positioning for `contain:` CBs remains a pre-existing limitation, noted below).

## Verification

Chrome probes (screenshot bboxes/pixels) vs converter probes (same geometry, PDF pixels):

- r1/r1b/r2: overlap RED (was BLUE), red full 2700pt px, blue 9900 — matches Chrome.
- p5 z-sort: overlap RED (was BLUE) — matches Chrome.
- q4 container-type trap: overlap RED — matches Chrome (and would fail on chr14's container-type trapping).
- q1 contain-layout: overlap BLUE — matches Chrome paint order (red position remains at GP origin; see limitations).
- r3 negative z (auto GP): overlap BLUE ✓. Note: outside the blue parent the red strip remains visible in the converter whereas Chrome paints it under the GP white element background — the converter treats that GP background as page/canvas background (painted first), a pre-existing model limitation not addressed here.
- r4 boxed GP with text cover, r5 text abspos: RED over cover ✓.

Tests (`PositionedTest`, 36/36 pass, was 30):

- `escapedAbsolutePaintsOverItsStaticParentsBackground` (plain + container-type) — fails on main (overlap BLUE).
- `absolutePaintsOverInFlowCoverInEitherDomOrderAndFromTheRoot` — fails on main.
- `negativeAbsoluteStaysUnderInFlowCover` — guards the negative branch of the conversion.
- `positionedSiblingsPaintInZIndexOrder` — fails on main.
- `stackingContextsTrapPositionedDescendantsButContainerTypeDoesNot` (opacity + contain:layout trap with sibling DOM-first so main fails; container-type opposite expectation) — trap part fails on main and on html3-zindex; container part fails on chr14.
- `stackingContextKeepsOrderInsideTheGroup` (contain:layout group).

Fixture trio: `topdf/src/test/resources/synth/abspos-paint-order/{input.html,output.pdf,README.txt}` (container case + plain control). Oracle pixdiff vs Chrome screenshot (72dpi, page 1, max-channel>16, aligned by @page margin): **after 0.39%**; before (main) the two overlap regions alone are 2700px = 2.68% of the page painted blue instead of red.

Broader suite: `:topdf:test --tests 'stirling.software.officeconvert.topdf.html.*'` — **369 tests, 0 failures/errors** (22 classes, includes the 36 PositionedTest tests).

Build note: shared `~/.gradle` locks were saturated by other agents (load >100); runs used a private `GRADLE_USER_HOME` with hardlinked caches, `--offline --no-daemon`, workers.max=1, headless. No stash used; dirty trees in other worktrees untouched.

## Limitations / deps

- `contain:layout|strict|content` and other CB triggers (filter/perspective/clip-path/…) are still not containing blocks in `Positioned.contains()` (pre-existing; only transform/positioned are). Escaped abspos through them keeps grandparent positioning; the trap paint order is nevertheless correct via `trappedAt`.
- Negative-z **text** abspos (TextBox, front layer) still paints over in-flow content; only empty boxes get the behind/next treatment. Pre-existing.
- Empty ellipse abspos keeps the behind Shape (TextBox geometry has no ellipse); uneven-border-only boxes unchanged.
- Overlaps fork `fix/html3-zindex` (16d50e2a) and `fix/chr14-stacking` (99c627a2) in `Positioned.walk`/`hang`; standalone on main per task preference. Do not land chr14's `container-type` SC branch without re-probing Chrome.
- GitHub/Adobe: read-only (ls-remote/fetch only, no comments per policy).

## Changed files

- `topdf/src/main/java/stirling/software/officeconvert/topdf/html/Positioned.java`
- `topdf/src/test/java/stirling/software/officeconvert/topdf/html/PositionedTest.java`
- `topdf/src/test/resources/synth/abspos-paint-order/{input.html,output.pdf,README.txt}`
- `subagents/hf18-abspos/REPORT.md` (this file)
