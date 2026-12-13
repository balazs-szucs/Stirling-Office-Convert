EPUB @font-face font stacks for embedded PDF fonts (FD595)

input.pdf -- one page, four faces of one family, each a full 410,712-byte
TrueType program embedded in full (PDFBox ships only LiberationSans-Regular,
so the four faces reuse that program renamed): Georgia, Georgia-Bold
(FontWeight 700), Georgia-Italic (ItalicAngle -12) and Georgia-BoldItalic,
one line of text each. The family name is an office font, so the faces are
"exact" and PdfWebFonts subsets them; the glyphs are Liberation's, not
Georgia's -- this fixture is about descriptors and stacks, not outlines.

output.epub -- PdfToEpub.convert(input.pdf) with the fix. The stylesheet
leads with four @font-face rules in first-use order, each descriptor
matching its subset file's name table (family Georgia; weight
normal/bold/normal/bold; style normal/normal/italic/italic):

  OEBPS/fonts/font1.ttf  2,132 bytes  (Georgia, Regular)
  OEBPS/fonts/font2.ttf  2,288 bytes  (Georgia, Bold)
  OEBPS/fonts/font3.ttf  2,204 bytes  (Georgia, Italic)
  OEBPS/fonts/font4.ttf  2,476 bytes  (Georgia, Bold Italic)

each under 1% of the full program, cmaps covering the used letters only.
The body stack is 'Georgia', serif (family first, generic fallback last);
the OPF carries font1..font4 manifest items (font/ttf).

EpubFontStackSynthTest re-converts input.pdf and compares the four font
parts and book.css byte-for-byte with this fixture.
