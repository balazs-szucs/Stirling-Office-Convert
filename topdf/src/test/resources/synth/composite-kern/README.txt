Composite-glyph kerning (FD560)

input.docx  Arial, 72pt, kerning on (<w:kern w:val="1"/>), one pair per line:
            Av / Áv / Te / Té / Va / Vá
output.pdf  SOC's conversion of input.docx with only the bundled fonts
            (Arial is metrically substituted by the bundled Liberation Sans).

In Liberation Sans, Á, é and á are composite glyphs: A/e/a plus an accent,
with the base letter's advance. The kern table lists only the plain pairs
(A-v -37, T-e -227, V-a -152 font units at 2048 upem), so keyed by the
composite glyph id the accented pairs matched nothing and drew unkerned,
0.2-8pt wider at 72pt than the plain pairs beside them.

FontFace.kerning/pairKerning now retry a pair that has no kern with the
starter of each letter's canonical decomposition (Á -> A, é -> e), whose
advance and side bearings are the accented letter's. Pairs the font kerns
as drawn still win, and starters with no kern (L-E, r-e) add nothing.

The DOCX path needed the matching seam fix: run items split at script-slot
boundaries (Á is hAnsi, v is ascii), and LineBreaker kerned only between
words (joinKern), never between items inside a word, so Áv/Té drew in two
pieces with no kern between them however the pair was looked up. It now
applies the same pair kern between consecutive slices of a word.

DocxCompositeKernTest converts input.docx bundled-only, checks every pair
sits at (advance + kern) * 72 / 2048 in both the fresh conversion and this
committed output.pdf, and that the two agree on the words drawn.
CompositeKerningTest pins the same at FontFace level, kern table and GPOS.
