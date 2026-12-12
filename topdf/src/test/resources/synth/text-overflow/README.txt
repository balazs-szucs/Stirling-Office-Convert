text-overflow: ellipsis fixture (branch fix/exp-html-text-overflow)

input.html   - single-line nowrap boxes that clip their overflow
fixed-output.pdf - this renderer's fixed output for input.html

Expected (verified against Chromium headless --print-to-pdf, @page margin 0;
extracted text is identical in both renderers):

  block ellipsis          Hello wonderful world this…
  inline-block max-width  Hello wonderful world this…
  letter-spacing: 5px     Hello wonderfu…   (spacing counts, cuts mid-word)
  wrapping                wraps to two lines, no ellipsis, nothing dropped

Ellipsis applies only with white-space:nowrap and overflow other than
visible; short text that fits is left alone. Truncation is per character
at the box's content width, styled runs and letter-spacing included.

Regenerate fixed-output.pdf by converting input.html with OfficeToPdf
(see HtmlLayoutTest.textOverflowEllipsis* for the automated assertions).
