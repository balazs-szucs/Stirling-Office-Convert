Slide title not recognised on a table slide (and on low, centred title slides).

input.pdf      source slide: heading "Wrapped and Aligned Cells" is the only text outside the ruled table.
output.pptx    converted PPTX (fixed build). Before the fix the heading was a plain text box
               (python-pptx: slide title = None, blank layout) because the size median was
               computed from that single text shape alone, so the heading never counted as
               LARGER than typical, and the texts.size()==1 shortcut also failed (the picture
               and table shapes made the shape count > 1). Now a sole text shape qualifies,
               and the top band widened from 55% to 75% of the slide height for centred titles.
output-lo.pdf  LibreOffice render of output.pptx. Census before/after: title None ->
               "Wrapped and Aligned Cells"; pixel MAE vs source unchanged (3.59), recall 1.0.
               The s12 low-title torture slide likewise gained title "A Low Centred Title".
