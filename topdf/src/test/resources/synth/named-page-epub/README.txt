A named CSS page ends with the element that declares it, also in an EPUB.
input.epub: chapter one has a .plate div on @page small (5in 7in), then
filler paragraphs and a TAILMARKER paragraph; chapter two is plain.
Expected pages: A4 (opening), 5x7in (PLATE), A4 (filler + TAILMARKER),
A4 (chapter two). expected.pdf is the converter output for input.epub.
On the unfixed converter the small page leaks to the chapter end (and,
for a chapter <style> sheet, scoped() dropped @page entirely).
