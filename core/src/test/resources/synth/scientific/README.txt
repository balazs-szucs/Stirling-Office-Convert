input.xlsx holds the displayed strings as text; input.pdf is that sheet
rendered by LibreOffice (two-column ruled table). output.xlsx is this
converter's PDF-to-XLSX result for input.pdf.

Expect in output.xlsx column B:
  1.23E+05 -> number 123000, format 0.00E+00 (displays 1.23E+05)
  1.23E-03 -> number 0.00123, format 0.00E+00
  -1.5E+02 -> number -150, format 0.0E+00
  1e5      -> text (identifier-shaped, no sign/exponent form)
  1.23E5   -> text (Excel prints General scientific with a signed
              two-digit exponent; without it the string stays text)
These are the shapes Excel and Calc actually print for General
scientific values. A comma decimal form (1,23E+05) is a number too
when the document's decimal mark is a comma.
