FD491 synth trio: PDF/A associated files (catalog/page AF + EF with AFRelationship)
====================================================================================

input.pdf
  An A3-ish PDF (the Samples "s21_tagged" page) carrying one associated file:
  - catalog /AF [filespec] and page /AF [filespec] (same filespec object)
  - /Names -> /EmbeddedFiles name tree entry "source.pdf" -> same filespec
  - filespec /AFRelationship /Source, /EF << /F stream /UF stream >>
    where the embedded stream is a PDF/A-3b file produced by converting the
    same plain page with this converter (--pdfa 3b)
  Generated with PDFBox via the project's own Samples/PdfToPdfA test tooling
  (temporary generator test, since removed; regeneration steps are exactly
  the ones summarized above).

output.pdf
  Control conversion: input.pdf converted with --pdfa 3b by this converter.
  At PDF/A-3b the associated file is eligible, so the catalog/page AF entries,
  the AFRelationship (/Source) and the EF payload must all survive unchanged
  (payload bytes identical to input.pdf's embedded stream).

Expected behaviour checked by AssociatedFilesAfTest
  - --pdfa 3b: AF/EF/AFRelationship preserved (veraPDF compliant).
  - --pdfa 4:  a PDF/A-3 payload is not a verified PDF/A-4 attachment, so the
    embedded file is dropped with a named warning ("embedded file" /
    "associated file reference (AF)"), the name tree is emptied, and no AF
    array may keep pointing at the emptied filespec (veraPDF compliant).
    Before the FD491 fix, --pdfa 4 removed /EF but left the catalog and page
    /AF arrays referencing the now-empty filespec.
  - A filespec whose embedded stream is a verified PDF/A-4 file is kept at
    --pdfa 4 together with its catalog/page AF and AFRelationship /Source.
