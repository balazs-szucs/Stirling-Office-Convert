input.xlsx holds the displayed strings as text; input.pdf is that sheet
rendered by LibreOffice (two-column ruled table). output.xlsx is this
converter's PDF-to-XLSX result for input.pdf.

Expect in output.xlsx column B (all dates, yyyy-mm-dd format):
  1900-01-01 -> 1900-01-01 (serial 1)
  1900-01-05 -> 1900-01-05 (serial 5)
  1900-02-28 -> 1900-02-28 (serial 59)
  1900-03-01 -> 1900-03-01 (serial 61)
  1899-12-31 -> text (Excel has no such date in the 1900 system)
  1900-02-29 -> text (no such calendar date; serial 60 is Excel's
  phantom leap day and cannot be typed as a date)
Excel serials before 1 Mar 1900 sit one below the day count from
30 Dec 1899 because of the invented 29 Feb 1900; from serial 61 on
the counts coincide. LibreOffice reads Jan/Feb 1900 serials one day
earlier than Excel; this converter follows Excel.
