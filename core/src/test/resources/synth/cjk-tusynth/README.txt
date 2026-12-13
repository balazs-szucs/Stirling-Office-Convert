FD682 — absent-ToUnicode synthesis for CJK CID fonts
=====================================================

input.pdf: one page, six Type0 fonts, one line each. No font has a
/ToUnicode map. All font programs are synthetic (fontTools FontBuilder,
square outlines, advance 1000; glyph order .notdef, uni6587=gid1,
A=gid2, uni4E2D=gid3). Regenerate with gen_synth.py in this directory
(needs python3 + fontTools; embedded copies of the five programs also
live in pdfa/src/test/resources/synth/cjk-tusynth/fonts/).

  line  font  program / descendant            codes              recovery route
  F1    TT    tt-full.ttf, CIDFontType2,      20100 26000 66     program cmap reverse
              Adobe-Identity, custom            (CIDs 20100->gid3,   through CIDToGIDMap
              CIDToGIDMap                       26000->gid1, 66->gid2)
  F2    OT    ot-synth.otf (OpenType CFF),    3 1 2              program cmap reverse
              Adobe-Identity, codes = GIDs                       (CID = GID)
  F3    TT    tt-dead.ttf (no cmap, no        4559 3795 34       Adobe-GB1 UCS2 CMap
              names), CIDFontType2, Adobe-GB1 (GB1 CIDs -> gid 3,  2, 1)
              supplement 6, custom CIDToGIDMap  gid order 3,1,2)
              -- program silent, only the collection speaks
  F4    CFF   cff-bare.cff (bare CIDFontType0C), 3 1 2           CFF charset glyph
              Adobe-Identity, codes = GIDs                       names uniXXXX
  F5    OT    ot-dead.otf (no cmap,           3 1 2              none: PUA-marked
              post format 3), Adobe-Identity                     U+E003 U+E001 U+E002
  F6    TT    tt-dead.ttf (no cmap,           20100 26000 66     none: PUA-marked
              post format 3), custom CIDToGIDMap                 U+E684 U+E590 U+E042

output.pdf: PdfToPdfA conversion of input.pdf at level A2U with the
FD682 fix. Lines F1-F4 extract (and carry in their synthesized
ToUnicode) the correct text U+4E2D U+6587 U+0041. Lines F5/F6 carry
private-use ToUnicode entries instead of invented text: their CIDs
(as characters U+11CF-style or control codes) are not their glyphs'
Unicode values, and no cmap, glyph name or collection map in the file
says otherwise. Core text extraction of input.pdf reads F1/F2/F4 as
the CJK text and F3/F5/F6 as U+FFFC stand-ins: F3's collection route
is reached at synthesis time, where the shown codes are known, but
core extraction has no CID-as-character from the reader to key the
collection lookup on for this font.
