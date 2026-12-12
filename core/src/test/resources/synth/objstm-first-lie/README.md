# Object stream with a lying /First

`input.pdf` is a synthetic five-page document (generated in-code for the
corruption sweep, then packed with `qpdf --object-streams=generate`) whose
object stream dictionary declares `/First 00` instead of the true header
length. The catalog and page tree live inside that object stream, so a reader
that trusts /First loses the document root. MuPDF recovers the text; the
converter failed with "Missing root object specification in trailer".

The fix-derivation in `Salvage` resynchronises on the header bytes
themselves: the first member offset is 0, offsets never go backwards, and
the header ends where the first object body begins.

`expected.txt` is the text the fixed converter extracts from `input.pdf`
(TXT conversion).
