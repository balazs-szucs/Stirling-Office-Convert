DOCX dynamic fields: PAGE, NUMPAGES, SECTIONPAGES evaluated at emit time.

input.docx is synthetic. Every field carries the stale cached result 99 (or, for the
NOSEP and NORES variants, no result at all); none of those values may appear.

Section 1 (pages 1-2): pgNumType lowerRoman, start 3. PAGE shows iii, iv.
Section 2 (pages 3-5): pgNumType upperRoman, start 7. PAGE shows VII, VIII, IX.
NUMPAGES is 5 on every page. SECTIONPAGES is 2 in section 1 and 3 in section 2.

Covered forms: fldChar begin/instrText/separate/result/end, a field with no
separate, a field with separate but no result run, instrText split over two runs,
fldSimple, a PAGE field nested in a HYPERLINK field result, a field in a table
cell, and fields in headers and footers. Switches: \* ROMAN, \* roman,
\* Roman, \* arabic (all case forms of the format name), \* Arabic,
\* alphabetic, \# 00 (zero-padded numeric picture), \# 0 and \# roman.

LibreOffice (soffice, headless) renders the same input with two divergences that
are LibreOffice gaps, not Word behaviour: SECTIONPAGES shows the stale cached
99, and NUMPAGES follows the section page format (v, V). Word semantics are
asserted instead: SECTIONPAGES is computed per section and a bare NUMPAGES is
decimal. LibreOffice also ignores the lowercase \* arabic and the \# switches,
where the format name is still recognised here.

output.pdf is this converter's rendering of input.docx.
