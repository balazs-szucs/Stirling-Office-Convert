Synthetic docx for customXml range markup (FD534).

input.docx carries, in the body:
- a w:customXml block tag around a paragraph (CXBLOCKP) and around bare runs (CXBLOCKRUNS)
- a w:customXmlIns wrapper around a paragraph (CXINSBLOCKP)
- a customXmlInsRangeStart/End pair around a paragraph (CXINSRANGEBLOCK)
- a moveFromRangeStart/End pair around a paragraph (MOVEDAWAYBLOCK, must not print) and the
  matching moveToRangeStart/End pair (MOVEDHEREBLOCK, prints once)
- one paragraph mixing a w:customXml run range (CXINLINE), a w:customXmlIns run range
  (CXINSINLINE), a hidden moveFromRange portion (MOVEDAWAYINLINE, must not print) and a
  customXmlMoveToRange portion (MOVEDHEREINLINE)
- nested w:customXml around w:customXml around a paragraph (CXNESTP)
- a table cell whose runs sit in a w:customXml (CELLCXRUNS), a row wrapped in
  w:customXmlIns (ROWCXINS), and a cell paragraph with an inline w:customXml (CELLINLINE)

The header carries a w:customXml paragraph (HDRCXP) and bare runs in a w:customXml
(HDRCXRUNS); the footer carries a w:customXml paragraph (FTRCXP).

output.pdf is input.docx converted by this converter. DocxCustomXmlRangesTest checks that
every shown token appears once in a fresh conversion and in output.pdf, and that the two
MOVEDAWAY tokens appear in neither.
