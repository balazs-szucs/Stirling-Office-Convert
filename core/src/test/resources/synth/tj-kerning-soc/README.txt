TJ kerning / tracking reconstruction synth, SOC lane (FD552)
==============================================================

input.pdf is a hand-written one-page PDF (base-14 Helvetica, no embedding)
whose content stream is a sequence of single-line text-showing operations.
Every line starts with "0 Tc 0 Tw" unless the line itself sets Tc, because
Tc/Tw persist across BT blocks in PDF text state.

SOC extraction differs from the JPDFium lane (FD518, synth/tj-kerning): SOC
uses PDFBox, glyph boxes are advance boxes (not ink boxes), and PDFBox has
already applied each TJ number to the text matrix. The TJ adjustment is
therefore visible exactly as the gap between successive glyph boxes:
positive TJ numbers tighten (negative advance gaps), negative TJ numbers
spread by -tj/1000 em. Word reconstruction is LineBuilder's model over
those gaps, with thresholds relative to font size and the font's space
width, plus a neighbour rule: a separator-less gap wider than the word
threshold stays inside the word when the gaps beside it are also wide and
similar (tracking), while a word gap at the edge of a tracked run (ordinary
gap on its other side) still breaks. Real space glyphs always break.

Lines, top to bottom, and the behaviour they pin (12pt unless noted):

  1  [(A)150(V)80(a)60(n)40(c)50(e)] TJ     positive TJ = tight kerning
                                            -> one word "AVance"
  2  [(H)-50(e)-50(l)-50(l)-50(o)] TJ       small negative TJ inside a word
                                            -> "Hello"
  3  [(H)-120(e)-120(l)-120(l)-120(o)] TJ   TJ -120 (0.12em) inside a word
                                            -> "Hello" (was shredded letter by letter)
  4  [(H)-200(e)-200(l)-200(l)-200(o)] TJ   uniform TJ -200 inside a word
                                            -> "Hello" (was shredded)
  5  [(Hello)-180(world)] TJ                TJ word gap 0.18em -> "Hello world"
  6  [(Hello)-250(world)] TJ                TJ word gap 0.25em -> "Hello world"
  7  [(Hello)-300(world)] TJ                TJ word gap 0.30em -> "Hello world"
  8  [(Hello)-80( )-80(world)] TJ           literal space glyph -> "Hello world"
  9  (Hello) Tj then Tm x=102.7 (world) Tj  separate fragments, one space-width
                                            gap -> "Hello world"
 10  [(S)-400(P)-400(A)-400(C)-400(E)-400(D)] TJ
                                            letterspaced heading, 6 glyphs:
                                            too short for the row-wide tracking
                                            estimate -> one word "SPACED" (was shredded)
 11  same as 10 but (D)-300(out)            tracked run + normal word, word gap
                                            smaller than the tracking gap
                                            -> "SPACED out" (was merged "SPACEDout")
 12  [(out)-400(S)-400(P)-400(A)-400(C)-400(E)-400(D)] TJ
                                            normal word + tracked run
                                            -> "out SPACED"
 13  (Tracked) Tj with 2 Tc                 loose tracking 2pt/char, 7 glyphs
                                            -> one word "Tracked" (was shredded)
 14  (Spread) Tj with 4 Tc                  loose tracking 4pt/char, 6 glyphs
                                            -> one word "Spread" (was shredded)
 15  (Tracked) Tj with 6 Tc                 loose tracking 6pt/char, 7 glyphs
                                            -> one word "Tracked" (was shredded)
 16  [(one)-450(two)-450(three)] TJ         TJ word gaps 0.45em -> "one two three"
 17  [(Big)-300(gaps)] TJ at 20pt           TJ word gap scales with font size
                                            -> "Big gaps"
 18  [(Small)-300(gaps)] TJ at 8pt          TJ word gap scales with font size
                                            -> "Small gaps"
 19  [(just)-600(one)-600(minute)-600(please)] TJ
                                            justified word gaps 0.60em
                                            -> "just one minute please"
 20  [(wide)-900(gaps)-900(here)] TJ        wide justified gaps 0.90em: past the
                                            segment threshold in LineBuilder.build,
                                            joined back as spaces on the row
                                            -> "wide gaps here"
 21  [(very)-1200(wide)-1200(gaps)] TJ      wide justified gaps 1.20em, same
                                            joining -> "very wide gaps"

Probe notes (SOC, before the fix lines 3, 4, 10-15 were wrong):

* SOC glyph gaps are advance gaps: ordinary intra-word gaps are 0, TJ -120
  gives 0.12em at any size, and Helvetica's space width is 0.278em. The old
  word threshold (0.4 x space width, about 0.11em) therefore split TJ -120
  inside a word, even though a TJ -180 word gap is only 0.18em: absolute
  thresholds cannot separate kerning from word gaps, the neighbouring gaps
  can (uniform wide gaps are tracking, an isolated wide gap is a break).
* Short tracked words (5-7 glyphs) never reached the row-wide tracking
  estimate, which needs at least 8 glyphs, so Tc/TJ letterspacing shredded
  them into single letters.
* In "SPACED out" the row-wide tracking estimate (3.6pt, the lower third)
  raised the word threshold above the 3.6pt TJ word gap, merging the words;
  the edge guard keeps a word gap whose far neighbour is an ordinary
  intra-word gap breaking even under row-wide tracking.
* The neighbour rule only glues letter/digit glyphs. Runs of single-character
  symbol tokens ("x + y = 10") and spaced leader dots have the same uniform
  wide gaps as a letterspaced word, but their gaps are token breaks; gating
  on letters/digits keeps those apart (covered by unit cases and by the
  existing WorldScripts/FormLeaders suites).
* Justified gaps: 0.60em already stayed one line. At 0.90em and above the
  gaps cross LineBuilder's segment (gutter) threshold, so build() returns
  one segment per word; joining the row (LineGroups.joinRows, as downstream
  layout does) puts them back with spaces up to the 1.4em tab threshold.
  Wider than that they read as columns/tabs, by design.

Known residual ambiguity (not in this synth): a TJ word gap of -100 or
smaller (0.10em) is below the word threshold and merges ("Helloworld");
it is indistinguishable from intra-word TJ kerning at that size. Real
space glyphs always break, even between single tracked letters.

Regeneration: input.pdf was produced by a small Python script writing the
content stream above into a minimal xref-table PDF (objects: catalog,
pages, page with Helvetica Type1 font, one content stream). output.txt is
the text of PageReader glyphs for page 0 through LineBuilder.build +
LineGroups.joinRows, asserted by
stirling.software.officeconvert.layout.TjKerningSynthTest.
