Input is a DOCX with a Word-style drop cap: a framed paragraph holding only
the letter "D" (w:framePr w:dropCap="drop" w:lines="3" w:hSpace="180"
w:wrap="around"), followed by the paragraph it was taken from
("rop cap paragraph alpha 0 word1 ..."). The letter carries no explicit
font size, so its height must come from w:lines.
Output PDF is the :topdf conversion of the input by DocxDropCapTest's
renderer at this revision.
Expected geometry (asserted in DocxDropCapTest): the D is set well above
body size (about 35pt against 10pt body), its baseline sits on the third body
line, body lines 1-3 start to the right of the D, and line 4 runs full
width from the margin.
Generated with the DocxDoc test harness (minimal POI-based DOCX package),
headless.
