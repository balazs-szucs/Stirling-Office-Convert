textboxes fixture

input.docx  - four floating text boxes on a Letter page (612 x 792 pt) plus body text
output.pdf  - this renderer's output for input.docx

Box 1 (DrawingML, page anchor at 100,100, size 220x90):
  wp:anchor + wps:wsp with wps:txbx/w:txbxContent, fill FFF2CC, red 1pt line.
  wps:bodyPr insets l/r 20pt, t/b 10pt. Paragraphs: AlphaOne (left),
  Centered (center), RightEnd (right). Text area is x 120..300, top y 110.

Box 2 (VML fallback shape, absolute at 100,300, size 220x80):
  v:shape type #_x0000_t202 with v:textbox inset 20pt,10pt,20pt,10pt,
  fill DDEBF7, blue stroke. Paragraphs: VmlAlpha (left), VmlCenter (center).

Box 3 (mc:AlternateContent, page anchor at 100,500, size 220x60):
  Choice (Requires wps) DrawingML box with ChoiceText, insets 15/5pt,
  fill E2EFDA. Fallback VML box with FallbackText must not be drawn:
  the understood Choice wins and the fallback is not duplicated.

Box 4 (DrawingML paragraphs, page anchor at 100,650, size 220x60):
  wps:wsp carrying a:txBody (a:bodyPr insets 20/10pt) instead of
  w:txbxContent. Paragraphs: TxBodyWord (left), TxBodyCenter (center).

Verified with LibreOffice headless (soffice --convert-to pdf) as oracle:
AlphaOne starts at x 120.1, Centered is centred on x 210, RightEnd ends
at x 300.2, ChoiceText starts at x 115.1 and FallbackText is absent,
TxBodyWord starts at x 120. LibreOffice ignores the VML inset in box 2
(it starts VmlAlpha at x 104.4); this renderer honours the inset and
starts it at x 120, as Word does.

Word y values in the tests are PDF YDirAdj (glyph top plus ascent), so
they sit about 9.4pt below the text-area top for the 10pt text.

Regenerate output.pdf by converting input.docx with OfficeToPdf
(see DocxTextboxTest for the automated text and geometry assertions).
