# fontlocal, @font-face src: local()

`input.html` names an installed font through `local()` only (no url).
Expected: the text is drawn with the renamed local face (PDF font name
contains `BrandishSans`), extracted text equals `expected.txt`, and no
`@font-face` warning is reported. Covered by
`WebFontsTest.aLocalFontNamedInAnyCssFormDrawsTheText` (family name,
full name / PostScript name and unquoted forms), with miss fall-through
in `aLocalMissFallsThroughToTheNextSource`.
