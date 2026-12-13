Synth glossary + subdocument DOCX (FD497)
==========================================

input.docx is a hand-built Word-shaped package (see make_fixture.py notes in
the FD497 report: [Content_Types].xml, _rels/.rels, word/document.xml and
its rels, word/styles.xml, word/glossary/document.xml and its rels and own
styles). It packs four traps into one file:

1. A proper glossary part. The package relationships name
   word/glossary/document.xml as the glossaryDocument (building blocks, text
   GLOSSARYWORD). The glossary keeps its own styles part redefining Normal at
   36pt red, reached from the glossary part's own relationships.
2. Hostile ordering in word/_rels/document.xml.rels: a styles relationship
   aimed at glossary/styles.xml is listed BEFORE the real styles
   relationship (word/styles.xml, Normal at 10pt).
3. A linked subdocument: <w:subDoc r:id="rIdSub"/> whose relationship is a
   proper external subDocument to \\server\share\sub.docx. Linked documents
   are never loaded.
4. A second <w:subDoc r:id="rIdMissing"/> with no relationship at all.

Expected conversion (output.pdf is that conversion, made by topdf itself):

- Body text BEFORE, MAINWORD, AFTER renders at 10pt: neither the glossary
  building blocks nor the glossary's 36pt Normal style restyle the document.
- GLOSSARYWORD does not appear.
- Both subdocuments are named in the conversion warnings: the typed link via
  the active-content scan ("Skipped active content: subdocuments (not
  loaded)") and the relationship-less one where it stands ("A subdocument
  was left out: linked documents are not loaded").

DocxGlossaryTest.theSynthGlossaryFixtureConvertsAsItsOutputPdfShows converts
input.docx and compares extracted text with output.pdf, and also asserts the
10pt size and both warnings. Companion in-memory tests in DocxGlossaryTest
cover the proper-glossary, glossary-only-style, glossary-as-main-part and
mistyped-subdocument variants.
