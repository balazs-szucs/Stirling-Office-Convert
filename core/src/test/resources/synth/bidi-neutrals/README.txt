Bidi neutrals synth fixture (FD208)

input.pdf was generated with WorldPdfs.mapped from the logical lines in
output.txt: each line was laid out in the visual order java.text.Bidi
(ICU) gives it for its paragraph direction, left aligned lines starting
at x=40 and right-to-left lines ending at x=570, 9pt, 30pt apart.
Glyphs carry ToUnicode maps for their logical characters and brackets
are mirrored in the visual glyphs, as a word processor writes them.

output.txt is the logical text PdfToText must read back from input.pdf,
one line per paragraph in order. BidiNeutralsTest.synthTrioReadsBackInLogicalOrder
asserts exactly that.

The lines cover neutral and weak characters between scripts:
- "abc: <hebrew>" and "abc 1-30 <hebrew>": left to right paragraphs whose
  Hebrew word has more glyphs than the Latin before it. Paragraph base
  direction follows the left aligned start, not the glyph count.
- "<hebrew> 123 <hebrew>": European number between Hebrew words in a
  right-to-left paragraph.
- "<arabic> (abc) <arabic>": Latin in brackets between Arabic words.
- "<hebrew> 12.5% <hebrew>": decimal point and percent sign (weak types)
  inside a number in a right-to-left paragraph.
- "<hebrew> <hebrew>.": sentence punctuation at the end (left edge) of a
  right-to-left line.

Not covered here, because the visual glyph order alone cannot decide
them and any inverse choice reads one valid logical text as another:
a number run sitting visually before a right-to-left run in a
left-to-right paragraph (it may belong before or after that run), and
a number or bracketed number beside a Latin run in a right-to-left
paragraph. See the FD208 report for the paired logical strings that
produce identical visual order for those cases.
