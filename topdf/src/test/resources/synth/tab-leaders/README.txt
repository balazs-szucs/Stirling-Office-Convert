Synthetic DOCX tab stops and leaders fixture (FD255)

input.docx -- Letter page, 72 pt margins (text column 72..540 pt), Liberation Sans 10 pt,
settings defaultTabStop 720 twips (36 pt). One paragraph per line:

  1. "Chapter One" TAB "42"     right tab stop at 9360 twips (468 pt), dot leader
  2. "Appendix" TAB "7"         right tab stop, hyphen leader
  3. "Alpha" TAB "Beta"         left tab stop at 2880 twips (144 pt), dot leader
  4. "Middle" TAB "Centered"    centre tab stop at 4680 twips (234 pt), dot leader
  5. "Value" TAB "12.5"         decimal tab stop at 4680 twips, dot leader
  6. "Plain" TAB "Gamma"        no custom stops: default tab stop at 36 pt (0.5 in)
  7. "Literal Nine<TAB>99"      literal tab character inside <w:t>, right dot leader
  8. "Field Chapter" TAB PAGEREF result "43"   TOC-like field line, right dot leader
  9. "Under" TAB "3"            right tab stop, underscore leader
 10. "BarLine" TAB "AfterBar"   bar tab stop at 2880 twips: vertical bar drawn at the stop on
                                every line; the tab itself skips the bar stop and AfterBar starts
                                at the next regular (default) stop
 11. "NoLeader" TAB "5"         right tab stop without a leader (control line)

Expected geometry: right-aligned numbers end at x = 540 pt; the left-stop follower starts at
x = 72 + 144 = 216 pt; the default-stop follower starts at x = 72 + 36 = 108 pt; AfterBar starts
at the next default stop past "BarLine" (x = 72 + 36 = 108 pt) while the bar ink sits at x = 216 pt; the decimal
point of "12.5" sits at x = 72 + 234 = 306 pt. Leader dots/hyphens are rasterised between the
label and the number on lines 1-5, 7 and 8; line 11 has neither leader characters nor ink.

output.pdf -- input.docx converted with :topdf (OfficeToPdf) after the FD255 fixes.

DocxTabLeadersTest converts input.docx again and asserts the same character geometry and
raster ink (dot columns on the baseline, the bar column above the text) in both PDFs.
