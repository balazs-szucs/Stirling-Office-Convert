Synthetic fixture for repeated form XObjects (the PDF form behind SVG <use>).

input.pdf (hand-built, 400x300, one page) contains:
- /Fm1: a 40x30 form. Its first path fills a rect with no colour set inside the form, so the
  colour in effect at each showing paints it; then a blue stroke rect and the text "USE".
  Shown 9 times: inherited fills red, green and blue, each at identity, half scale and a
  45-degree rotation.
- /Fm2: a wrapper form that strokes a small rect and shows /Fm1 once more, translated.
  Shown twice at grey inherited fill (nested-use control).

output.svg is the recorded PDF-to-SVG conversion of input.pdf: the first showing of each
inherited colour is expanded, the rest reference one definition per colour (and one for the
wrapper) with their own transform. SvgUseTemplateTest converts input.pdf and compares
byte for byte.
