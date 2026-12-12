# Variable-font subset guard (Stirling-Office-Convert, optimize)

Human fixture for the `Sfnt.subset` variable-font refusal.

## Scenario

`Sfnt.subset` hollows the `glyf` table down to used glyphs and keeps only
RENDERING + LOOKUP (`cmap`, `OS/2`) tables. For a variable font that silently
drops `fvar`/`gvar`/`HVAR` while the default-outline comparison still passes -
the embedded program is frozen at its default axes and no error is raised.
fonttools/pyftsubset discussions show the same class of loss around
instancing data that is not pinned explicitly.

## Files

- `input.pdf` - Liberation Sans with spliced (synthetic) `fvar` (20 B),
  `gvar` (8 B) and `HVAR` (16 B) tables, checksums recomputed, text set in it.
- `output/output.pdf` - `PdfOptimizer.optimize(input.pdf)` result.
- `output/optimization.txt` - embedded program table list before/after:
  identical (`fvar`, `gvar`, `HVAR` present, same byte length). The optimizer
  leaves the variable program alone instead of hollowing it.

## Try it

Open both PDFs - identical rendering. Extract the FontFile2 stream from
`output/output.pdf` and list its sfnt directory: variation tables survive.
On the pre-fix code the same optimization replaced the program with a static
hollowed subset missing those tables.

Regression coverage: `SfntTest.aSubsetRefusesVariableFontsButTidyKeepsTheirVariationTables`
(subset refuses, tidy keeps tables, static control still subsets).
