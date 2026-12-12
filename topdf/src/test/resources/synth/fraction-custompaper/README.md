# fraction-custompaper: XLSX→PDF fidelity fixture

Human-openable repro for two XLSX→PDF defects found by LibreOffice-oracle probing:

1. **Fractions with a zero numerator placeholder** (`0/??`, `0/8`): the displayed
   value stranded its placeholders (`1/??`, `0/??`) instead of showing the
   improper fraction Excel/LibreOffice show (`1/2`, `3/2`, `4/8`, …).
2. **Explicit custom paper size without an orientation element**
   (`paperWidth="15cm" paperHeight="10cm"`): the page was forced portrait
   (283×425 pt) instead of keeping the stated 15×10 cm landscape page
   (425×283 pt).

## Files

- `input.xlsx`: POI-built workbook: sheet `Fractions` (10 format cases,
  including `# ?/?` and `# ?/8` controls that were already correct) and sheet
  `CustomPaper` (15 cm × 10 cm, no `orientation` attribute).
- `output.pdf`: Stirling Office Convert output after the fix.
- `LO.pdf`: LibreOffice 26.8 headless output
  (`soffice --headless --convert-to pdf`) from the same `input.xlsx`.

## Before / after (vs LibreOffice)

| Check | Before fix | After fix |
| --- | --- | --- |
| `0.5` in `0/??` | `1/??` | `1/2` |
| `2/3` in `0/??` | `1/??` | `2/3` |
| `1.5` in `0/??` | `2/??` | `3/2` |
| `0.5` in `0/8` | `1/8` | `4/8` |
| CustomPaper page size | 283.5×425.2 pt (portrait, swapped) | 425.2×283.5 pt (matches LO) |
| CustomPaper page pixdiff vs LO (100 dpi, >16/255) | size mismatch (394×591 vs 591×394 px) | 0.271 % pixels differ |
| Fixture page 1 pixdiff vs LO | - | 1.106 % |

Regression tests: `ExcelFormatTest.fractionsWithAZeroNumeratorAreImproperFractionsOfTheWholeValue`,
`XlsxRendererTest.fractionsWithAZeroNumeratorDoNotStrandTheirPlaceholders`,
`XlsxRendererTest.explicitCustomPaperKeepsItsOwnOrientation`.
Discrimination (same tests on unpatched `origin/main`, `--no-build-cache`):
all three fail pre-fix, pass post-fix.
