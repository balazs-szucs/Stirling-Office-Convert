# pageref-bookmarks: PAGEREF stale/blank and bookmark destinations discarded

Input: `PAGEREF _Toc1 \h` with a wrong cached result (`9`), `PAGEREF _Toc1`
with no result, `HYPERLINK \l "_Toc1"`, and the target chapter wrapped in
`{\*\bkmkstart _Toc1}…{\*\bkmkend _Toc1}` on page 2.

Before (origin/main and the SOC fid-rtf-pdf snapshot, identical here):
`See 9 and  and jump to chapter.` — stale cache kept, no-result PAGEREF
blank, 0 internal links (the bookmark destinations were skipped, so no
bookmark was ever emitted for the anchor links to resolve to).
LibreOffice 26.8: `See 2 and 2 and jump to chapter.` with an internal
link to page 2.

After (this branch, RTF side only): `See 9 and _Toc1 and jump to chapter.`
with two internal links to page 2 (the PAGEREF `\h` and the HYPERLINK
anchor; LibreOffice emits one). The `9` is the author's cached result,
preserved inside the emitted field, and `_Toc1` is the bookmark name
carried as the cached text of the no-result field, so a missing bookmark
shows the name instead of an empty gap. Recomputing the bookmark's page
number is the DOCX renderer's job (`fix/fd321-wordcraft-gaps`); with that
present both PAGEREF values become `2`.

Fix: `\bkmkstart`/`\bkmkend` are no longer skipped destinations — they
emit paired `w:bookmarkStart`/`w:bookmarkEnd`. PAGEREF emits an
`fldSimple` with its result runs (wrapped in an anchor hyperlink for
`\h`), and without a result it emits the field with the bookmark name as
its cached text, also wrapped in an anchor hyperlink for `\h`.

Tests: `RtfPackageTest.bookmarksBecomeBookmarkStartsAndEnds`,
`pagerefWithoutAResultStillEmitsTheField`,
`pagerefWithAResultKeepsItsResultText`.

Regenerate: `java -jar cli/build/libs/stirling-office-convert-cli.jar input.rtf -o output.pdf`
vs `soffice --headless --convert-to pdf --outdir . input.rtf` (mine as `LO.pdf`).
Pixdiff: `mutool draw -r 72` renders, per-channel difference > 30.
