overflow-clip-margin fixture (branch fix/deep31-overflow, deep31 research)

input.html        - clip/hidden boxes of height 26px, five 10px lines each
fixed-output.pdf  - this renderer's fixed output for input.html

Expected (verified against Chromium 158 headless --print-to-pdf):

  overflow: clip                       Clipone, Cliptwo only
  overflow: clip + margin 22px         Clipone..Clipfour (Clipthree paints in
                                       the margin zone below the box)
  overflow: hidden + margin 22px       Clipone, Cliptwo only (margin has no
                                       effect on hidden; Overflow L3 §3.2)

Before the fix the margin was ignored everywhere, so the margin box showed
only two lines. The overflow-clip-margin-bottom longhand is not honoured by
Chromium 158 and is not honoured here either; a visual-box keyword
(content-box etc.) is accepted but the origin is taken as the padding box.

Regenerate fixed-output.pdf by converting input.html with OfficeToPdf
(see HtmlToPdfTest.overflowClipMarginExpandsOnlyTheClipEdge).
