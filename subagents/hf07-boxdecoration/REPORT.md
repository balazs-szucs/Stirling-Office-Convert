# HF07 — `box-decoration-break: clone` semantics absent (deep16 G1, chr02 G1)

Status: **complete** — clone now implemented on both SOC surfaces where it was absent,
tested, pushed to fork only (`balazs-szucs/Stirling-Office-Convert`, branch
`fix/hf07-box-decoration-clone`, no PRs). One remainder item deferred (below).

## Verdicts (one line each)

| Surface | Behaviour before | Behaviour after |
|---|---|---|
| Chrome print of SOC-exported HTML | `slice` (initial): no border on break edges, box looks cut open | `clone` emitted: every fragment closed/opened with its own border; background unchanged (already per-fragment) |
| SOC HTML→PDF, boxed div (fill/3+ edges) | Cloned borders+bg on every fragment **unconditionally** (property ignored) | Unchanged (see remainder) |
| SOC HTML→PDF, 1–2-edge bordered div (contained path) | Top border never painted; bottom only at true end; clone == absent | `clone` forces the boxed path: borders repeat on every fragment |
| SOC HTML→PDF, background only | Background repeats on every fragment (contained + boxed) | Unchanged, now pinned by test |
| PDF (authored pages) | No fragmentation concept; paint ops are per-page | No change needed |

## 1. Spec and research (read-only)

- CSS Fragmentation Module 3, §5.4: `box-decoration-break: slice | clone`, initial `slice`,
  applies to all elements, not inherited. `clone`: "Each box fragment is independently wrapped
  with the border, padding, and margin… The background is drawn independently in each fragment."
- Blink: Chrome 130 shipped full unprefixed support for inline **and** block fragmentation
  (Intent to Ship, `blink-dev`; Chrome for Developers blog, 2024-10-11). Before that, Blink had
  `slice` for block fragmentation and `-webkit-box-decoration-break:clone` for inline only —
  hence emitting both prefixed and unprefixed declarations.
- Gecko shipped earlier; WebKit still prefixed/inline-only (WebKit standards-positions #366).
- GitHub (WeasyPrint #961): bordered multi-page boxes and reader-dependent hairlines at breaks;
  Adobe Reader (10.1.2) showed thin break-edge lines that other viewers suppress and that do not
  print — a viewer artifact, not a semantics source. PDF pages are fixed-size authored surfaces;
  there is no box fragmentation to clone in PDF itself (same conclusion as chr04 §2c/§3).
- chr04 §2c had already probed Blink: slice = no break-edge border, clone = magenta border at
  both break edges, background green in both modes. hf07 reproduces and extends that to SOC.

## 2. Chrome-print probes — empirical (Chrome 158.0.8127.108, headless CLI)

Fixtures: `work/frag-{slice,clone,webkit}.html` — 180mm-tall `3pt solid #ff00ff` border,
`#00ff00` background, `@page 200×120mm margin 10mm`. Sampled @50dpi (`work/sample.py`):

| Variant | Page 1 magenta rows | Page 2 magenta rows | Green @mid |
|---|---|---|---|
| `slice` | 20–21 (true top only) | 187–189 (true bottom only) | 350 / 350 |
| `clone` | 20–21 + 215–216 | 20–21 + 201 | 350 / 350 |
| `-webkit-…:clone` only | 20–21 + 215–216 | 20–21 + 201 | 350 / 350 |

So in Blink both spellings clone block fragments since Chrome 130, and backgrounds paint on
every fragment regardless — the clone delta is exactly the break-edge borders (plus
padding/radius/shadow per spec).

## 3. SOC behaviour before the fix — empirical

### 3a. Core HTML export (`HtmlBlocks`) — the user-visible bug

Grepped `origin/main`: zero `box-decoration-break` anywhere. Decorated fragmentable elements
were emitted bare: shaded/border-bottom paragraphs (`paragraphCss`), bordered/filled text boxes
(`floats`), bordered/shaded table cells (`cell`). Printed from Chrome (or any spec UA), a tall
bordered text box fragments with **no border on continuation pages** (fixture trio, §5).

### 3b. Topdf HTML engine — three probed surfaces

End-to-end `OfficeToPdf.convert` probes (same magenta/green sampling, 70-line boxes):

1. **Boxed path** (fill + all 4 borders): 5 pages; every page magenta at top (row 20) and at its
   bottom edge (204/211…; true bottom 60 on p5); green full-width. **Identical for `slice`,
   `clone`, and absent** — the property was ignored, and the Word renderer's row splitter
   (`RowSplitter.edged`, spacing ≤ 0) closes/opens split rows with the cell's own borders, i.e.
   clone-by-default for boxed divs. Clone *outcome* present; slice *semantics* absent.
2. **Contained path** (top+bottom borders only, no fill): magenta **only** at row 47 of the last
   page (the transferred `border-bottom`). Top border is never painted on this path, and `clone`
   changed nothing — clone genuinely absent here.
3. **Background-only, long text** (7000 chars): green on every page (p1 @mid 145 — mid-row lands
   on a text line gap; p2–p5 full 346). Background-clone already holds on the contained path.

## 4. Fix

### Core HTML export — `HtmlBlocks.CLONE`

`-webkit-box-decoration-break:clone;box-decoration-break:clone;` appended when an element
carries decoration that slicing would cut:
- paragraph with `shading >= 0` or `borderBottom > 0` (`paragraphCss`),
- text box with any fill/border/radius CSS (`floats`),
- cell with any visible border or shading (`cell`).

Undecorated elements emit nothing (slice default preserved). `HtmlBlocks` is shared with the
EPUB writer; there the declaration is likewise the spec-correct wrapping for reflowed fragments
and is ignored by readers without support.

### Topdf HTML engine — clone forces the boxed path

- `BoxCss.clones(d)`: `box-decoration-break` (falling back to `-webkit-box-decoration-break`)
  equals `clone` — same fallback pattern as `-webkit-line-clamp` in `BoxCss.clipHeight`.
- `Flow.boxed(...)`: a cloned element with ≥1 border edge now qualifies as a box even with only
  one or two edges (previously: fill, ≥3 edges, side bar, or shadow required). The boxed path
  paints cell borders+shading per row fragment in the Word renderer, giving spec clone on every
  continuation page. No existing input changes: no test or fixture used the property before.

## 5. Fixture trio

`synth/boxdecoration/{soc-before.html, soc-after.html, README.md}` — real `HtmlWriter` output
for a bordered/filled text box spanning 4 printed pages; before = after minus the clone
declaration (the only textual delta). Chrome 158 print @50dpi:

| Page | before (slice) | after (clone) |
|---|---|---|
| 1 | rows 24–25 top only | 24–25 + 215–216 |
| 2 | none | 20–21 + 215–216 |
| 3 | none | 20–21 + 215–216 |
| 4 | 67–68 true bottom only | 20–21 + 98–99 |

## 6. Tests (all headless, single JVM lane `--no-daemon -Dorg.gradle.parallel=false`)

- New `HtmlBoxDecorationTest` (core, 5 tests): shaded para, border-bottom para, and filled/
  bordered text box and shaded/bordered cell emit clone; plain paragraph/cell emit nothing.
  Base emission had zero hits for the property (grep), and the Chrome fixture above is the
  rendering-level fail-on-base proof.
- New `BoxDecorationTest` (topdf, 3 tests): `clone` on a top+bottom-bordered fragmented div →
  magenta at p1 top **and** bottom and p2 top; `slice` → no magenta on p1/p2;
  background-only long div → green on p2 and last page.
  **Fail-on-base run:** with the `BoxCss`/`Flow` changes temporarily reverted (saved patch,
  no stash), `cloneClosesAndReopensBordersOnContinuationPages` **failed** at line 86
  (p1 top border absent); restored patch → green.
- Full suites on the committed tree: `:core:test` **1197 tests green**, `:topdf:test`
  **2500 tests green** (0 failures/errors), 14m36s. No locked baselines/fixtures modified;
  no existing tests weakened.

## 7. Remainder (deferred, deliberate)

1. **Explicit `slice` on the topdf boxed path still clones.** SOC HTML→PDF passes through an
   intermediate DOCX, which has no `box-decoration-break` intent anywhere; the Word renderer's
   `edged()` closing/opening is Word-accurate for DOCX inputs and must not be flipped globally.
   Encoding intent would need either a custom DOCX marker (leaks into user files) or value-dependent
   `tblCellSpacing` (side effects on cell layout). Deferred: today clone and default both render
   cloned boxed borders — clone is correct, slice is not honoured on this one path.
2. **Top border on the contained path is unpainted generally** (pre-existing approximation:
   top/left/right borders become indents/spacing, only `border-bottom` transfers). Clone now
   routes 1–2-edge cases to the boxed path; >4000-char flows, inline elements, multi-column
   containers (`columns()` returns before `boxed()`), and table-cell fragmentation in the topdf
   engine keep today's behaviour. Backgrounds clone on all of these already.
3. **Background-image positioning per fragment** (`background-repeat:no-repeat` redrawn per
   fragment under clone): boxed image backgrounds paint via `Backgrounds.paint` over the whole
   box height; per-fragment redraw was not probed and is not changed.
4. Padding/margin cloning: spec clones padding (margins truncated on blocks); SOC's boxed cell
   margins are per-row in DOCX, which approximates this; not separately tested.

## Changed files

- `core/.../html/HtmlBlocks.java` — `CLONE` emission (3 sites above)
- `core/.../html/HtmlBoxDecorationTest.java` — new, 5 tests
- `topdf/.../html/BoxCss.java` — `clones(d)` reader
- `topdf/.../html/Flow.java` — clone qualifies a ≥1-edge element as boxed
- `topdf/.../html/BoxDecorationTest.java` — new, 3 tests
- `subagents/hf07-boxdecoration/` — this report, `synth/boxdecoration/` fixture trio, `work/` Chrome probes

Dirty trees in the main JPDFium and SOC checkouts untouched (no stash/reset/clean anywhere).
