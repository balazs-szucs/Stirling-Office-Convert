# chart-autotitle: autoTitleDeleted=0 titles a one-series chart with the series name

- `input.pptx`: one-series column chart, no `<c:title>`, `<c:autoTitleDeleted val="0"/>`,
  series name "Series1" (as python-pptx and other generators write it).
- LibreOffice 26.8 expected behaviour: "Series1" shows as the centred chart title.
  With `val="1"`, with the element absent, or with two series, LO shows no title
  (verified against LO for all four cases).
- On `origin/main` a missing `<c:title>` meant no title in every case.
- `fixed-output.pdf`: after the fix, "Series1" is the chart title.
