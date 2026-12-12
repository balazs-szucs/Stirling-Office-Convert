Bottom-anchored table header dropped to the cell bottom.

input.pdf      source slide: ruled table with a 60pt header row; header text sits part-way
               down the row (about 13pt of space under the glyphs, 25pt above).
output.pptx    converted PPTX (fixed build). Before the fix the header cells were
               anchor="b" with marB="0", so LibreOffice rendered the header text at the
               very bottom of the row: every header word dy=+17pt vs the source.
               Now marB carries the source gap (179832 EMU = 14.2pt on every header cell).
output-lo.pdf  LibreOffice render of output.pptx. Word positions vs source: 5 words out by
               >12pt before, 0 after; slide pixel MAE 3.19 -> 2.47, recall 1.0 unchanged.
