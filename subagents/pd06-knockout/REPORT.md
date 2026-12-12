# pd06 — transparency knockout groups

Status: complete (slice). Branch `fix/pd06-knockout-groups` in Stirling-Office-Convert,
base `origin/main` 386b68f8, worktree `wt-pd06-soc`.

## Finding

PDFBox 3.0.8 parses `/K` (`PDTransparencyGroupAttributes.isKnockout()`) but `PageDrawer`
never reads it (0 hits in PageDrawer.java, verified against the 3.0.8 sources jar).
Knockout groups therefore render as accumulating groups. Same upstream gap class as
PDFium (pc08): `/K` parsed, not honoured.

Research (read-only): ISO 32000-1 §11.4.8 element-compositing formula and Adobe patent
US7505046 (each knockout element composites against the group's *initial* backdrop,
weighted by element shape `f`, not alpha); pdf.js PR #21242 (merged 2026-05-12, per-element
temp canvas + binary mask + backdrop restore), PR #21262, open issue #22469 (soft-mask /
nested-group half-erase residual), issue #3136; MuPDF draw-device shape channel
(`fz_knockout_begin/end`); SO/Adobe-spec summaries of `/K` semantics. No GitHub issues in
Stirling-Office-Convert/PDFBox mention knockout (PDFBox issues disabled).

Key formula consequence: knockout differs from accumulating paint only when element shape
exceeds element alpha (constant alpha < 1, or blend modes). Opaque fills prove nothing.
An image whose alpha comes only from its SMask has shape == alpha, so accumulating paint
already matches the spec (confirmed against MuPDF, below).

## Probe (MuPDF oracle)

`probe/gen_probe.py`, `probe/gen_probe2.py` — synth PDFs, 612x792, yellow page background,
group at (100,100): opaque red square, then blue element at /ca 0.5 overlapping it, plus a
disjoint green square. MuPDF 1.28 `mutool draw` pixels (72 dpi):

| case | overlap (175,617) | red-only | blue-only | green |
|---|---|---|---|---|
| iso-ko | (129,129,126) | red | (129,129,126) | green |
| noniso-ko | (129,129,126) | red | (129,129,126) | green |
| non-ko control | (128,0,126) purple | red | (129,129,126) | green |
| image SMask-only ko | (126,0,128) — accumulates, shape==alpha | red | (126,126,128) | — |
| image /ca 0.5 ko | (128,128,127) | red | — | — |
| text /ca 0.5 ko | bbox gray 3241, purple 0 | — | — | — |

Pre-fix GuardedRenderer on identical content: overlap (127,0,128) for both KO variants
(bug reproduced; control passed).

## Fix (`GuardedRenderer.Drawer` only)

`processTransparencyGroup` now tracks knockout state (saved/restored per group; non-KO
subgroup resets it, nested KO re-enables). While active, each painting hook first erases
earlier group content inside the element shape (`AlphaComposite.Src`, transparent paint,
current clip via `setClip()`, state restored), then paints normally over the initial
backdrop:

- `fillPath` — cloned path with the operator's winding rule (covers f/F/f*/B/B*/b/b*
  via PageDrawer's virtual dispatch; stroke sub-paint of B-operators erases its own
  stroke outline only).
- `strokePath` — replicated stroke geometry (transformed width/dash/cap/join/miter).
- `drawImage` — unit-square footprint, only when non-stroking constant alpha < 1
  (SMask-only images accumulate, matching MuPDF/spec).
- `shadingFill` — current clip ∩ shading BBox.
- text — fill-mode glyph outline (PDVectorFont path × text-rendering matrix × font
  matrix) and stroke-mode stroked outline; substitute-glyph branch erases its shape.
- Type3 glyphs suspend knockout inside the charproc (glyph paints as one element).

Isolated groups start transparent and non-isolated Normal groups render on a transparent
surface composited over the backdrop afterwards, so erase-to-transparent equals the
initial backdrop in both cases. AA edges erase partially (coverage-weighted), matching
the spec's shape-weighted average to within rasterisation.

## Residuals (documented, not in slice)

- Non-isolated knockout groups whose elements use blend modes: PDFBox renders those
  through package-private `GroupGraphics` (backdrop copy + separate alpha surface);
  knockout stays inactive there (detected by class name) and elements accumulate.
- Subgroup-as-element footprint: a subgroup's contents accumulate internally (correct),
  but its composite onto a knockout parent does not knock out earlier parent elements
  under its alpha footprint (pdf.js #22469 class). Alpha-accurate footprint needs a
  shape channel PDFBox does not expose.
- Pattern fills: erase uses the full path; a shading pattern that paints only part of
  the path (BBox-clipped) over-erases the unpainted part.
- ca<1 image with SMask alpha: full-rect erase instead of mask-weighted erase.
- Hidden-OCG (marked content) elements: PageDrawer's hidden-content counter is private;
  an element PDFBox skips could still erase. Rare (needs OCG + KO + overlap).
- Blend-mode elements inside isolated KO groups blend against transparent after erase
  (no-op erase); blend against a non-transparent initial backdrop is the GroupGraphics
  case above.

## Tests

`core/.../extract/KnockoutGroupTest.java` (6 tests, tolerance ±4/channel vs MuPDF):
isolated KO, non-isolated KO, non-KO control, stroke-over-fill KO, image-/ca KO,
text KO (pixel-count: knocked-out gray ≫ accumulated purple).

Verification (single JVM runs, headless):
`./gradlew :core:test --tests KnockoutGroupTest --tests GuardedRendererTest` — green.
Broader: + PageTokensTest, RgbGroupTest, ContentTokensTest — 23/23 green, 0 failures.

Changed files:
- `core/src/main/java/stirling/software/officeconvert/extract/GuardedRenderer.java`
- `core/src/test/java/stirling/software/officeconvert/extract/KnockoutGroupTest.java`
- `subagents/pd06-knockout/` (this report, probe generators, synth PDFs, MuPDF PNGs)
