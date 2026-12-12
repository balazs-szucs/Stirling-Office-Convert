# Fraction and quarter number formats

`input.ods` holds six labelled cells: a fraction with
`number:min-integer-digits="0"` (2.5), the same at 0.5, a fraction with a
minimum of one integer digit (2.5), one with a minimum of two (2.5), a
short quarter and a long quarter, all for May 2024 / 2.5.

`LO.pdf` is LibreOffice's export and `output.pdf` is this converter's.
Calc shows a mixed fraction even when no integer digits are asked for
(`2 1/2`, not the improper `5/2`), pads the integer part to the requested
width (`02 1/2`), writes a short quarter as `Q2` and a long quarter in
words (`2nd quarter`). Before the fix the converter showed `5/2`, `2 1/2`
for the padded cell, a literal `q` and `Qq`.

Covered by `OdsTest.fractionsPaddedIntegersAndQuartersFollowCalc`.
