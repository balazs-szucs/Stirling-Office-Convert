Synthetic PDF-to-RTF fixture for the RTF writer font/colour/style tables.

input.pdf (6 pages, generated with PDFBox standard 14 fonts and a fixed
creation date): 108 lines cycling through 14 fonts (Helvetica, Times and
Courier families in four styles each, plus Symbol with Greek letters and
ZapfDingbats), 14 text colours, four sizes, and a filled band behind
every third line. Extraction canonicalises the families to Arial, Times
New Roman and Courier New (bold and italic stay run flags) and the Greek
lines take the Segoe UI Symbol fallback slot.
output.rtf is PdfToRtf.convert(input.pdf, Options.defaults()) from the
current code. It contains 4 font entries and 13 colour entries (black text is the default colour and
is omitted from the table), and 108 character-property
groups of the form {\rtlch...#\ltrch...#...} for text runs.

Font and colour indices in output.rtf are first-seen order and must stay
stable when the writer reuses built property strings: reconverting
input.pdf must reproduce output.rtf exactly except for the creation
minute in the {\info ... \creatim ...} group. The in-code test
RtfFontTablesTest pins the same contract on a document built through the
DocSink API with 24 body fonts, a table-only font and a stylesheet-only font.
