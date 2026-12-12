# FIDELITY SPECIALIST - ODT→PDF report

Status: **partial** (3 fixes landed; 2 areas unresolved - see below)
Branch: `fix/fid-odt-pdf-probes` (from `origin/main` 386b68f8), pushed to fork.
Worktree: `~/IdeaProjects/wt-fid-odt-pdf` (single worktree per task text, so one
branch carries the three slug-sized fixes instead of three branches).

## Oracle & method

LibreOffice 26.8.0.3 (`soffice --convert-to pdf`) vs this converter's CLI jar on
the *same* hand-built `.odt` (zip with `content.xml`/`styles.xml`, built by
script; LO-resaved copies were discarded as probes because LO normalizes away
exactly the variants under test, e.g. it drops tracked-changes regions and
`style:display="false"` on re-save). Pixdiff = % pixels differing by >24/255
per channel at 72dpi (`pdftoppm` + PIL). Text recall via `pdftotext`.
Probes built via flat `.fodt` → LO to `.odt` where normalization was harmless
(p0/p1/p3), hand-zipped otherwise (p2b–p9d).

## Probes (before → after where a fix landed)

| Probe | Area | LO | Before | After |
|---|---|---|---|---|
| p0 control | plain text | - | 0.10% | - |
| p1 inherit | style inheritance named→named→automatic, text-style chain | red/bold/italic/blue all present | 0.66% (font metrics) | unchanged, no bug found |
| p2b masterswitch | master page switch via paragraph `master-page-name` | STDHEADER→CHAPHEADER | 0.17%/0.18% ✓ | - |
| p2c/p2d header-display | header(-first) `style:display="false"` | LO prints present headers anyway | ours suppressed (text missing) | **F3**: text exact, 0.08–0.11% |
| p3 list | nested ordered list, `start-value=7` continue | 1) a) b) 2) 7) | ours identical, 0.40% ✓ | - |
| p4b table (14cm page) | header-row repeat, span, pagination | 3pp, 19 rows/p | ours 2pp, 23 rows/p, pitch 11.5pt | **F1**: 3pp, 19 rows/p, pitch 13.8pt; pixdiff 2.65%/2.87%/0.17% = font rasterization only (geometry/bbox equal) |
| p6b/p6c columns | 2-col section, balance + overflow | LO ignores my section-columns syntax (1 col; 2pp overflow) | ours honors spec syntax (balanced; 1p) | **unresolved** - see Risks |
| p7b tracked | hand variants: insertion runs, deletion marker, text-in-change | LO final view = insertions shown, deletions/change hidden; region text leaks only for my invalid hand structure | ours matches on all valid structures tested | **unresolved wrt LO-native docs** - UNO generation failed (below) |
| p8b/p8c fields | variable-set/get, sequence, hidden/conditional text | prints variable-set values + hidden-text always; boolean as `1` | ours dropped both (`SET[]`) 0.52% | **F2**: text exact incl. `VS=[1]`, 0.27%/0.34% |
| p8d hidden-paragraph | paragraph-level hiding | LO hides it | ours hides it ✓ 0.10% | kept suppressed |
| p9a as-char | inline image anchor | x105–162 | x97–154 (font width), 0.42% ✓ | - |
| p9b as-paragraph | wrap=parallel, pos right | wraps | ours full-width pre-F1, 1.30% | 0.39% post-F1 (12pt text), line breaks identical |
| p9c2 to-page | page-anchored inside paragraph | at 15cm/20cm | 0.29% ✓ | - |
| p9d as-paragraph x=12cm | wrap parallel from-left | bbox x396–453 | 1.36% pre-F1 | 0.41% post-F1, bbox identical |

## Fixes (commit f9aa8571, tests + fixtures in commit 2)

1. **default-font-size** - `OdtWriter.stylesXml`: when no paragraph
   `default-style` supplies a size, emit 12pt (ODF initial size) in
   `docDefaults`. Style-less paragraphs previously rendered at the DOCX
   renderer's 10pt default (tables and body alike).
   Test: `OdtTest.theDefaultFontSizeIsTwelvePointsWithoutADefaultStyle`
   (asserts `<w:sz w:val="24"/>` in docDefaults). Fixture: `synth/default-font-size/`.
2. **variable-hidden-fields** - `TextRuns`: render `text:variable-set`
   (boolean values formatted `1`/`0` like LO) and `text:hidden-text`
   children instead of dropping them.
   Test: `OdtTest.variableSetsAndHiddenTextPrintTheirText` (full PDF text).
   Fixture: `synth/variable-hidden-fields/`.
3. **header-display** - `WordPages.shown` is presence-based; LO prints a
   present header/footer even with `style:display="false"` (verified for
   header and header-first).
   Test: `OdtTest.aHeaderMarkedNotDisplayedStillPrints`. Fixture: `synth/header-display/`.

Discrimination: in a second temp worktree at `origin/main` with only the test
file copied over, `--no-build-cache`, all 3 new tests **fail**; with the fixes
they pass. No `git stash` used anywhere.

## Verification

- `./gradlew :topdf:test --tests "*OdtTest*"` - BUILD SUCCESSFUL (5m09s).
- `./gradlew :topdf:test` (full) - BUILD SUCCESSFUL (13m39s), headless.
- CLI probes above re-run after fix (numbers in table).

## Changed files

- `topdf/.../odf/OdtWriter.java` (F1), `TextRuns.java` (F2), `WordPages.java` (F3)
- `topdf/.../odf/OdtTest.java` (+3 tests)
- `synth/{default-font-size,variable-hidden-fields,header-display}/{input.odt,output.pdf,lo.pdf,README.md}`
- `subagents/fid-odt-pdf/REPORT.md` (this file)

## Risks / unresolved

- **Columns (p6)**: ours implements textbook `style:columns` syntax; LO
  ignores my hand-built section styles entirely (also on re-save), so I could
  not establish LO's rendering for a *valid* columns document. Either my
  syntax is subtly wrong or LO drops content.xml-automatic section styles.
  Needs an LO-native columns doc to discriminate.
- **Tracked changes (p7)**: LO-native generation via UNO failed twice
  (LO's python wrapper killed, rc=137, empty log) in this environment.
  On all hand structures valid per spec, final view matches LO. Format-change
  regions (new formatting carried only in the region) remain unprobed.
- **F3 is LO-matching, not spec-matching**: `style:display="false"` should
  hide per spec; LO ignores it (3 probes). If a future LO fixes this, F3
  should be revisited. Present-but-empty headers still emit empty parts
  (visual no-op), and `aPageStyleWithoutHeadersGetsNoHeaderParts` still passes.
- **F1 scope**: only `docDefaults` gains the fallback size; documents whose
  `default-style` sets a different size are unaffected (props merge first).
- **Mid-run incident**: the worktree was externally deleted once (only
  `.gradle/buildSrc/topdf/build` remnants remained, branch intact in the main
  repo). Recreated from the branch, edits reapplied, committed and pushed
  immediately; all numbers above were re-measured after recreation.
- `--fonts <LO fonts dir>` did not stop Times substitution in this
  environment (identical output with/without); p4 pixdiff residue is
  therefore quoted as rasterization, with bbox geometry as the strict check.
