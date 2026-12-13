DOCX input styles fixture (fd199)

input.docx: synthetic DOCX built in code by DocxInputStylesTest.synthDocx(500):
500 numbered paragraphs cycling 10 paragraph styles (Leaf0..Leaf9, each on a
4-deep basedOn chain through Mid2/Mid1/Anchor/Normal), 5 character styles
(Char0..Char4 on CharBase) with a repeated direct bold run, identical direct
indents on every fifth paragraph, and numbering through a style-linked list
(numId 2 -> abstractNum 1 --numStyleLink--> HouseList -> numId 1 -> abstract 0,
levels %1. %2. %3.).

output.pdf: PDF produced from input.docx by the :topdf DOCX reader after the
fd199 change. Regenerate by rendering input.docx with the test renderer
(DocxDoc.render). PDF bytes are not deterministic across runs (document IDs
and dates differ), so compare extracted text: the fd199 change keeps the
extracted text identical to the pre-change output (20997 chars for the
profile synth shape).

Covered by DocxInputStylesTest: style-chain inheritance, direct formatting
overrides, numbering-style links, and parse/walk counters proving each style
chain is resolved once per document instead of once per level lookup.
