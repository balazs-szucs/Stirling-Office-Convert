input.xlsx holds the displayed strings as text; input.pdf is that sheet
rendered by LibreOffice (two-column ruled table). output.xlsx is this
converter's PDF-to-XLSX result for input.pdf.

Expect in output.xlsx column B:
  25:30:00                 -> elapsed time [hh]:mm:ss, value 1.0625 days
  100:30:00                -> elapsed time [hhh]:mm:ss, value ~4.1875 days
  Friday, January 5, 2024  -> date 2024-01-05, format dddd, mmmm d, yyyy
  Jan-24                   -> date 2024-01-01, format mmm-yy
  Monday, January 5, 2024  -> text (5 Jan 2024 was a Friday; a weekday
                              that disagrees with the date is not trusted)
  14:30                    -> time 14:30, format hh:mm
The weekday check compares against the weekday Excel would print for
the serial, which is a day early before 1 Mar 1900 (leap bug).
