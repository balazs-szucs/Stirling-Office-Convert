Legacy symbol font remapping in DOCX to PDF.

input.docx is a synthetic document. Every paragraph holds an ASCII tag, a
space, and one run in a legacy symbol font, except the last paragraph, which
is a Wingdings bullet list item whose label is U+F0A7. Three runs use w:sym
elements instead of w:t text.

output.pdf is input.docx converted to PDF with the system fonts installed.
The same extracted text must result when the symbol fonts are missing and
the bundled Liberation Sans stands in, which is what SymbolRemapTest checks.

Expected extracted text, one line per paragraph:

SalphaPUA α        Symbol, U+F061
Salpaha α          Symbol, "a" (U+0061)
SlePUA ≤           Symbol, U+F0A3
WcheckPUA ✔        Wingdings, U+F0FC
WcheckFC ✔         Wingdings, U+00FC
WsqPUA ▪           Wingdings, U+F0A7
W2xPUA ✗           Wingdings 2, U+F04F
W2boxPUA □         Wingdings 2, U+F0A3
W3leftPUA ←        Wingdings 3, U+F021
W3triPUA ▲         Wingdings 3, U+F070
WebdotPUA ●        Webdings, U+F064
WebsqPUA ■         Webdings, U+F067
SymElemS α         w:sym Symbol, char F061
SymElemW ✔         w:sym Wingdings, char F0FC
SymElemW3 ←        w:sym Wingdings 3, char F021
SymElemWeb ●       w:sym Webdings, char F064
▪ BulletItem       bullet label Wingdings, U+F0A7

Codes are the ones Word writes for these fonts: private use U+F020 to
U+F0FF, or the raw byte value U+0020 to U+00FF in a run set in the symbol
font. The Unicode on the right is the common BMP look-alike for the code in
the ECMA symbol maps the converter ships, the same choice its text
extractors make.
