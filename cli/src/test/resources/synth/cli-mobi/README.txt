Synthetic CLI MOBI fixture (generated content, no real book material).

input.pdf   A one-page PDF made with PDFBox (Liberation Sans from the
            PDFBox jar): the heading "FD445 CLI MOBI", the lines "Hello
            from the synthetic CLI MOBI book.", "This MOBI file was
            written by the office-convert CLI." and "Second synthetic
            paragraph for the round trip.", titled "FD445 CLI MOBI Book".
output.mobi The CLI's own output from input.pdf:
              office-convert input.pdf -o output.mobi --format mobi
            It is a KF8 book in a BOOKMOBI Palm database, the same bytes
            the CLI writes for a .azw3 name; only the name differs.

MainTest.cliMobiTrioMatchesWhatTheCliWrites converts input.pdf again
through the CLI and requires every PDB record to be byte-identical to
output.mobi (the PDB header timestamps outside the records may differ
between runs), checks the BOOKMOBI type at offset 60, and converts the
MOBI back to PDF with the CLI, requiring the heading and the first
body line in the extracted text. MainTest.pdfConvertsToMobiByFormatAnd
ByNameAndReadsBack covers the same route for a PDF built in the test.

There is no EPUB-to-MOBI route to fixture here: SOC reads an EPUB to
PDF (topdf) and writes PDF to MOBI/AZW3 (core), and the CLI refuses an
EPUB input with a non-PDF output (see MainTest.epubInputHasNoRouteToMobi).
