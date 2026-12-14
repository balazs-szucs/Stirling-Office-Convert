FD105 textmap-cache trio: 6 pages, 3 embedded subset fonts, no /ToUnicode in any font,
each font object shared by its 2 pages. Every page draws the same line (see output.txt).
Pages 1-2: Type0 / CIDFontType2 (Liberation Sans subset), Identity-H, CIDToGIDMap Identity;
  extraction relies on program synthesis (TextMaps seed + recovery).
Pages 3-4: simple TrueType subset, /Differences with glyphNNNNN names, cmap kept (FD42 b4/d3
  shape); Latin text is read through the shape pool on origin/main.
Pages 5-6: simple Type1C bare CFF (STIX subset), /Differences with plain charset names;
  reading comes from the encoding vector, no program lookup exists for Type1C.
Generated with pikepdf + fontTools subsets (Liberation Sans; STIX bare CFF via tx05 subset).
output.txt holds the expected extracted text, one line per page in page order.
The cache test also asserts the embedded-program build count: 1 per TT-based font, 0 for Type1C.
