Synthetic DOCX style-interning fixture.
input.pdf: 2 pages, 30 lines; each line repeats the same five run styles
(Helvetica, Helvetica-Bold red, Times-Italic blue, Courier green,
Helvetica-Oblique purple) with a changing sequence number.
output.docx: PdfToDocx conversion of input.pdf with default options.
The converting test asserts word/document.xml and word/styles.xml are
byte-identical between a fresh conversion and output.docx, and that
styles.xml defines each style id once.
