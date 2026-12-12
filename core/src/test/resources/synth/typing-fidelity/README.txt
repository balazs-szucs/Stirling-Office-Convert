Typing fidelity torture: open input.pdf, then output.xlsx (converted with the fix).
Check the values below in a spreadsheet app: n = number, d = date, s = text.
[n] cells must be real values you can sum/format, not text that merely looks right.

Page 1 (US ledger: merged super-header rows 4, merged totals label row 10)
  A4:B4 merged s "Item and quantity" (centered); C4:D4 merged s "Money"; E4 s "When"
  B6 n 1250 fmt #,##0        C6 n 12.5 fmt "$"0.00        D6 n 15625 fmt "$"#,##0.00
  E6 d 2024-01-05 fmt dd mmm yyyy (centered)
  A7 s "Gadgets, large" + newline + "(bulk pack)" in ONE cell (multi-line cell)
  B7 n 980 fmt General       D7 n 9604                    E7 d 2024-02-11 yyyy-mm-dd
  B8 n -35 fmt 0;(0)         D8 n -343 fmt "$"0.00;("$"0.00)   E8 d 2024-12-25 dd/mm/yyyy
  A10:B10 merged s "Total" (right-aligned)   D10 n 27386 fmt "$"#,##0.00   C10 s "-"

Page 2 (European ledger in the SAME document after a US table: the regressions fixed here)
  B4 n 1250 (source "1.250": thousands, NOT 1.25)   B6 n 1431 (source "1.431")
  C4 n 1234.56 fmt #,##0.00" €"   C7 n -1250 (source "1.250,00- €", trailing minus)
  D4 n 0.125 fmt 0.0%             D5 n -0.03 fmt 0.0%;(0.0%)
  E4 d 2024-01-05 fmt dd.mm.yyyy  C8 (Total row) n 23102.84

Page 3 (misc formats)
  B4 n 1000 fmt "USD"#,##0.00 (source "USD1,000.00", no space after the code)
  B6 n 750.25 fmt "USD"0.00    C4 n 1234.5 fmt "CHF "#,##0.00 (source CHF 1'234.50)
  B5 n 2500 fmt "$ "#,##0.00 (source "$ 2,500.00")   B7 n -100  D4 n 1234567 (source "1 234 567")
  E4 d 2024-01-05 displayed "5th Jan 2024"    E5 d 2024-01-31 displayed "31st Jan 2024"
  E6 d 2024-02-02 displayed "2nd Feb 2024"    E7 d 2024-03-23 displayed "23rd Mar 2024"
  E8 d 2024-01-05 displayed "Jan 5, 2024" (already worked before the fix)

Before the fix (openpyxl census, 32 checks): 24/32 = 75.0%.
Failing were B4/B6 on Page 2 (read as 1.25 / 1.431), B4/B6 on Page 3 (left as text),
and the four ordinal dates E4:E7 on Page 3 (left as text). After the fix: 32/32.
