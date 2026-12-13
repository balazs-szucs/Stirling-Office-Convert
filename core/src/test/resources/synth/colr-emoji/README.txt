Synthetic COLRv0 colour-emoji fixture for ColrEmojiTest (core extract/render),
PdfWebFontsTest, SvgFontsTest and pdfa FontCompactionTest.

input.pdf shows three glyphs of one embedded Type0/CIDFontType2 font
(Identity-H, CIDToGIDMap Identity, hand-written PDF objects around a
fontTools-built TrueType program):

  line 1  <0001>  ToUnicode U+1F600 (proper scalar), glyph 1 has an EMPTY glyf
          and COLRv0 layers: layerA (square 100..900) in palette colour 0
          (red), then layerB (square 350..650) in palette colour 1 (blue).
  line 2  <0004>  ToUnicode U+E001 (private use, as subsetting producers
          emit), glyph 4 also has an empty glyf and one COLRv0 layer:
          layerC (square 200..800/150..850) in palette colour 1 (blue).
          The font cmap maps glyph 4 to U+1F601 in its format-12 subtable.
  line 3  <0006>  'A', an ordinary monochrome outline glyph (sanity).

The embedded program is ColrEmojiProbe.ttf: 7 monochrome-outline glyphs
(.notdef, the two empty emoji bases, the three layer squares, A), a cmap
with (3,1) format 4 holding only 'A' plus (3,10) format 12 holding
U+1F600/U+1F601/'A', and a v0 COLR table + CPAL palette [red, blue].
TrueTypeFont hmtx left side bearings equal each glyph's xMin, as in real
fonts (FontBox reads outline x-coordinates relative to xMin).

Expected behaviour (asserted):
- Extraction yields the emoji scalars (output.txt is the PageReader glyph
  text of the page) and never the private-use code or a space for line 1.
  Before the fix line 1 extracted as a space (empty glyf read as blank)
  and line 2 kept U+E001 (resolver-substituted fonts never asked their cmap,
  and only the BMP subtable was consulted for full-repertoire scalars).
- SOC page rendering (GuardedRenderer, inherited by the figure/art
  renderers) fills the COLR layers in palette colours: line 1 is red with a
  blue centre, line 2 is blue, line 1 of plain PDFBox stays blank because
  PDFBox paints glyf outlines only.
- No subsetting path hollows the font: optimize Sfnt.subset refuses colour
  programs, PDF/A compaction leaves them untouched, and the HTML/SVG
  web-font embedding ships the whole program instead of a glyf-only subset.

Regenerate: build the font with fontTools (FontBuilder, 1000 upem, glyph
order above, TTGlyphPen squares, COLR ColorLayers {emoji1: [(layerA,0),
(layerB,1)], emoji2: [(layerC,1)]}, CPAL palettes [[red, blue]] as
Color(blue,green,red,alpha) records), embed it as FontFile2 in a Type0 font
with the shown codes/ToUnicode, and lay the three lines out at 96pt from
x=72. pdfa/src/test/resources/synth/colr-emoji/input.pdf is a byte copy for
the pdfa module, which cannot see core test resources.
