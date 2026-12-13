Synthetic DOCX section columns fixture (generated OOXML, Letter page, 1in margins,
text width 468pt starting at x=72).

input.docx layout:
- Twelve TWOCOL paragraphs in a 2-column section authored with unequal widths that
  fall short of the text width (w:col 2000 + space 720 + 2000 twips) and w:sep="1".
  Widths scale in proportion with gaps kept, giving 216pt columns at x=72 and x=324
  with a separator rule at x=306.
- A continuous section break: the 2 columns balance 6/6 and AFTERCONT resumes below
  them on the same page (LibreOffice y=233; converter y=210, line-metric drift).
- Thirty-six THREECOL paragraphs in a 3-column section, w:space="360" (18pt gap):
  144pt columns at x=72, x=234, x=396 with separator rules at x=225 and x=387.

output.pdf is the converter output for input.docx after the unequal-width scaling
and separator-rule fixes. LibreOffice agrees on every column x and rule x above;
paragraph counts per column differ slightly because its line height is taller.
