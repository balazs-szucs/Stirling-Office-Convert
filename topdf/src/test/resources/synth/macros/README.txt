FD477: macro-enabled Office formats must never execute macros.

input.docm is a hand-built Word package (a POI-generated .docx edited as a zip):
its main part is declared application/vnd.ms-word.document.macroEnabled.main+xml,
word/vbaProject.bin is an 8-byte OLE header followed by the marker text
FD477-MACRO-STUB-NEVER-RENDERED, the part is declared
application/vnd.ms-office.vbaProject, and word/document.xml.rels carries a
vbaProject relationship to it. The document body is:

  FD477 macro document
  The VBA project in this package is a stub and must never run.

Expected conversion (output.pdf, and MacroFormatsTest):

- the body text converts as an ordinary document;
- the VBA stub never runs and none of it reaches the PDF;
- the result carries exactly one warning:
  "Skipped active content: macros (not run)"
  (ActiveContent.MACRO_WARNING), whether the macro project is found by its
  relationship, by its content type, or by its part name.

The same holds for .dotm, .xlsm and .pptm, and for the binary workbook
(.xlsb) and Visio (.vsdm) packages this converter rewrites before drawing:
their macro projects are dropped by the rewrite, so the rewrite itself now
names the dropped macros. Templates without a macro project (.dotx, .xltx,
.potx) convert as documents with no macro warning.
