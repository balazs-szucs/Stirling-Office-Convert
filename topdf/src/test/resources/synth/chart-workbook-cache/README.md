# chart-workbook-cache - chart with empty caches, data only in its embedded workbook

Human-openable fixture for `fix/exp-pptx-chart-workbook`.

- `input.pptx` - 2-slide deck with clustered column charts (python-pptx).
  Slide 1's chart carries normal cached values. Slide 2's chart has the same
  embedded workbook (`ppt/embeddings/Microsoft_Excel_Worksheet2.xlsx`, series
  values 30 and 5, categories CatGamma/CatDelta) but its chart caches
  (`c:numCache`/`c:strCache` points) were emptied, as some producers save them.
- `output.pdf` - produced by Stirling Office Convert (`office-convert input.pptx -o output.pdf`).

Expected in `output.pdf`: page 1 as before; page 2 now draws the bars at the
workbook scale (axis to 35, categories CatGamma/CatDelta) instead of the
empty-cache fallback axis (0 to 1.2, no categories). Only stored cell values
are read - formulas are never evaluated and no external target is followed.
