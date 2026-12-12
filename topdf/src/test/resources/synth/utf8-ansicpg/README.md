# utf8-ansicpg: UTF-8 document codepage ignored until a font is selected

Input: `\ansicpg65001`, one `\fcharset0` font, no `\f` selection in the body,
raw UTF-8 bytes for `café €100`.

Before: decoded with the default font's charset0 mapping (windows-1252):
`cafÃ© â‚¬100`, pixdiff 0.074% vs LibreOffice 26.8.
After: `café €100` (identical to LibreOffice), pixdiff 0.060%
(residual is font-rendering noise; LibreOffice margins also differ by ~18pt).

LibreOffice's model, probed with 15 variants: text uses the `\ansicpg`
codepage until an explicit `\f`/`\af` selection switches the encoding to the
selected font's charset (`\fcharset0` → windows-1252, `\fcharset204` →
cp1251, a `\cpg65001` font selected with `\f` → UTF-8); `\plain` does not
switch back; style fonts and `\deff` do not switch. A mislabelled file
(`\ansicpg1252` + raw UTF-8) stays `cafÃ©` in both converters: the label wins.

Fix: `Doc.charsetFor` returns the document codepage until `CharProps.fontSwitched`
(set by `\f` and by `\af` in loch/hich/dbch modes, kept by `\plain`);
`CodePages.wholeLength` gained a UTF-8 branch so long UTF-8 runs are not split
mid-sequence at the 64KiB pending-buffer boundary (30000×`é` probe: 30000/30000
recalled by both, no U+FFFD).
In-code test: `RtfPackageTest.documentCodePageDecodesUntilAFontIsSelected`
(fails on origin/main, passes after).

Regenerate: `java -jar cli/build/libs/stirling-office-convert-cli.jar input.rtf -o output.pdf`
vs `soffice --headless --convert-to pdf --outdir . input.rtf` (mine as `LO.pdf`).
Pixdiff: `mutool draw -r 72` renders, per-channel difference > 30.
