# xref-size-lie

Minimal PDF 1.5 whose catalog, page tree, page and font dictionaries live in an
object stream (object 6) reached only through the cross-reference stream
(object 7). The xref stream dictionary carries no `/Index`, so readers default
the covered object range to `[0 /Size]`.

- `input-xref-size-0.pdf`: `/Size 0`: undercounts the 8 entries actually present.
  MuPDF repairs and extracts `HelloXrefSize`; before the fix PDFBox parsed zero
  xref-stream entries, `PdfFiles.openUnrepaired` failed with
  "Missing root object specification in trailer", and larger hybrid files
  (Word-produced, plain xref + `/XRefStm`) silently lost their compressed
  objects (fonts/ToUnicode), yielding empty TXT output.
- `input-xref-size-correct.pdf`: `/Size 8` control: reads strictly either way.
- `expected.txt`: `mutool draw -F txt` (pages 1-3) and converter TXT output.

Regenerate: same construction as `xrefStreamPdf(int)` in DamagedPdfLoadingTest
(objects 1-4 in ObjStm 6, content 5, xref stream 7, `/W [1 4 2]`, FlateDecode).
