Complex script run fonts in DOCX to PDF (synth trio)

input.docx  Synthetic WordprocessingML document. Every run sets
            w:ascii="Courier New" w:hAnsi="Courier New", a w:cs font and
            w:eastAsia="Songti SC", at 20 half-points (10 pt).
output.pdf  input.docx converted with the system fonts of the machine
            that generated this trio (macOS, Temurin 25). Regenerate on
            a machine with the fonts below installed; font subset names
            in the PDF then name the faces actually used per glyph.

Paragraphs, in order:
  1. Latin control, "Latin control 123", no script flag.
  2. Thai, "sawasdee chao lok" in Thai script, w:cs="Thonburi".
     No w:cs or w:rtl run flag: selection is by code point block.
  3. Arabic, "marhaba bil-alame" in Arabic script, w:cs="Geeza Pro",
     bidi paragraph, w:rtl and w:cs run flags, w:lang w:bidi="ar-SA".
  4. Hebrew, "shalom olam" in Hebrew script, w:cs="Times New Roman",
     bidi paragraph, w:rtl and w:cs run flags, w:lang w:bidi="he-IL".
  5. Devanagari, "namaste duniya" in Devanagari script,
     w:cs="Kohinoor Devanagari". No run flag.
  6. CJK, "ni hao shi jie" in Han characters, w:eastAsia="Songti SC".
     No run flag.

Font choices (checked with FontLibrary.exact on the generating machine):
  Courier New       Latin Y, Arabic Y, Hebrew Y, Thai -, Devanagari -,
                    CJK -. The Latin font lacks Thai, Devanagari and CJK
                    glyphs, so those paragraphs can only render through
                    their cs or eastAsia slot.
  Thonburi          Thai Y, Latin Y.
  Geeza Pro         Arabic Y, Latin -.
  Times New Roman   Hebrew Y, Arabic Y, Latin Y.
  Kohinoor Devanagari  Devanagari Y, Latin Y.
  Songti SC         CJK Y, Latin Y.

Expected embedding in output.pdf (subset prefix + face):
  Latin paragraph and the space in paragraph 5: CourierNewPSMT.
  Thai glyphs: Thonburi. Arabic glyphs: GeezaPro.
  Hebrew glyphs: TimesNewRomanPSMT.
  Devanagari glyphs: KohinoorDevanagari-Regular.
  CJK glyphs: STSongti-SC-Regular.

DocxComplexScriptTest.synthTrioCarriesTheNamedCsAndEastAsiaFontsThroughToThePdf
reads this trio back and asserts the document.xml slot attributes and
the embedded face per code point. The test class also builds the same
shapes in code from synthetic fonts (LatinOnly, ComplexFace,
EastAsiaFace plus narrow distractors), which needs no installed fonts.
