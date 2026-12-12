Tab-separated segments on one baseline (footer left + date right).

input.pdf      source slide: "Confidential - do not distribute" at left, "December 2026" at x=832pt on the same baseline.
output.pptx    converted PPTX (fixed build). Before the fix the two runs were one text frame
               joined by a tab stop at 781.7pt; LibreOffice Impress ignores DrawingML tab
               stops and put the date at x=266pt (dx=-566pt). Now each segment is its own
               text shape at its source x, and no a:tabLst is emitted.
output-lo.pdf  LibreOffice render of output.pptx. Word-position check vs the source:
               December/2026 dx=-566pt before, within 12pt after; slide MAE 1.94 -> 1.79.
