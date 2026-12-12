# Page counter styles in @page margin boxes

Synthetic fixture for `fix/chr03-pageboxes`.

- `input.html`, @page margin boxes using styled page counters:
  `counter(page, decimal-leading-zero)`, `counter(pages, lower-alpha)`,
  `counter(page, lower-roman)` and `counter(pages, upper-roman)`.
- `fixed-output.pdf`, conversion of the input by the fixed code
  (`OfficeToPdf.convert`, headless). 10 pages; page 1 header reads
  `Z 01 A j`, footer `R i of X`; last page `Z 10 A j` / `R x of X`.

Before the fix every counter rendered in plain decimal (`Z 1 A 10`,
`R 1 of 10`) on every page. Chrome 131+ renders the styles as written
(verified against Chrome 158 headless print-to-PDF).

Covered by `MarginBoxesTest.pageCounterStylesAreHonouredInMarginBoxes`
and the styled-counter assertions in `MarginBoxesTest.contentReadsStringsAndCounters`.
