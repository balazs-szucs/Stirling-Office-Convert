# hf20 slice-1 — `float: footnote` in HTML → PDF

**Status: complete for the slice (collection + per-page bottom emission via the existing sink footnote area).**
**Worktree:** `~/IdeaProjects/wt-hf20-soc` · **Branch:** `fix/hf20-footnotes` · **Base:** SOC `origin/main`
(`386b68f8`, Stirling-Office-Convert fork) — title-only push, no PR, no stash. JPDFium main checkout untouched.

## Why this shape

The HTML layout engine (`topdf/.../html/Flow.java`) streams model blocks to a `DocSink`. That sink
already has a complete footnote contract: `DocSink.footnote(id, paragraphs)` plus inline
`Inline.FootnoteRef` / `Inline.FootnoteMark`, implemented by every writer (docx, odt, rtf, html, epub,
markdown, text, json). For HTML→PDF the sink is `DocxWriter`, and the docx→PDF renderer already lays
notes in a per-page footnote area (`topdf/docx/FootnoteFlow.java`): it reserves note height on the
call's page (pushing body lines onward when a note would not fit), draws the separator/continuation
rules, splits over-long notes across pages, and keeps numbering in document order. So hf20's missing
piece was only the HTML side: recognise `float: footnote`, take the element out of the flow, leave a
call marker inline, and register the captured body with the sink. No sink changes were needed.

## References

- CSS GCPM 3 §2 (https://www.w3.org/TR/css-gcpm-3/#footnotes): `float: footnote` removes the element
  from the flow, inserts a `::footnote-call` (default: superscript counter) in its place, increments
  the footnote counter, and places the body (with `::footnote-marker`) in the footnote area at the
  bottom of the call's page, in document order.
- Chromium issue 376428674 ("Support footnotes from CSS Generated Content for Paged Media", P3, open):
  Chrome has no footnote support — this is the one deep36 gap shared with Chrome. Chrome print
  behaviour therefore cannot be probed for footnotes; GCPM (and Prince/Vivliostyle behaviour, which
  implement the same model) is the reference.
- openhtmltopdf #364 → PR #711 (merged 2021): Java HTML→PDF footnotes support request and the
  page-bottom implementation, same model.
- Adobe community threads on Word→PDF footnotes concern superscript/link fidelity in Acrobat's
  Word conversion, not HTML `float: footnote`; no Adobe HTML-footnote behaviour to mirror.

## Fix landed

- `Flow.element()` intercepts `float: footnote` (case-insensitive) before the normal block/inline
  dispatch (but after hidden/display-none/positioned handling). New `Flow.footnote()`:
  - captures the element's rendered paragraphs with a cell-style sub-`Flow` (`inner.single(...)`),
    so inline styles, links, breaks and images inside the note survive;
  - flattens any table in the note to its paragraphs (the sink contract is paragraph lists);
  - strips `pageBreakBefore` captured from the body flow;
  - prepends an auto-numbered `Inline.FootnoteMark` (superscript) to the first note paragraph,
    mirroring the docx pipeline's `NoteWriter`;
  - registers the body via `HtmlContext.note(id, paras)` → `DocSink.footnote` **before** laying out
    the call, so hold-back sinks (`NoteHold`, used by odt/rtf) already have the note when the block
    carrying the reference arrives;
  - emits `Inline.FootnoteRef(id, marker, superscript style)` inline in place of the element and
    marks `lastSpace = false` so following text keeps its separating space and reflows onto the
    body line.
- `HtmlContext` now retains the `DocSink` and owns the document-order footnote counter
  (`nextFootnote()`) plus an `inFootnoteBody()` nesting guard: a `float: footnote` element nested
  inside a captured note body is rendered inline there instead of recursively becoming a new note
  (the guard is context-wide, so cell/box sub-flows created during capture are covered too).
- Numbering is the plain decimal counter (id = marker). Downstream docx numbering
  (`Ctx.noteNumber`) renumbers by encounter order under the document's footnote settings, so
  restart-per-page / custom formats from settings still apply at render time.

## Discriminating tests (`FootnoteTest`, new)

All three failed on base `Flow.java` (note text rendered inline in the body line) and pass with the
fix; verified by running them before the change.

1. `aFootnoteLeavesTheLineAndLandsAtTheFootOfThePageBelowASeparator` — span footnote in a one-line
   paragraph on a 300×400pt page: call `1` is a raised superscript word between `text` and
   `continues`; `continues` stays on the body line; the note sits at the page foot
   (top ≈ 357 of 400pt page, content bottom 364) and a separator rule row is found in the rendered
   image between body and note.
2. `twoFootnotesKeepTheirOrderAndBothLandBelowTheBody` — two notes in one paragraph land below the
   body in order (`1FirstNote` above `2SecondNote`), calls `1`/`2` superscript inline, following
   body text (`gamma`) unmoved on the body line.
3. `aFootnoteStaysOnItsCallsPageWhileTheBodyFlowsPastIt` — call after 40 filler lines on page 1 of
   a multi-page document: the note is on page 1 at its foot (top ≈ 763, content bottom ≈ 770)
   while the following body lines flow onto page 2 — i.e. the per-page area + body reflow the
   sink provides, no endnote-at-document-end behaviour.

## Verification

- `./gradlew :topdf:test --tests "*FootnoteTest*"` (headless, 1 test JVM): green (3 tests).
- Full suite `./gradlew :topdf:test` (headless): **BUILD SUCCESSFUL — 2500 tests, 0 failures,
  0 errors, 9 skipped** (259 suites, incl. the 3 new `FootnoteTest` cases; counts read back from
  `topdf/build/test-results/test/*.xml`).

## Residuals / not in this slice (documented honestly)

1. **CSS surface**: `@footnote` area styling (max-height, borders/background of the area),
   `::footnote-call` / `::footnote-marker` author styles and `content`, `footnote-display`,
   `footnote-policy`, `float-reference`, and counter styles / per-page restart via author CSS are
   not parsed — the existing cascade has no handling for them (`grep` empty). Markers are always
   the decimal counter, superscript call, set straight against the first note word.
2. **Nested footnotes** inside a footnote body render inline (by design, guard above).
3. **Speculative/double layout**: elements laid out twice by measuring passes (absolutely-positioned
   hang measuring) would register a note per layout pass. Normal flow, cells, rows and boxes lay
   out once and are covered; positioned subtrees are unprobed.
4. **Block-level footnote elements** (e.g. `<aside class=fn>` between paragraphs) are captured and
   registered, but the call is emitted as its own inline run in the surrounding flow rather than a
   dedicated `footnote-display` treatment; unprobed by the trio above (the inline-span case is the
   GCPM canonical shape).
5. **Tables inside a note** are flattened to their paragraphs (sink contract); table structure
   inside notes is lost.
6. Footnotes in multicolumn (`columns()`) or `position: running()` contexts follow whatever the
   downstream sink does with the reference; unprobed.
7. The footnote area's height reservation, splitting and continuation separators are the docx
   sink's existing Word semantics (e.g. a note that does not fit splits after its first lines),
   not GCPM `footnote-policy` — acceptable for slice-1, noted here rather than hidden.

## Changed files

- `topdf/src/main/java/stirling/software/officeconvert/topdf/html/Flow.java` — `float: footnote` interception + capture (`footnote()`).
- `topdf/src/main/java/stirling/software/officeconvert/topdf/html/HtmlContext.java` — retained sink, footnote counter/registration, capture nesting guard.
- `topdf/src/test/java/stirling/software/officeconvert/topdf/html/FootnoteTest.java` — the three discriminating tests above.
- `subagents/hf20-footnotes/REPORT.md` — this report.
