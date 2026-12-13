Synth calibre-fonts trio (FD345)

input.pdf   One page, Liberation Sans embedded, resolved by the converter
            to the Arial family. Contents, top to bottom: a 24pt heading;
            four 12pt lines at 18pt pitch; four 12pt lines at 13pt pitch;
            a mixed-size paragraph (12pt with one 20pt word, 26pt pitch);
            a ligature-rich line ("office flowers offer waffles"); an 8pt
            small-print line.
output.epub input.pdf converted with the tablet (default) EPUB writer:
            Stirling Office Convert synth.pdf -o out.epub

Checks: OEBPS/fonts/font1.ttf is the used-glyph subset of the PDF font
(34 glyphs, 33 cmap entries) with an @font-face for Arial in
OEBPS/styles/book.css and a font/ttf manifest item in OEBPS/content.opf.
The mixed-size paragraph carries line-height:26pt (never min-height).

The embedded face is Liberation Sans (SIL Open Font License), subset to
printable ASCII with fontTools before the PDF was made, which is why
input.pdf is small; the unsubset 410712-byte face gives the same result
with a proportionally smaller subset in the EPUB (see PdfToEpubFontsTest).
