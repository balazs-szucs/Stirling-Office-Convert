Footnote separator gap fixture.
input.pdf: body text with superscript references 1 and 2; separator rule at y=700;
notes at y=720/738 (9pt type, first baseline 20pt below the rule).
Before fix: 0/2 footnotes survived (no footnotes.xml; notes became body paragraphs).
  LO pixel diff vs source 1.19% (notes stayed in place as ordinary paragraphs).
After fix: 2/2 footnotes survive (word/footnotes.xml, 2 footnoteReference in body).
  LO pixel diff 1.53% (LibreOffice places real footnotes at the page foot, y~743,
  instead of the source position y~710; structure is correct, position differs).
In-code test: FootnoteGapTest (PDFBox-built equivalent, zip/XML assertions).
