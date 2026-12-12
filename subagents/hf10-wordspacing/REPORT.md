# HF10 — word-spacing ignored: plumbing + layout + justification interplay

Date: 2026-12-12. Base SOC `386b68f8` (origin/main). Worktree
`~/IdeaProjects/wt-hf10-soc`, branch `fix/hf10-word-spacing`, pushed to fork
`balazs-szucs/Stirling-Office-Convert` only. No PR. JPDFium main checkout and
SOC main checkout untouched (both dirty, left dirty; no stash anywhere).
Criterion (deep30/d04, chr16 gap 2): `word-spacing` was byte-identical to
control — no field in HTML `Look`/`RunStyle`, and `pdf/TextStyle.wordSpacing`
was never fed from HTML. Pattern followed: letter-spacing lane plus the
chr16 `lastAlign`/`so:lineHeight` private-carrier precedent.

## Chrome reference (measured before coding)

Headless Chrome, Arial 20px, `alpha beta gamma`, range-rect gaps:
control gap 5.547px; `20px` +20px/space (width 165.672→205.672);
`20pt` +26.664px/space; `1em` +20px; `0.5em` and `50%` +10px; `100%` +20px;
`-4px` −4px; `-100%` −20px. So: px/em/% all per U+0020 space, em and %
resolve against the font size, negatives allowed. Inheritance check:
parent 40px `word-spacing:0.5em` computed 20px and a 10px child inherited
that fixed 20px (width 122.844 vs 92.844 for the child's own 0.5em) — i.e.
em/% resolve at the declaring element and inherit as a fixed length.

## The fix (one vertical lane, HTML → model → DOCX → painter)

- `core/model/RunStyle`: new trailing component `float wordSpacing`
  (canonical ctor; all existing delegating ctors preserved, default 0);
  `withWordSpacing()`; every `with*` preserves it.
- `topdf/html/Look`: `wordSpacing` field, inherited via `copy()`; parsed
  next to letter-spacing with `Css.length(v, size, size)` (px/pt/em/%/calc,
  em/% at the declaring element's size), clamped to ±20pt like
  letter-spacing. `normal`/`initial` → 0; `inherit`/`unset` keep the
  inherited value; unparseable keeps inherited (invalid declaration).
  `run()` carries it into `RunStyle`.
- `topdf/html/Measure` + `Controls`: wordSpacing added per U+0020 in the
  estimated-width paths; style reconstructions preserve it.
- DOCX roundtrip (no standard element — `w:spacing` is char spacing):
  `core/docx/RunXml` emits `<so:wordSpacing so:val="twips"/>` when it
  differs from base by ≥0.05pt, same private-carrier pattern as
  `so:lineHeight`/`so:size` (`xmlns:so` + `mc:Ignorable="so"` already on
  the root); `topdf/docx/RunProps` parses/merges `so:wordSpacing`;
  `topdf/docx/Look.of` applies it to `TextStyle.wordSpacing`, clamped
  `[-size, 200]` exactly like charSpacing.
- Layout measuring: downstream `TextStyle.width` already counted
  `spaces × wordSpacing`; `topdf/docx/Item.measure` now also adds it for
  the shaped/emoji branches (previously charSpacing only), and the emoji
  painter adds it per space to match.
- Justification interplay (`topdf/docx/LinePainter.flush`): the justified
  path *replaced* wordSpacing with the justification extra
  (`style.wordSpacing(start.wordExtra)`), which would have dropped the
  base spacing at paint time while measuring included it — justified
  lines would have ended short by `spaces × wordSpacing`. Now additive:
  `wordSpacing(base + wordExtra)`; `wideSpaces` already consumed
  `style.wordSpacing()` so it inherits base+extra correctly. Free space
  for justification is computed after base word-spacing (via `Item.width`),
  matching Blink (spacing applied, then remaining free space distributed).
- Model writers: `core/html/HtmlText` emits `word-spacing:` beside
  letter-spacing; JSON model writes/reads `wordSpacing` (omitted when 0).
  ODT/RTF/PPTX writers unchanged (no word-spacing property there;
  `w:spacing`/`\expndtw` are char spacing) — declared limit below.

## Tests (discriminating, Chrome-valued)

`topdf/.../html/WordSpacingTest` (10 tests, PDFBox word geometry):
px (+15pt/space), pt (+20), em 1em/0.5em (+15/+7.5), % 50/100 (+7.5/+15),
negative −4px (−3), `normal` reset inside a spaced parent, `inherit`,
em-resolves-at-declaring-element (parent 40px 0.5em → child 10px still
+15pt), justified lines flush at left+300pt with word-spacing 20px, and a
last-line-not-stretched guard. `core/.../sink/WordSpacingDocxTest`:
DOCX carries `<so:wordSpacing so:val="300"/>` for 15pt and nothing at 0.

Discrimination on base `386b68f8` (temp worktree, test copied in):
8 fail, 2 pass by design — the justify-flush and last-line guards pass on
base because base ignores word-spacing entirely (nothing to drop); they
guard the additive-paint fix, not the base bug.

Fixture trio `subagents/hf10-wordspacing/{input.html,expected.txt,output.txt}`
(output measured from this build via CLI + pdftotext -bbox):
control gap 4.17pt; 20px and 1em gaps 19.17pt (Δ+15.00); −4px gap 1.17pt
(Δ−3.00); justified lines right edge 327.74 (= 27.75 + 300pt box, flush);
last line not stretched.

## Verification

- Suites (headless, `--no-daemon`): `:core:test` 1194 tests, 0 failures
  (1 skipped); `:topdf:test` 2507 tests, 0 failures (9 skipped).
- New tests: 10/10 topdf + 2/2 core pass.

## Status

- Status: complete. Branch `fix/hf10-word-spacing` pushed to fork only;
  title-only commit; no PR, no stash, dirty checkouts untouched.
- Changed files: `model/RunStyle.java`, `docx/RunXml.java`,
  `html/HtmlText.java`, `json/ModelJson.java`, `json/JsonModel.java`,
  `build/RunBuilder.java`, `topdf/html/Look.java`, `topdf/html/Measure.java`,
  `topdf/html/Controls.java`, `topdf/docx/RunProps.java`,
  `topdf/docx/Look.java`, `topdf/docx/Item.java`, `topdf/docx/LinePainter.java`,
  `WordSpacingTest.java`, `WordSpacingDocxTest.java`,
  `subagents/hf10-wordspacing/{REPORT.md,input.html,expected.txt,output.txt}`.
- Remaining risks/limits: (1) HTML-layer clamp ±20pt mirrors letter-spacing;
  larger declarations clamp (docx layer allows [−size, 200]). (2) Only
  U+0020 counts (NBSP does not) — matches downstream `TextStyle` and Blink.
  (3) `so:wordSpacing` is our private attribute; Word ignores it (same as
  `so:lineHeight`), and it only appears when ≠ base. (4) ODT/RTF/PPTX
  output lanes do not carry word-spacing. (5) SVG lane already handled
  word-spacing (`SvgText`) and is untouched.
