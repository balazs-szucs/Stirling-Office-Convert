Hostile EPUB: the package document (OEBPS/content.opf) is wrapped 600 elements deep, past the HTML/XML parser's library-default depth of 512.
Attack: parser-stack exhaustion / silent truncation of the spine.
Expected: converts within the stated budget (1000 elements, SecureXml.MAX_ELEMENT_DEPTH) and the chapter text 'deep chapter text' appears in the PDF. Wrapped past 1000 deep instead, the package document is truncated and the EPUB is refused ('reading order lists no documents') - never a stack overflow.
`output.pdf` - produced by the branch CLI from `deep600.epub`.
