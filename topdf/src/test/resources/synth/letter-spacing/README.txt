FD570 letter-spacing fixture (input.html -> PDF text)

Single-page HTML matrix, marker-led lines (marker span has letter-spacing:0).
Converted by LetterSpacingTest via OfficeToPdf; glyph x/width from PDFBox
TextPositions (width includes PDF Tc after the glyph, i.e. trailing
letter-spacing counts, as in Chrome). 1px = 0.75pt in SOC layout.

Groups
A01-A24 letter-spacing: normal, px, em, % and negative %, calc(), min(),
  calc(%), pt, big 40px, invalid/unitless/inherit/unset/initial/normal with a
  4px-spaced 40px parent, % inherited by a 10px child, %/em resolved against
  the element's own font-size declared in the same style.
B01-B08 word-spacing: normal, px, %, negative, combined with letter-spacing,
  NBSP (Chrome applies word-spacing to NBSP too), invalid with 4px parent.
C01-C04 center/right alignment: trailing letter-spacing is inside the line
  width, so centered/right lines shift left by half/all of it.
D01-D08 justify in a 200px column: non-last lines flush right; text-align-last
  center/right/justify on the last line; auto leaves last (and <br>) lines at
  the start; text-align-last also overrides non-justify alignment there.
E01 inline span with its own letter-spacing mid-word.
F    standalone input.svg (an inline <svg> in HTML is rasterized instead):
  text-anchor middle with/without letter-spacing (trailing spacing inside
  the anchored width), % letter-spacing, invalid/unitless tspan
  letter-spacing inheriting 4 / 2 user units. The inline <svg> copy also
  remains in input.html as a render smoke case.

Chrome reference (158, headless screen rects + print-to-pdf, same semantics):
20px monospace WWWW = 48.17px; +2px/char -> 56.17; 10% -> same as 2px (%
of the element's font-size); -10% valid; calc(1px+10%) = 3px/char; 40px and
2em unclamped; unitless "2", "auto", "banana" dropped (inherit); inherit and
unset keep the parent value, initial/normal reset to 0; a parent's 10% is
inherited as a percentage (child at 10px font gets 1px/char, not the parent's
4px); word-spacing 50% = 10px at 20px font, negatives valid, NBSP included;
justify flushes non-last lines only, text-align-last:center/right/justify and
forced-break (<br>) lines behave as in D03-D07. Arabic-script letter-spacing
is a no-op in Chrome (cursive joining is not broken), matching shaped runs.

Expected extracted text: output.txt (whitespace removed before comparing,
since PDF extraction may insert spaces at wide letter-spacing gaps).
Measurements are asserted in LetterSpacingTest relative to the normal cases
on the same page, so they do not depend on the substituted font's advances.
