Synthetic SECTIONPAGES probe for PDF to DOCX conversion.

input.pdf: six pages with ordinary body text. Every page carries the same
footer line, P <page> of 6 S <section>. The page number runs 1 to 6, the
total page count is 6 on every page, and the section page count is 2 on
pages 1-2 and 4 on pages 3-6.

output.docx: input.pdf converted with the defaults of PdfToDocx. Its
footer part (word/footer1.xml) must carry three fields with the sampled
cached results: PAGE showing 2, NUMPAGES showing 6, and SECTIONPAGES
showing 2. Before the fix the section count stayed plain text, the field
kind was lost, and the cached result of every field was reset to 1.

Regenerate by converting input.pdf with PdfToDocx defaults and replacing
output.docx, then run SectionPagesTest.
