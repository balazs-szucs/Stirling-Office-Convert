Synth fixture for PDF to DOCX part serialisation and relationship ids.

input.pdf: 12 pages generated in code by
DocxWriterPartsTest.writeSynthPdf (PDFBox, Standard14 fonts).
Page sizes cycle LETTER / A4 / landscape every 3 pages, so the
conversion emits several sections. Each page has a running header
line, a bold coloured heading, six body lines cycling fonts, sizes
and colours, two distinct small images, one shared logo image, one
distinct hyperlink annotation, and a page number.

output.docx: PdfToDocx.convert(input.pdf, Options.defaults()),
produced from this input.pdf with the code under test at the time
the fixture was added. The same bytes (apart from timestamps) are
produced by the build-once relationship index conversion.

Comparison rule (DocxWriterPartsTest.fixtureTrioOutputMatchesConversionOfFixtureInput):
convert input.pdf again and compare every zip part byte for byte,
in the same entry order, except docProps/core.xml, which carries
the conversion creation/modification timestamps, and zip entry
metadata (timestamps are already fixed by FixedTimeZip).
