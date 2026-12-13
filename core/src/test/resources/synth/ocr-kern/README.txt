OCR kerning/spacing reconstruction synth (FD580)
===================================================

input.pdf is a hand-written one-page PDF (Letter, base-14 Helvetica, no
embedding) with a visible grey scan image behind everything and one visible
Tr 0 head line, followed by Tr 3 (invisible) OCR-layer lines. The invisible
glyphs outnumber the visible ones more than four to one, so the OCR layer is
the text model (OcrText). Every text object resets Tc/Tw/Tz
("0 Tc 0 Tw 100 Tz") unless the line itself sets them, because text state
persists across BT blocks. Font size is 12pt on every line; lines are 26pt
apart. output.txt is the expected PdfToText plain text (compared
whitespace-normalised by OcrKernSynthTest).

OCR layers are TJ-less: there is no TJ kerning array to read word breaks
from, only glyph positions (Tm/Td jumps, Tc tracking, Tz stretching). The
word model in LineBuilder therefore re-decides breaks from geometry: the
gap after a glyph's reported advance against a threshold built from the
space width and the row's tracking (uniform inter-glyph step). Real space
glyphs always break. Lines, top to bottom:

  1  (visible head) Tj Tr 0
        "Visible printed head line here for the scan."
  2  per-word Tm, no space glyphs, word gap = 3.34pt (one space width)
        "Hello world this is normal OCR text"
  3  per-word Tm, tight word gap 1.5pt (0.125em), no space glyphs
        "tight words here now please"
  4  per-glyph Tm, tracking 1pt, word extra 2pt (tight)
        "Per glyph tight tracking line here"
  5  per-glyph Tm, tracking 4pt (0.33em), word extra 3pt, long line
        "Loose tracked OCR glyphs stay whole words"
  6  per-glyph Tm, tracking 4pt, SHORT line (7 glyphs)
        "Jane Doe"
  7  per-glyph Tm, tracking 2pt, SHORT line (7 glyphs)
        "Go there"
  8  ocrmypdf shape: per-word Tj including a trailing space glyph, Tz 130,
     word Tm jumps
        "Ocrmypdf style trailing space words"
  9  Tc 4pt string with real space glyphs, long line
        "Loose tracking with real spaces inside"
 10  Tc 4pt string with real space glyphs, SHORT line (8 glyphs)
        "John Smith"
 11  TJ array, intra-word adjustments -200, word gaps -300
        "TJ kerned words split right here"
 12  per-glyph Tm, tracking 6pt (0.5em), long line
        "Very loose OCR glyphs remain single words"
 13  per-glyph Tm, tracking 6pt, SHORT line (7 glyphs)
        "Anna Lee"
 14  Tc 6pt string with real space glyphs, long line
        "Very loose tracking Tc six points wide"
 15  per-glyph Tm, no tracking, SHORT control line
        "Peter Pan"
 16  plain Tj string of single-letter words with real space glyphs
        "a b c d e"

Probe findings behind the fix (LineBuilder.trackingOf):

* Normal, tight and loose long OCR lines (2-5, 8-9, 11-12, 14) already
  extracted correctly: tracking was estimated from the lower third of the
  row's inter-glyph gaps and raised the word-gap threshold above the
  uniform tracking step. Per-word Tz 250 stretched words also split
  correctly at the LineBuilder level (covered by a unit case).
* SHORT tracked lines shredded into single letters (6, 7, 10, 13 extracted
  as "J a n e D o e" etc. before the fix): trackingOf refused rows with
  fewer than 8 glyphs / 7 gaps, so the threshold stayed at ~0.1em while
  every intra-word gap was the tracking step (2-6pt). Short lines are the
  norm in OCR output (names, headings, table cells), not the exception.
* The fix lowers the guards (4 glyphs / 3 gaps) and, for fewer than 7 gaps,
  takes the smallest gap as the tracking candidate instead of the lower
  third. In a short row the lower third can be a word gap ("3 of 9":
  gaps [word, 0, word]) and would merge the row; the smallest gap is the
  intra-word baseline of uniformly stepped TJ-less glyphs, and a zero or
  negative smallest gap (ordinary kerned text) still disables tracking.
  Real space glyphs still always split (line 16 and the unit cases), so
  single-letter words separated by real spaces are unaffected.

Known residuals (probed, deliberately not in this trio):

* Per-glyph Tm positioning with placeholder glyph widths (every glyph
  reports the same advance regardless of the character, steps follow the
  scanned bboxes): reported-width gaps are then meaningless in both
  directions - wide glyphs shred following letters ("W illiam") and word
  gaps after narrow glyphs vanish ("Hillwentto"). No width-based threshold
  separates these; the steps alone overlap intra-word steps completely.
  Producers that position per glyph (ABBYY-style) report true advances and
  extract correctly (lines 4-7, 12-13); ocrmypdf positions per word.
* Ultra-tight per-word gaps (0.9pt = 0.075em at 12pt, no space glyphs)
  merge into one word: below the space-width threshold and geometrically
  indistinguishable from kerning. Same ambiguity FD518 documented for TJ.
* Rows with fewer than 3 inter-glyph gaps get no tracking estimate, so a
  lone tracked 3-letter word still shreds; with 2 gaps the tracking step
  and a word gap cannot be told apart reliably.
* On a page crowded with similarly tracked lines, downstream column/tab
  inference can still replace some spaces with tabs in TXT output (words
  and word breaks themselves are correct). The same downstream ordering
  scrambled a Tz 250 stretched-words line in an earlier trio draft
  (its last words migrated to neighbouring paragraphs) even though
  LineBuilder grouped it correctly, so that shape is covered by a unit
  case instead of the trio PDF.

Regeneration: input.pdf was produced by a small Python script writing the
content stream above into a minimal xref-table PDF (objects: catalog,
pages, page with Helvetica Type1 font, one full-page DeviceGray scan image
XObject, one content stream). Word advances for Tm placement used PyMuPDF's
Helvetica metrics at 12pt. output.txt is asserted by
stirling.software.officeconvert.layout.OcrKernSynthTest.
