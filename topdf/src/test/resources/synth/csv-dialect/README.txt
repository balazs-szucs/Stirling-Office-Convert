CSV input dialect: semicolon delimiter, double-quote quoting, UTF-8 BOM, decimal commas.

input.csv is synthetic. It deliberately combines the traits that defeat a
comma-only reader keyed to the .csv extension:

- a UTF-8 byte order mark (EF BB BF) before the first field, which must not
  appear in the first cell;
- semicolons as the delimiter, including one inside a double-quoted field
  ("alpha;beta"), which must stay a single cell;
- decimal commas in the price column (1,50 / 2,75 / 3,25), which are data,
  not delimiters, and must reach the sheet unchanged;
- a header row (name;city;price) kept as the first table row, like every
  other row: nothing is consumed as a header or repeated.

Expected table (3 columns, 4 rows):

  name  | city     | price
  alpha;beta | café | 1,50
  gamma | München  | 2,75
  delta | Oslo     | 3,25

output.pdf is this converter's rendering of input.csv through the normal
.csv path (no delimiter is specified by the caller), generated with the
project CLI. CsvDialectTest converts input.csv again and asserts that both
renderings carry every cell above.
