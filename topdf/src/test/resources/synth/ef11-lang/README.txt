Synthetic trio for EPUB/PDF language carry-over (ef11).
A-dc-language.epub: EPUB3, dc:language=en in the package document, chapters
  declare no language. EPUB -> PDF must yield catalog /Lang=en.
B-chapter-xml-lang.epub: EPUB3, NO dc:language; chapter one declares
  xml:lang="en" on <html>, chapter two lang="en". EPUB -> PDF must still
  yield /Lang=en (chapter declarations are the fallback; eb09's
  dc:language plumbing alone leaves this book at no language).
C-tagged-lang.pdf: two-page PDF with catalog /Lang=en, Title "Language
  Probe", Author "Probe Author". PDF -> EPUB must yield
  <dc:language>en</dc:language> in content.opf and xml:lang="en" on the
  chapter <html> elements.
