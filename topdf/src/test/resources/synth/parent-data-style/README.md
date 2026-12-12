# A parent cell style's number format is not inherited

`input.ods` has four rows, each holding 0.5 under a different cell style:
`PAR` (carries the percent data style itself), `CHI` (child of `PAR`, adds
only a yellow background), `GCHI` (grandchild of `CHI`), and `DIR` (child
of `PAR` that repeats the data style on itself).

`LO.pdf` is LibreOffice's export and `output.pdf` is this converter's:
`PAR` and `DIR` show `0.5%`, `CHI` and `GCHI` show plain `0.5`. Calc takes
the number format from the cell style itself, not from its parent.
Before the fix all four showed `0.5%`.

Covered by `OdsTest.aParentStylesNumberFormatIsNotInherited`.
