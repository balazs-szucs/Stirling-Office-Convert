Volatile spreadsheet functions (NOW, TODAY, RAND, RANDBETWEEN, OFFSET, INDIRECT) in an XLSX worksheet.

input.xlsx stores an intentionally absurd cached result (<v>) beside each volatile formula, different from
anything recalculating the formula today would produce (today's date, a fresh random number, or the 7 in B12
that OFFSET and INDIRECT point at). Converting with Stirling Office Convert does not evaluate formulas, so
output.pdf shows the stored values exactly as saved, on every conversion, and reports once per sheet:
"Sheet Volatile contains volatile formulas (NOW, TODAY, RAND, RANDBETWEEN, OFFSET, INDIRECT); their stored
values are shown and were not recalculated". A recalculating converter would instead print today's date, a
new random RAND/RANDBETWEEN, and 7 for the OFFSET and INDIRECT rows.

Rows 9 and 10 are controls: SUM(1,1) is a plain formula and "NOW()" in row 10 is literal text, not a call;
neither needs the warning (the stored values are still what is shown, as for every formula cell).
