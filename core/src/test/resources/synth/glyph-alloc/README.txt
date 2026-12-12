Synthetic glyph extraction fixture, built in code (see GlyphAllocTest).

input.pdf holds two pages: dense Tj lines, a TJ kerning array, two columns
drawn right column first, 90 degree rotated text, and a differences font
whose code 65 is the fi ligature. output.txt is the PageReader glyph text
(glyphs, hidden and rotated lists per page) recorded from the unmodified
base extraction; the fix must keep it byte-identical.
