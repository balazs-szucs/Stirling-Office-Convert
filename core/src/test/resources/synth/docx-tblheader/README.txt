FD242 DOCX table-header / span fidelity fixture (PDF -> DOCX).

input.pdf: one ruled 3-column table (Letter, Helvetica / Helvetica-Bold).
  row 1: "Inventory" title spanning all 3 columns (no internal verticals)
  row 2: bold column headers Name | Desc | Qty
  row 3: "WideNote" spanning columns 1-2, then 9
  row 4: "ItemA" (rowspan over rows 4-5 in column 1), DescA, 1
  row 5: DescB, 2 (column 1 is the ItemA continuation)
  row 6: ItemC, DescC, 3

output.docx: PdfToDocx conversion of input.pdf with default options.
Expected word/document.xml structure:
  - exactly one <w:tblHeader/> , on the Name/Desc/Qty row (row 2), not on the title row
  - tblLook w:firstRow="0" because the title row precedes the header row
  - one <w:gridSpan w:val="3"/> (title) and one <w:gridSpan w:val="2"/> (WideNote)
  - one <w:vMerge w:val="restart"/> (ItemA) and one <w:vMerge/> continuation

Regenerate with DocxTblHeaderTest.spanned(...) + PdfToDocx.convert(...);
DocxTblHeaderTest.synthTrioMatchesAFreshConversion asserts a fresh conversion
reproduces output.docx's document.xml exactly.
