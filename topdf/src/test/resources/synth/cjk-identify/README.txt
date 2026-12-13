CJK script identification synthetic trio for DOCX to PDF font matching.

input.docx: six paragraphs, one run each at 24 pt, every font slot (ascii, hAnsi, eastAsia, cs)
naming one requested family, with a marker letter unique to its paragraph:
  1. "Noto Sans SC"          SCaa + U+4E2D U+6587
  2. "Microsoft JhengHei"   TCbb + U+7E41 U+9AD4
  3. "MS Gothic"            JPcc + U+3042 U+6F22
  4. "Malgun Gothic"        KRdd + U+D55C U+AE00
  5. "Yu Mincho"            YMee + U+660E U+671D
  6. "Source Han Serif SC"  SSff + U+5B8B U+4F53
(Written with the literal characters in input.docx.)

output.pdf: input.docx converted with a font library holding only six synthetic fonts, each a
renamed copy of the Liberation Sans bundled with PDFBox with a cmap that also maps the twelve
test characters above to the 'A' glyph (TestFonts.withGlyphs), in this scan order:
"Source Han Sans KR", "Source Han Serif CN", "Source Han Sans JP", "Source Han Sans TW",
"YuMincho", "Source Han Sans CN", plus the bundled Liberation Sans. CN is the SC face and TW
the TC one, and YuMincho is filed without its space, so the only face of the requested script
is filed under the other name for it while wrong-script faces covering the same glyphs are
installed. Expected result: paragraph 1 draws in Source Han Sans CN, 2 in Source Han Sans TW,
3 in Source Han Sans JP, 4 in Source Han Sans KR, 5 in YuMincho and 6 in Source Han Serif CN;
the text still extracts as written and no "drawn as boxes" warning is produced.

DocxCjkIdentifyTest.synthTrioMatchesTheCode converts input.docx again with the same synthetic
library and compares with output.pdf character by character (font per codepoint and extracted
text). Regenerate with Fd654TrioGenTest in the docx test sources if the fixture fonts or the
text above ever change; the generator is kept out of the build once the trio is committed.
The FontLibrary-level cases (exact SC/TC/JP/KR names against distractors, faces installed
under local names such as Songti for SimSun or Malgun Gothic in Hangul, spaceless names) are
in font/CjkIdentifyTest.java.
