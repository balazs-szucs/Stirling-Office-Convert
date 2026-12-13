# cjk-svg fixture

`input.pdf`: hand built raw PDF, one page 600 by 220 pt. A non-embedded Type0
font, BaseFont STSong-Light, Identity-H encoding, DW 1000, W entries of 1000
for CJK codes and 500 for Latin codes, with a ToUnicode map from sequential
CIDs to the characters below.

Lines, in PDF coordinates at font size 20 unless noted, text matrix origin
first:

1. x 50 y 180: six Han characters, each 20 pt apart.
2. x 50 y 150: three hiragana then two kanji, each 20 pt apart.
3. x 50 y 120: five Hangul syllables, each 20 pt apart.
4. x 50 y 90: Latin, Han, Latin, Han, fullwidth comma, Latin, ideographic
   full stop, one supplementary plane ideograph (U+20000), Latin. A TJ
   adjustment of -200 sits between the second and third glyphs, so the third
   glyph starts 34 pt from the line origin.
5. x 50 y 60 at size 16 with Tc 5: Han, Han, Latin, Latin, supplementary
   ideograph. Origins are 0, 21, 42, 55, 68 pt from the line origin.
6. Rotated text matrix 0 -1 1 0 at 300 180: four Han characters advancing
   down the page in 25 pt steps.
7. Rotated text matrix 0 1 -1 0 at 350 40: four Han characters advancing up
   the page in 25 pt steps.

`output.svg`: produced by converting `input.pdf` to standalone SVG with
default options. Character origins in the SVG x and y lists, combined with
each text element transform, match the origins reported for the same file
by MuPDF text extraction. The named font STSong is a serif Song font, so
the font-family lists end in the serif generic and carry script matched
CJK fallback families between the named font and the generic.

Covered by `CjkSvgTest`.
