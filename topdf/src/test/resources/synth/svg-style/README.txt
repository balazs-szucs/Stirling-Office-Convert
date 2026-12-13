SVG <style> element (FD439)

input.svg   A 400x220 drawing whose <style> rules carry every case:
              .big{fill:#ff0000;font-size:24pt}   class selector, text
              text.elem{fill:#0000ff;font-size:12pt}  element+class selector
              rect{fill:#00ff00}                  element selector
              .prec{fill:#ff00ff}                 class selector
              #special{stroke:#000000;stroke-width:4}  id selector
            The three rects also carry competing lower-priority declarations:
            a fill presentation attribute (#000000) on the first two, and an
            inline style (fill:#00ffff) on the third.

output.pdf  What the converter (OfficeToPdf) makes of input.svg: one page of
            300x165pt (400x220 units at 0.75pt per unit), text kept as text.

Expected rendering (also asserted by SvgStyleTest, at 4/3 render scale, so
1 user unit is 1 pixel):

  rect (200,0,50,50)    green   #00ff00  element rule beats presentation attr
  rect.prec (260,0)     magenta #ff00ff  class beats element + presentation
  rect#special (320,0)  cyan    #00ffff  inline style beats class rule,
                                         with a black 4-unit stroke border
  text.big  "BIG"       red, 24pt (glyph box roughly x13-61, y79-99)
  text.elem "ELEM"      blue, 12pt (glyph box roughly x12-50, y140-149,
                        about half the height of BIG)
  plain text            black, from its font-size="12" presentation attribute

Regenerate output.pdf by converting input.svg with OfficeToPdf, e.g. through
the CLI: office-convert input.svg -o output.pdf. SvgStyleTest load-checks
this trio (page size, extracted text, and the colours above) and converts
input.svg again to confirm the same drawing comes out.
