# Tables with no header row and with two header rows

`input.pdf` (open it) contains two ruled tables:

1. "Data table without a header row": four plain data rows, no bold or
   shaded header row.
2. "Labelled table with two header rows": two bold header rows
   (`Region`/`Sales`, then `Code`/`Amount`) over four data rows.

Expected `output.md` structure (GitHub-flavoured tables):

- Table 1: an empty header row (`|   |   |`), the `| --- | --- |`
  separator, then all four data rows as body rows. No data row is
  promoted to header.
- Table 2: one merged header row
  `| Region<br>Code | Sales<br>Amount |`, the separator, then the four
  data rows. GitHub tables have exactly one header row, so the two
  source header rows are joined with `<br>` per column.

Before this fix both tables were written with the first row as header:
table 1's first data row became the header, and table 2's second header
row became a bold body row.
