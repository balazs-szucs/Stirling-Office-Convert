# variable-hidden-fields - variable-set values and hidden text print

`input.odt`: hand-built ODT with `text:variable-set` (float and boolean),
`text:variable-get` (display value/none), `text:sequence`, `text:hidden-text`
and `text:conditional-text`.

- `lo.pdf`: LibreOffice 26.8 - prints `SET[42]`, `HID=[HIDWORD]`, hidden text
  and conditional text contents regardless of their conditions.
- `output.pdf`: this converter - text now identical to LO.

Before the fix `variable-set` and `hidden-text` were dropped (`SET[]`,
`HID=[]`); pixdiff 0.52%. After: text exact, pixdiff 0.27% (0.34% on the
boolean/hidden variants probe). Boolean variable-sets format as `1`/`0`,
matching LO. Note LO also prints `hidden-paragraph` differently (it hides
it) - that element stays suppressed, verified by probe.

Fix: `TextRuns` renders `variable-set` (boolean special-case) and
`hidden-text` children. Test: `OdtTest.variableSetsAndHiddenTextPrintTheirText`.
