Hangul NFD jamo normalization trio (FD675)

input.pdf: WorldPdfs.mapped synthetic PDF (one Helvetica glyph per code point, ToUnicode per glyph),
12pt lines at y=100..500 step 40, x=72:
  1 NFC syllables: 서울 한국 한글
  2 the same text decomposed (NFD jamo per code point)
  3 LV syllables: 가 나 다 라
  4 LVT syllables: 한 글 앉 없다
  5 mixed: 서 (NFC syllable) + NFD jamo for 울, then line 1 again
  6 LV syllable + jongseong jamo: 가 + U+11A8
  7 incomplete jamo: lone choseong, jungseong+jongseong without choseong, L+V pair
  8 compatibility jamo (U+3131 U+315F ...): no NFC composition exists, kept as-is
  9 extended jamo (U+A960 U+D7B0 U+D7FB ...): no syllable code point, kept as-is
 10 decomposed Latin accent + L+V jamo: café (NFD) + 가

output.txt: expected PdfToText output. Canonical jamo sequences compose to syllables
(lines 2, 5, 6, the L+V pair of line 7, and the jamo pair of line 10); incomplete,
extended and compatibility jamo and the decomposed Latin accent are unchanged.
