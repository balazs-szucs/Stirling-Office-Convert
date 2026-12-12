# sect-paperw: `\paperw`/`\paperh` after `\sectd` ignored for the current section

Input: landscape document defaults (`\landscape\paperw15840\paperh12240`), then
`\sect\sectd\paperw12240\paperh15840` for a portrait second section (no `\pgwsxn`).

Before: section 2 stayed 792x612pt (landscape) vs LibreOffice 612x792pt;
pixdiff page2 0.100% only because the white-padded comparison hides the size
mismatch (page1 0.147% both ways).
After: page sizes 792x612 / 612x792 match LibreOffice 26.8 on both pages;
pixdiff page1 0.147%, page2 0.129% (font-rendering noise floor).
Text identical before/after: `LANDSCAPESECTION`, `PORTRAITSECTION`.

Cause: `Content.document()` applied document page properties to the current
section only before the first `\sectd` (`sectStarted` guard), so `\paperw`
written after `\sectd` updated the defaults but not the current section.
Idiomatic `\pgwsxn` sections already matched LibreOffice (probes 15–18).

Fix: always apply to the current section page; removed the guard.
In-code test: `RtfPackageTest.paperSizeWrittenAfterSectdSizesTheCurrentSection`
(fails on origin/main, passes after).

Regenerate: `java -jar cli/build/libs/stirling-office-convert-cli.jar input.rtf -o output.pdf`
vs `soffice --headless --convert-to pdf --outdir . input.rtf` (mine as `LO.pdf`).
Pixdiff: `mutool draw -r 72` renders, per-channel difference > 30.
