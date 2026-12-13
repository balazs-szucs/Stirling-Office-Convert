Synthetic zip-levels fixture (FD141). Hand-built by gen_fixture.py; no corpus file.

input.pdf  One US Letter page: a heading, two body lines (Helvetica 12pt), and one
           1600x1200 photo-like JPEG image (584,090 bytes, DCTDecode XObject,
           drawn at 400x300pt). The JPEG is high-entropy like a real photo, so
           deflating it again buys almost nothing, which is the point.

output.docx  The DOCX produced from input.pdf by the fixed writers (CLI jar built
           from this tree). Zip entries in order: word/document.xml,
           word/styles.xml, word/settings.xml, word/fontTable.xml,
           word/media/image1.jpeg (stored, method 0), word/_rels/document.xml.rels,
           [Content_Types].xml, _rels/.rels, docProps/core.xml, docProps/app.xml.
           Every XML part is deflated and larger than the 128-byte tiny-part limit,
           so only the JPEG entry method differs from a plain level-6 package.

ZipLevelsTest compares a fresh conversion of input.pdf against output.docx entry
by entry: same order, same methods, same uncompressed bytes. The timestamps in
docProps/core.xml are masked before comparing, because they carry the conversion
time. The same input also drives in-code PPTX, EPUB, ODT and XLSX conversions,
pinning that their JPEG media is stored with identical bytes while their XML
parts stay deflated.
