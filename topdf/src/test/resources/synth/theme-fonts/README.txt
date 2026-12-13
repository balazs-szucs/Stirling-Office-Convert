FD246 DOCX theme fonts (synthetic)

Input:  input.docx -- WordprocessingML document with word/theme/theme1.xml:
        majorFont latin/ea/cs = "Courier New", minorFont latin/ea/cs = "Liberation Sans"
        (script fonts Hans/Jpan/Hang/Arab carry the same faces).
Output: output.pdf -- input.docx converted by :topdf after the FD246 fix.
        Regenerate by converting input.docx with OfficeToPdf; do not byte-compare
        (PDF ids/dates vary). DocxThemeFontsTest checks spans, not bytes.

Each line ends in a marker letter; the span from the first repeated glyph on
the line to the marker at 10pt is 66pt for Courier New (11 advances of 6pt)
and far narrower for Liberation Sans. Expected mapping:

  MAJORLATIN  i... A  w:asciiTheme/w:hAnsiTheme="majorHAnsi"        -> major latin (Courier)
  MINORLATIN  i... B  w:asciiTheme/w:hAnsiTheme="minorHAnsi"        -> minor latin (Liberation Sans)
  STYLEMAJOR  i... C  paragraph style HeadMaj (basedOn Normal,
                      style rPr majorHAnsi; docDefaults minorHAnsi) -> major latin (Courier)
  NORMALSTYLE i... D  paragraph style Normal (minorHAnsi)           -> minor latin
  CHARSTYLE   i... E  character style CharMaj (majorHAnsi)          -> major latin (Courier)
  PLAINPLUSMJ i... F  plain slots w:ascii="+mj-lt" w:hAnsi="+mj-lt" -> major latin (Courier)
  PLAINPLUSMN i... G  plain slots "+mn-lt"                          -> minor latin
  MAJORASCII  i... H  w:asciiTheme="majorAscii" only                -> major latin (Courier)
  EA-MAJOR    é... I  hint="eastAsia", w:eastAsiaTheme="majorEastAsia",
                      explicit w:eastAsia="Liberation Sans",
                      lang eastAsia="ja-JP"                         -> major ea (Courier; theme wins)
  EA-MINOR    é... J  hint="eastAsia", w:eastAsiaTheme="minorEastAsia",
                      explicit w:eastAsia="Courier New"             -> minor ea (Liberation Sans)
  CS-MAJOR    1 2 3 4 5 K  w:cstheme="majorBidi", rtl, bidi para    -> major cs (Courier digits/spaces)
  CS-MINOR    1 2 3 4 5 L  w:cstheme="minorBidi", rtl, bidi para    -> minor cs (Liberation Sans)
  日本語 M                      w:eastAsiaTheme="minorEastAsia", lang ja-JP
                      -> minor ea requested; glyphs come from the covering CJK fallback face
  مرحبا N                      w:cstheme="minorBidi", rtl, lang bidi="ar-SA"
                      -> minor cs requested; glyphs come from the covering Arabic fallback face
  EXPLICIT    iiii O  plain w:ascii="Courier New", no theme slot    -> Courier New (unchanged)

Notes: the é lines use hint="eastAsia" so the ambiguous glyphs take the
eastAsia slot, which is how Word routes them; this makes the ea mapping
observable with fonts that also cover those glyphs. Empty ea/cs theme slots
fall back to the a:font script face for the run language (Hans/Hant/Jpan/Hang
for eastAsiaTheme, Arab/Hebr/... for bidi themes); that mapping is covered
by unit tests in DocxThemeFontsTest with distinct fake face names.
