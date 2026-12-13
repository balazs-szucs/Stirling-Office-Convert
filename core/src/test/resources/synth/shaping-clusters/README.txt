FD531 shaping clusters: Mongolian / Tibetan / Indic grapheme clusters as separate
per-code-point glyphs (the hard case for text extraction, because a producer that
does not shape emits every code point as its own glyph in visual order).

input.pdf   One line per case below, drawn with PDFBox (Helvetica glyphs with a
            ToUnicode map, in the style of core's WorldPdfs test helper; marks
            are centred on their base glyph). Regenerated (to core/build/) by
            ShapingClustersTest.separateGlyphClustersExtractInLogicalOrder.
output.txt  Logical (reading-order) text SOC must extract; checked against both
            PdfToText output and the DOCX document body by ShapingClustersTest.

Lines, in order (visual glyphs -> expected logical text):
  1  i-sign, ka, virama, ssa        -> क्षि   (pre-base sign reordered after its conjunct)
  2  ra, virama, ka                 -> र्क    (virama stays between its consonants)
  3  ka, aa-sign, ka, ii-sign       -> का की  (spacing Mc signs keep their places)
  4  ka, nukta, anusvara            -> क़ं    (stacked Mn marks stay on their letter)
  5  ka, subjoined ka, i-sign       -> ཀྐི   (Tibetan subjoined stack)
  6  ka, halanta, ka                -> ཀ྄ཀ   (Tibetan halanta stack)
  7  ka, aa-sign, ka, o-sign        -> ཀཱ ཀོ
  8  a, ga, subjoined ra, o, tsheg, ba -> འགྲོ་བ
  9  Mongolian letters              -> ᠮᠣᠩᠭᠣᠯ
 10  letters + U+180B / U+180C FVS   -> ᠮ᠋ᠢ᠌ᠠ
 11  letter, U+180E vowel separator, letter -> ᠮ᠎ᠠ

MuPDF comparison (mutool draw -F txt on input.pdf, FD531 probe):
matches SOC on lines 2, 4, 5, 6, 8, 9, 10; differs on line 1 (it keeps
the pre-base sign first), line 3 and line 7 (drops the space) and line 11 (inserts
a space before the letter after U+180E) - SOC is correct on all four. pdftotext
(layout mode) diverges on most lines. A shaped reph glyph (small, overlapping its
consonant) cannot be drawn by this per-glyph model; it is covered directly by
ClustersTest.aRephGlyphOverItsConsonantReadsBeforeIt in the core test suite.

The DOCX-render side of the same topic (never slicing inside a cluster when a long
word is cut to fit a line) is covered by Clusters.joined assertions in topdf's
ShapingTest.
