Input: fixed-layout EPUB, left and right spread pages plus a non-linear note.
Output: PDF made with this branch CLI from input.epub.
Expect a blank first page, then Left, Right, and Appendix Note at viewport sizes.
Run: java -jar cli.jar input.epub -o output.pdf
