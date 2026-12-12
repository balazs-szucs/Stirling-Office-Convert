glued-header.pdf draws "Hello PDF-world!" on one page. Open it: a repairing
reader (MuPDF, poppler, Acrobat) shows the page, and glued-header.txt is the
extracted text. The page object header is glued to the previous endobj
("endobj2 0 obj", as Microsoft Print To PDF writes); its cross-reference
entry is correct.

When other damage forces the converter's repair scan to rebuild the
cross-reference data (see DamagedPdfLoadingTest, which also breaks the
trailer root), the scan now finds the glued object instead of dropping the
page.
