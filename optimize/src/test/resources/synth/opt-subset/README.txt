Synthetic optimize font subset case.

input.pdf: one page, CIDFontType2 (Identity-H) with the full Liberation Sans
program from PDFBox embedded (410712 decoded bytes), showing only "Hello".

output.pdf: PdfOptimizer with alwaysRewrite(true) applied to input.pdf.
The embedded program is subset to the shown glyphs (20292 decoded bytes),
file size 217078 to 8460 bytes, and text extraction stays "Hello".

Regenerate input.pdf with PDFBox PDType0Font.load on
LiberationSans-Regular.ttf showing "Hello", then run PdfOptimizer on it.
FontsTest.theSynthOptSubsetTrioInputOptimizesToItsOutputText covers this pair.
