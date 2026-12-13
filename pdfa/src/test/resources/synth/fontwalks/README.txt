Synthetic many-page / many-font PDF for the shared page and font enumeration snapshot.

input.pdf: 12 pages. Every page has its own resources dictionary naming the same eight
Standard 14 font dictionaries (F1..F8: Helvetica, Times-Roman, Courier, Helvetica-Bold,
Times-Bold, Courier-Bold, Helvetica-Oblique, Times-Italic) and two text lines
("Page N fd153" in F1, "Second font line" in F5). The document ID is the fixed string
"fd153-fontwalks-input" in both trailer entries and the info dates are fixed, so the
input bytes are stable. Built in code by FontWalksTest.manyPages.

pdfa.pdf: input.pdf converted to PDF/A-2b with PdfToPdfA (Options.defaults().level(A2B)).
It is veraPDF-clean at 2b. Font substitution replaces the unembedded Standard 14 fonts
with embedded stand-ins, so the output font programs differ from the input by design.

Bytes are not compared: the converter always writes the current time as the modification
date (Metadata), so two conversions of the same input differ in the date strings even
when nothing else changes. FontWalksTest instead compares page count, extracted text and
the set of BaseFont names between a fresh conversion of input.pdf and pdfa.pdf, and
asserts veraPDF compliance for both.
