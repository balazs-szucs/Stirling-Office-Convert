input.xlsx was written by openpyxl, so its formula cells carry no
cached <v> at all: B1=A1+A2, B2=SUM(A1:A2), C1=B1*3, D1="ye"&"s-word",
D2=1/0, D3=TRUE(), A5=IF(A1>5,"bigword","smallword") with A1=7, A2=11.
output.pdf is this converter's XLSX-to-PDF result.

Expect in output.pdf: 18, 18, 54 (the chain through B1), yes-word,
#DIV/0!, TRUE and bigword - the values Calc calculates on load.
Before the fix every formula cell printed blank. A cached value,
when present, always wins and is never recalculated (covered by
FormulaWithoutCacheTest); formulas for other sheets, external
links or functions the evaluator does not have stay blank.
