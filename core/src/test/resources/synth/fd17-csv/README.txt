Synth trio for FD17 PDF-to-CSV fidelity (all files synthesized for this test; no corpus material).

input.pdf   One A4 page: a ruled Ref/Label/Amount table. Ref and Amount are page text. Every Label cell is an
            AcroForm text-field widget (/FT/Tx) whose stored value /V is set but whose widget has no /AP
            appearance stream, the state a filler that only writes /V produces. Label values:
            Alpha, One | Say "hi" | =1+2 | Hélène | Plain.
output.csv  Expected conversion with OfficeConvert.Format.CSV at default settings (BALANCED table filter):
            UTF-8, CRLF rows, RFC 4180 quoting (comma/quote cells quoted, quotes doubled),
            the formula-looking value kept inert with a leading apostrophe (=1+2 becomes '=1+2).
README.txt  This file.

Conversion is asserted byte-for-byte by CsvFormFieldsTest.synthTrioStoredFormConvertsToTheCommittedCsv.
Regenerate input.pdf with that test's STORED_ONLY builder (setValue, then remove the widget /AP entry);
PDFBox generates a fresh document ID and dates each time, so the binary differs per generation while the
converted CSV stays the same. To regenerate output.csv, convert the regenerated input.pdf to CSV.
