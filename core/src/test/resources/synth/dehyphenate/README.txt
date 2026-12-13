FD437 dehyphenate synth trio.

input.pdf: one page, Helvetica 11pt, nine three-line paragraphs (PDFBox
generated, generic producer). output.txt: expected PdfToText output.
DehyphenateTest.synthTrioMatchesGoldenText converts input.pdf and compares
against output.txt (both stripped).

Paragraph cases, in order:
1. Soft hyphenation break: "develop-" / "ing" joins to "developing"
   (hyphen dropped even in a generic-producer document).
2. Lexical compound break, attested intact earlier in the paragraph:
   "well-" / "known" stays "well-known".
3. Multi-part compound break: "state-of-the-" / "art" stays
   "state-of-the-art".
4. Double-hyphen artefact at line end: "hyphen--" / "ated" joins to
   "hyphenated" (whole run dropped for a soft break).
5. Hyphen artefact split across lines: "hyphen-" / "-ated" joins to
   "hyphenated" (leading hyphen of the continuation dropped).
6. Soft hyphen character (U+00AD) at line end: "develop<SHY>" / "ing"
   joins to "developing".
7. Uppercase continuation: "New-" / "York" stays "New-York".
8. Digit range break: "2020-" / "21" stays "2020-21".
9. Plain wrap without hyphens: lines stay separate words.
