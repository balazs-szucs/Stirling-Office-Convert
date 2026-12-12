# pptx-autofit: normAutofit without a stored fontScale must shrink to fit

- `input.pptx`: one text box (4 x 1.2 in) holding 28 pt text set to
  "shrink text to fit shape" (`<a:normAutofit/>` with no `fontScale`
  attribute, as generators write it).
- LibreOffice 26.8 expected behaviour: text shrinks (~18 pt, 3 lines) and
  stays inside the box.
- On `origin/main` only a *stored* `fontScale` was honoured, so the text
  rendered at 28 pt over 6 lines, overflowing the box.
- `fixed-output.pdf`: after dynamic shrink-to-fit (largest whole-point
  scale whose layout fits the box height), all text stays inside the box.
