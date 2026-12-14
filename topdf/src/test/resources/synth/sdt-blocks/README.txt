Structured document tags (SDT) in DOCX to PDF.

input.docx holds, in order:
- a block richText tag with two paragraphs (BLOCK-RICH-ONE, BLOCK-RICH-TWO)
- an inline plainText tag (INLINE-PLAIN)
- a plainText tag bound by dataBinding to word/customXml/item1.xml
  (/root/value in the store keyed by its itemProps itemID); its stored
  text STORED-VALUE is stale and must not appear
- a w14 checkbox with checked=1 and empty content
- a w14 checkbox with checked=0 and empty content
- a placeholder tag (w:showingPlcHdr) whose prompt must not print

output.pdf is the converter output for input.docx: each tag content
appears once, the bound value BOUND-VALUE replaces STORED-VALUE, the
checkboxes draw one checked and one unchecked ballot glyph, and the
placeholder prompt is absent. DocxSdtTest.synthTrioAgreesWithTheConverter
checks the trio against a fresh conversion.
