# Ligature glyphs -> spelled-out letters (PDF -> TXT)

Open `input.pdf`: Times text whose `fi`, `fl`, `ffi`, `ff`, `st` ligature
glyphs are coded 1-6 with a ToUnicode mapping to the single code points
U+FB01, U+FB02, U+FB03, U+FB00, U+FB05, U+FB06.

Open `output.txt` (= `expected.txt`): the words are spelled with plain
letters - `file flow office ffect stect standard plain` - exactly as
MuPDF's txt output spells them (token-sequence similarity 1.000).

This already worked before the visual-lines change (extraction NFKC-
normalizes the FB00-FB06 range); the fixture guards the behaviour at the
PDF -> TXT level.
