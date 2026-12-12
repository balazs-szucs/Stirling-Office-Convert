Synth fixture for PDF->DOCX reading order (fd83).

input.pdf: one Letter page, full-width title (TT00), a two-column block of
two lines per column (LL01 LL02 | RR01 RR02), and a full-width closing line
(CC00). Lines are painted bottom-up, right column first, title/closer last.

output.docx: converting input.pdf must read in logical order
TT00 LL01 LL02 RR01 RR02 CC00 (column by column). Before the fd83 fix the
two-line columns had no detected gutter and read row-by-row
(LL01 RR01 LL02 RR02).

Representative only: PdfToDocxReadingOrderTest generates this plus the
three-column and boxed-sidebar variants in-test. The broader probe set
(17 layouts: short/long columns, bands, sidebars, footnotes, margin notes,
floating box) is documented in the fd83 report; origin/main and the SOC
collect snapshot agree on all of them except the four two-row cases this
fix addresses.
