EPUB book language detection (FD397)
=====================================

input.pdf  : synthetic PDF (WorldPdfs.mapped, Helvetica codes with a
             ToUnicode map), three simplified-Chinese lines, Letter.
             The catalog /Lang is en-US, which contradicts the text.
output.epub: the same input converted by the fixed converter
             (:core EPUB). EbookDirectionTest.theSynthFixtureNamesTheDetectedLanguage
             reads input.pdf, converts it again and asserts its
             dc:language equals the one in output.epub (zh-CN).

Expected with the fix: <dc:language>zh-CN</dc:language> and
lang="zh-CN" xml:lang="zh-CN" on the chapter <html>, even though
/Lang says en-US. Before the fix the declared en-US was kept.

The other combinations (German/French/Arabic text with a missing
or wrong /Lang, a declared region such as de-AT being kept, AZW3
EXTH 524, and Han-only text declared ja being kept) are covered
in EbookDirectionTest with generated PDFs.
