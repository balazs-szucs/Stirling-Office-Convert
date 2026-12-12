# chr16lastline, text-align-last fixture

`input.html` carries three 200pt blocks on A4 with 72pt margins (content x=72..272):
justify+last:center, justify+last:justify, left+last:right.
`expected.txt` is the line geometry (PDFBox word x/width) each block must produce;
`output.txt` is the geometry measured from the current build.

Regenerate: run `Chr16LineLayoutTest` (topdf), it asserts the same geometry
per block with ±2pt tolerance. On the pre-fix base (386b68f8) the last lines
stay start-aligned and most of its tests fail.
