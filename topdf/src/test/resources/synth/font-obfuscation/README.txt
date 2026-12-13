FD467 EPUB font obfuscation synth trio.

input.epub: one-chapter EPUB whose two embedded TrueType fonts are
obfuscated per META-INF/encryption.xml, generated in the test from the
specifications (not from the reader):
  - fonts/idpf.ttf, family ZedObf467, IDPF algorithm
    (http://www.idpf.org/2008/embedding, EPUB 3.3 section 4.4): the first
    1040 bytes XORed with the repeating SHA-1 digest of the package unique
    identifier dc:identifier id="uid" ("urn:uuid:...") with all whitespace
    removed.
  - fonts/adobe.ttf, family ZedAde467, Adobe algorithm
    (http://ns.adobe.com/pdf/enc#RC): the first 1024 bytes XORed with the
    repeating sixteen bytes of the book UUID (the urn:uuid: prefix and the
    hyphens removed, hex decoded).
Both fonts are the PDFBox-bundled Liberation Sans renamed to the families
above (TestFonts.renamed), so a converter that silently falls back to an
installed Liberation Sans cannot pass: the embedded font names in the
output must contain ZedObf467 / ZedAde467.

The chapter declares the fonts from an external style sheet
(styles/s.css) and draws one phrase in each:
  "Idpf phrase drawn by the book font"   (IDPF font)
  "Adobe phrase drawn by the book font"  (Adobe font)

output.pdf: the PDF produced by converting input.epub (OfficeToPdf).

EpubToPdfTest.synthFontObfuscationTrio converts input.epub again and
asserts text, embedded font names, glyph advance widths against the
source TTFs, and rendered ink, for both the fresh conversion and the
committed output.pdf. Regenerate the trio by re-running the generator
logic in that test's obfuscated(...) helper over the two renamed fonts
and converting the result.
