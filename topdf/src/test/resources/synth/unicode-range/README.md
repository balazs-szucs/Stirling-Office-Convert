# unicode-range: out-of-range `\uN` and lone surrogates vanished

Input: `A\u128512?B \u70000?C \u-99999?D \u-10179?E \u8364?F`
(out-of-range values, a lone high surrogate, and a normal `€` control).

Before: `AB C D E €F`, pixdiff 0.095%: out-of-range values truncated to
private-use chars and lone surrogates leaked into the text stream, both
rendering as blank glyphs that `pdftotext` drops.
After: `A?B ?C ?D ?E €F`, pixdiff 0.104% (unchanged within the ~0.1%
single-line font-rendering noise floor; the win is text recall).
LibreOffice 26.8: `A?B ?C ?D �E €F`: identical except the lone-surrogate
position, where its PDF shows U+FFFD while its own DOCX export writes `?`
(ours follows the DOCX/`?` form, which also keeps a visible glyph in our
PDF renderer, where U+FFFD has no glyph in the substituted font).

Boundary probes vs LibreOffice: `\u40000` and `\u32768` (unsigned BMP) and
valid surrogate pairs (signed and unsigned forms) decode normally;
`\u-32769`, `\u-40000`, `\u65537`, `\u70000`, `\u128512` → `?`;
lone low surrogates → `?`. Accepted range is [-32768, 65535].

Fix: `RtfReader.unicode` substitutes `?` outside that range, buffers a high
surrogate until the next token (`?` if unpaired, pair if followed by a low
surrogate), with byte-flush ordering preserved. `\u` in `\leveltext` keeps
its existing handling.
In-code test: `RtfPackageTest.outOfRangeAndLoneSurrogateUnicodeEscapesAreReplaced`
(fails on origin/main, passes after).

Regenerate: `java -jar cli/build/libs/stirling-office-convert-cli.jar input.rtf -o output.pdf`
vs `soffice --headless --convert-to pdf --outdir . input.rtf` (mine as `LO.pdf`).
Pixdiff: `mutool draw -r 72` renders, per-channel difference > 30.
