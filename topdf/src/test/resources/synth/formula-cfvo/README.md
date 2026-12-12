# formula-cfvo: XLSX→PDF fidelity fixture

Human-openable repro for conditional-format scales whose thresholds are
formulas (`<cfvo type="formula">`), as Excel writes them when a user picks
"Formula" for a data-bar or colour-scale endpoint (for example
`MIN($A$2:$A$6)`).

## Files

- `input.xlsx`: generated with openpyxl, then the `cfvo` elements edited to
  `type="formula"`: sheet `DataBar` has a data bar on A2:A6 with
  `MIN($A$2:$A$6)`/`MAX($A$2:$A$6)` endpoints over 0, 25, 50, 75, 100;
  sheet `ColorScale` has a three-colour scale on A2:A6 with
  `MIN`/`MEDIAN`/`MAX($A$2:$A$6)` over 0, 1, 2, 3, 100 (red F8696B,
  yellow FFEB84, green 63BE7B).
- `output.pdf`: Stirling Office Convert output after the fix.
- `LO.pdf`: LibreOffice 26.8 headless output from the same `input.xlsx`.

## Before / after (vs LibreOffice)

| Check | Before fix | After fix |
| --- | --- | --- |
| Data-bar blue pixels (72 dpi) | 0 (rule dropped) | 5200; widths match the numeric-threshold equivalent |
| Colour-scale cell colours | all white | red→yellow→green per cell, matching LO within 2/255 per channel |

Regression tests: `CfFormulaTest.aggregatesReadNumbersFromRangesAndCoerceDirectArguments`,
`CfFormulaTest.numericEntryReadsThresholdFormulas`,
`XlsxContentTest.formulaThresholdsDrawDataBarsAndColourScales`.
Discrimination (the XlsxContentTest on unpatched `origin/main`,
`--no-build-cache`): fails with a white pixel where the longest data bar
should be; passes with the fix.
