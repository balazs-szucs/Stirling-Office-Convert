Clipping diagnostics synthetic case.

input.html holds two kinds of silent clipping:

1. A div of fixed height 18px with overflow:hidden holding two paragraphs.
   Neither paragraph fits the height, so both are left out entirely.
2. An image 2000px wide, wider than the printed page can hold even at the
   smallest shrink the converter applies (two thirds). The part past the
   page edge is clipped.

output.pdf is input.html converted with a fixed clock
(2026-01-01T00:00:00Z) by the converter before clipping warnings existed.
The conversion after the warnings were added must produce identical
output apart from the PDF trailer /ID, which is seeded from the
intermediate package's bytes and so differs between runs of even one
converter: the warnings change no layout. It only adds to the
warnings list:

- "Clipped about N pt of content in a div past the height it shows; that
  content is not shown"
- "Clipped about N pt of an image past the page edge, even at the
  smallest scale"

N is the overflow in points (the text height estimate, for the div).
