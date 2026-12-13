TOC field in DOCX to PDF: cached result is rendered verbatim

input.docx is a synthetic Word document. Its table of contents is a complex
TOC field (begin, instrText "TOC \o "1-2" \h \z \u", separate, result, end)
whose result spans three paragraphs styled TOC1/TOC2. Each entry is a
hyperlink to a heading bookmark holding the heading text, a tab to a
right-aligned dot-leader tab stop, and a PAGEREF field. The cached PAGEREF
numbers are deliberately stale: 99, 77 and 42. The headings themselves
("Alpha Chapter", "Beta Section", "Gamma Chapter") sit on pages 1, 2 and 3
behind page breaks, so a field update would show 1, 2, 3 instead.

Expected behaviour (this converter, and the LibreOffice oracle checked
headless): the cached result is rendered exactly as stored, stale numbers
included, with dot leaders filling the tab and the numbers right-aligned at
the tab stop. The hyperlink entries keep their Hyperlink character style
(colour and underline) and carry internal links to the heading pages. Field
instruction text is never shown. There is no field update engine, by design:
recomputing TOC page numbers would need a second layout pass after
pagination (iterating, since the entries paginate too), while Word refreshes
the field on open and other non-updating readers show the last-saved result.
A TOC field with no cached result shows no entries.

output.pdf is the converter output for input.docx (CLI conversion). The same
behaviour is locked in by DocxTocFieldTest, which also covers a fldSimple
TOC, an SDT-wrapped TOC (the form Word's Table of Contents gallery inserts),
HYPERLINK-field entries, fldSimple PAGEREF entries, and field characters
packed into single runs.
