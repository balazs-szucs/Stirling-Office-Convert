CSS font-feature-settings in HTML layout (FD605).

input.html is converted to output.pdf with the fixed converter (Times New Roman):
- paragraph 1 asks for nothing: f and i stay separate glyphs, pairs are kerned;
- paragraph 2 switches 'liga' on: fi and fl are single ligature glyphs;
- paragraphs 3-4 switch 'kern' off and on: the same words span wider without kerning;
- paragraph 5 switches 'smcp' on: SmallCaps is drawn as small capitals;
- paragraph 6 switches 'onum' on: oldstyle figures where the font offers them
  (Times keeps lining advances, so this paragraph may look unchanged).

HtmlFontFeaturesTest.synthTrio re-converts input.html and checks the committed
output.pdf carries the fi ligature.
