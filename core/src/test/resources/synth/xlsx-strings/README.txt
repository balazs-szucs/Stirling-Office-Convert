Synth fixture: XLSX shared strings on a ruled PDF table (repetitive + unique + empty cells)

input.pdf   One ruled A4 page, 6 columns x 35 rows (bold header + 34 data rows),
            generated in code with PDFBox (Helvetica 10, full grid lines).
            Data rows i = 1..34:
              Region  rotates North, South, East, West                (repetitive)
              Status  rotates Open, Closed, Pending                   (repetitive)
              Ref     INV-0001 .. INV-0034                            (unique control)
              Qty     7*i                                             (typed number)
              Price   $(100+i).50                                     (typed number)
              Note    Alpha (odd i) / Beta (even i), empty when i % 3 == 0
input.pdf converts with PdfToXlsx defaults (PAGE mode) to output.xlsx.

output.xlsx (SOC output of input.pdf; sheet1 + xl/sharedStrings.xml verified)
  210 cells in 35 rows. xl/sharedStrings.xml: count=131, uniqueCount=49.
  First-seen entry order (index: text):
    0 Region    1 Status    2 Ref       3 Qty       4 Price     5 Note
    6 North     7 Open      8 INV-0001  9 Alpha
   10 South    11 Closed  12 INV-0002 13 Beta
   14 East     15 Pending  16 INV-0003
   17 West     18 INV-0004  19 INV-0005  20 INV-0006 ... 48 INV-0034
  (INV-n strings are unique per row, so they take the next free index in
   row-major first-seen order, interleaved with the pool repeats.)
  Spot checks (ref -> shared-string index / value):
    A1=0 B1=1 C1=2 D1=3 E1=4 F1=5     header, bold
    A2=6 B2=7 C2=8 D2 number 7  E2 number 101.5  F2=9
    A3=10 B3=11 C3=12 F3=13
    F4 empty (i=3, Note blank) - self-closing cell, no shared-string entry
    F5=13 (Beta again), A35=10 B35=7 C35=48 D35 number 238 E35 number 134.5 F35=13

Unit coverage for the same semantics at writer level (no wall-clock asserts):
core/src/test/java/stirling/software/officeconvert/xlsx/XlsxSharedStringsTest.java
(repetitive grid, unique control, empty cells, rich script-mark repeats,
escape-like/control text, >32767-char truncation vs raw-text styling).
