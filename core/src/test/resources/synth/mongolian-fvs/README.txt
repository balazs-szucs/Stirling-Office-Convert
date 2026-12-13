Mongolian free variation selectors (U+180B, U+180C, U+180D) through PDF extraction.

input.pdf: six lines of Traditional Mongolian words, generated with PyMuPDF
(TextWriter) from a subset of Noto Sans Mongolian (OFL), 20pt, lines 40pt apart:
  plain word, the same word with FVS1 / FVS2 / FVS3 after GAL (U+182D) mid-word,
  FVS1 word-final, and two FVS words space-separated.
MuPDF emits each FVS as its own glyph with a full advance, which is the producer
shape that used to split the word in layout (TAB in text, table cells in DOCX).

output.txt: expected PdfToText output (one paragraph per line, blank line between).
The FVS must survive at its original position in every route (TXT, DOCX, EPUB);
see MongolianFvsTest.
