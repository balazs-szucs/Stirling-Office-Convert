Vertical-writing TJ adjustments synth (FD562)

input.pdf is a hand-written one-page PDF (no embedded font program) with a
Type0 font whose Encoding is the predefined vertical CMap /Identity-V
(wmode 1), so glyphs advance downwards by the descendant font's vertical
displacement (DW2 [880 -1000 0]: 1em per glyph before adjustment). Codes
are two-byte CIDs equal to the Unicode codepoints (<4EBA> = ren, <751F> =
sheng, <81EA> = zi, <0020> = space); a ToUnicode CMap maps each CID back
to itself. The descendant CIDFontType2 gives sheng (CID 29983) width 500
and every other glyph the default width 1000, which only matters for the
last column. A horizontal /Identity-H control line stands at y=100.

Columns, left to right in the content stream (Tm x; all start at y=700,
20pt; vertical TJ numbers are thousandths of an em subtracted from the
signed vertical displacement, i.e. pitch = (1000 + tj) thousandths here,
so positive TJ widens the downward step and negative TJ tightens it):

  x=520  no TJ adjustments            pitch 20.0pt (1.00em) -> column 1
  x=440  TJ -250 between glyphs       pitch 15.0pt (0.75em) -> column 2
  x=360  TJ +250 between glyphs       pitch 25.0pt (1.25em) -> column 3
  x=280  TJ +1000 between glyphs      pitch 40.0pt (2.00em) -> column 4
  x=200  TJ +1000 once, mid-column    pitches 20/40/20      -> column 5
  x=120  literal space glyph         pitches 20/20/20      -> column 6
  x=40   no TJ, mixed widths          pitch 20.0pt          -> column 7
         (sheng is 500 wide; wmode-1 position vectors centre each glyph
         on the column, so its left edge sits 5pt right of the others)
  control (Identity-H, y=100) TJ -250 between glyphs, horizontal pitch
         25pt -> last line, plain horizontal paragraph

Probe findings (PDFBox 3.0.8, which SOC's GlyphCollector builds on):

* TJ on wmode-1 text IS honoured by PDFBox: showTextStrings applies
  ty = -tj/1000 * fontSize to the text matrix when font.isVertical(), so
  the next glyph's rendering matrix carries the adjusted step. Glyph
  baselines SOC collects pitch at exactly 15/25/40pt for the -250/+250/
  +1000 columns above. Poppler (pdftotext -bbox) and MuPDF (mutool draw
  -F stext) agree on the same steps and on the sign: advance = w1 - tj,
  w1 negative, so +1000 TJ doubles the downward pitch and -1000 TJ
  collapses it to zero. SOC's TextPositions vertical branch only decides
  end-of-glyph widths; glyph x/baseline come from the rendering matrix,
  so TJ-adjusted positions reach the layout unchanged.

* What ignored the adjustments was VerticalText.lift, which recognises
  stacked ideograph columns only when every step pitches between 0.8em
  and 1.6em at the same left edge, and breaks the run at any other glyph.
  Before the fix this PDF extracted as tab-separated single glyphs (the
  tight, very loose, mid-gap, space and mixed-width columns were never
  lifted to eaVert boxes); only the plain 1em column and the loose
  +250 column (1.25em pitch) lifted. The fix widens the pitch window to
  0.5-2.5em, accepts centre alignment as well as left-edge alignment
  (wmode-1 centring), and lets a space glyph that pitches with the
  column stand inside the run. After the fix every column above lifts
  into its own eaVert box, reading right to left, and the horizontal
  control is unchanged.

output.txt is the expected SOC plain-text extraction (PdfToText), one
line per column in reading order, asserted by
stirling.software.officeconvert.VerticalTjSynthTest, which also asserts
seven eaVert boxes and the DOCX text order. Unit coverage of the lift
window itself is in extract.VerticalTextTest.

Known residual (not a vertical-TJ gap): the +250/+1000 columns extract
with a space between every ideograph, because LineBuilder splits words
at 0.25em+ gaps in a four-glyph row (its tracking rescue needs eight
glyphs). The horizontal control with the same TJ gap does the same, so
this is the pre-existing CJK word-splitting behaviour that FD530
(fix/fd530-cjk-segment) addresses in LineBuilder; it is pinned here as
honoured-but-split rather than fixed twice.

Regeneration: input.pdf was produced by a small Python script writing
the content stream above into a minimal xref-table PDF (objects:
catalog, pages, page, content, two Type0 fonts sharing one CIDFontType2
descendant and one ToUnicode CMap).
