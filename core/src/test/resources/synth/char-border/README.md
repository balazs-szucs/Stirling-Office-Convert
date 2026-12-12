# Boxed runs lost their border

`input.pdf`: LibreOffice render of the DOCX form of a model probe
document (same probe as `../double-border/`): paragraph shading, run
highlight, a boxed bold run ("red border"), double/single ruled
headings, double-bordered table cells. Sink-level fixture: the PDF
extractor renders most word boxes as shapes; `RunStyle.border` is
populated from glyph box detection (`boxRgb`) in other paths.

`output.rtf`: the same model document through `RtfWriter` after the fix.
`lo.pdf`: LibreOffice render of `output.rtf`.

## Before / after

| Metric | Before | After |
|---|---|---|
| RTF census `chbrdr[tlbr]` | 0 | 4 (one per side) |
| Page pixel-diff (whole probe page, LO oracle) | 0.96% | 0.64% |

Before: `RunStyle.border` was dropped silently (DOCX keeps it as
`w:bdr`). After: `\chbrdrt/l/b/r\brdrs\brdrw10\brsp20\brdrcfN` at the
DOCX-equivalent 0.5pt width. LibreOffice's RTF importer ignores
character borders, so its render is unchanged for this feature alone;
Word-honouring readers now box the run. The page diff above also
includes the double-border fix in the same probe.

In-code test: `RtfWriterTest.runBorderBecomesCharacterBorder`.
