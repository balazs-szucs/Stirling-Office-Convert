input.xlsx: A1=-777.5 and A2=888.5 with format 0.00;;@ (negatives
hidden), A3=0 with 0.00;-0.00;;@ (zeroes hidden), A4=999 and A5=-666
with the same format. output.pdf is this converter's XLSX-to-PDF
result.

Expect in output.pdf exactly three numbers:
  888.50
  999.00
  -666.00
The -777.5 and 0 cells are blank, as Excel and LibreOffice print
them. Before the fix an empty format section was treated as General
and the hidden values printed as 777.50 / 0.
