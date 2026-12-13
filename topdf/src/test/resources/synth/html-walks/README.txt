Subtree text walk synth fixture.

input.html holds, top to bottom:
1. ten nested painted panels (background, border and padding at every
   level, so layout measures the subtree text of each panel in turn)
   around marker paragraphs and a script and style element;
2. mixed inline and block content (bold, italic and a link);
3. a flex row of three bordered cards;
4. two padded inline-block buttons;
5. a table with one filled cell;
6. a fixed-height empty spacer div and a tail marker paragraph.

output.pdf was generated from input.html by the fixed converter
(OfficeToPdf defaults). Its extracted text is the same as the text
extracted from the same input converted before the fix, and the
decompressed page content streams are identical apart from the PDF
creation date and document id that change on every run.
SubtreeTextTest converts input.html again and compares the extracted
text with this file, and covers the visit counts and the uncached-walk
equivalence in code.
