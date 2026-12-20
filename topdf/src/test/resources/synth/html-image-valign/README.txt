Inline picture vertical alignment

input.html places small inline images with baseline, middle, text-top,
text-bottom and explicit positive and negative vertical-align offsets beside
text, plus a row of icon-and-label cards using vertical-align:middle.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: icons sit on the baseline by default, centres align with the text
middle, text-top/text-bottom hug the font's ascent/descent, and numeric offsets
raise or lower the picture by the declared length.
