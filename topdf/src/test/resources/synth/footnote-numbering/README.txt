input.docx: two sections (nextPage break). settings.xml and both sectPr carry
<w:footnotePr><w:numRestart w:val="eachSection"/></w:footnotePr>.
Each section body paragraph has one footnoteReference; the footnote texts in
footnotes.xml carry NO <w:footnoteRef/> marker run (only a FootnoteText style).

Expected (Word / LibreOffice, LO.pdf):
- page 1 body ref "1", footnote area "1FOOTNOTEALPHA NOTE TEXT"
- page 2 body ref restarts at "1" (eachSection), footnote area "1FOOTNOTEBETA NOTE TEXT"

output.pdf is this converter's output after the fix and matches LO.pdf textually
(pixdiff at 72dpi 0.43%, both pages). Before the fix the converter showed ref "2"
on page 2 and no number at all in the footnote area.
