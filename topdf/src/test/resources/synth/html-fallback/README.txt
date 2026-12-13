Synthetic HTML fallback trio for HtmlFallbackTest.

input.html names the CSS stack 'Coverage Primary', 'Coverage Fallback', sans-serif and mixes
characters the primary lacks (U+2603 SNOWMAN, U+2713 CHECK MARK, U+4E2D, U+3042 and the combining
mark U+20D0) between characters it has.

output.pdf is that input converted with only the two synthetic test fonts installed (no system
fonts): TestFonts.renamed("Coverage Primary") and TestFonts.withGlyphs("Coverage Fallback", 'A',
U+2603, U+2713, U+4E2D, U+3042, U+20D0), both renamed copies of PDFBox's bundled Liberation Sans,
so the primary lacks the test characters on every host and the fallback has exactly them. In the
stored PDF the Latin letters are set in CoveragePrimary and every other character in
CoverageFallback, and a fresh conversion of input.html extracts the same text. Regenerate
output.pdf by converting input.html with those two fonts as the only installed fonts.
